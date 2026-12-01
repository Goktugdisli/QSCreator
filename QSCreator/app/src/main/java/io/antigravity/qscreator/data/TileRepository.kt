package io.antigravity.qscreator.data

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.TileService
import android.util.AtomicFile
import io.antigravity.qscreator.model.TileConfig
import io.antigravity.qscreator.model.TilePresets
import io.antigravity.qscreator.model.TileRunLog
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Cross-process-safe store for all 12 Quick Settings tile slots (`tiles_v1.json`)
 * and execution logs (`tiles_logs_v1.json`), keeping background QS services free of
 * log-parsing overhead while automatically reloading when the `:ui` or default process writes.
 */
class TileRepository(private val appContext: Context) {

    companion object {
        const val MAX_SLOTS = 12
        const val ACTION_TILES_CHANGED = "io.antigravity.qscreator.ACTION_TILES_CHANGED"
        private const val LEGACY_PREFS_NAME = "qscreator_prefs"
        private const val LEGACY_KEY_TILES_JSON = "tiles_json_v1"
        private const val LEGACY_KEY_INITIALIZED = "initialized_v1"
        private const val TILES_FILE_NAME = "tiles_v1.json"
        private const val LOGS_FILE_NAME = "tiles_logs_v1.json"
        private val SLOT_CLASS_REGEX = Regex("TileSlot(\\d{2})Service$")
    }

    private val tilesFile = File(appContext.filesDir, TILES_FILE_NAME)
    private val logsFile = File(appContext.filesDir, LOGS_FILE_NAME)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<() -> Unit>()
    private val lock = Any()
    private val slots = LinkedHashMap<Int, TileConfig>()
    private val runLogs = LinkedHashMap<Int, TileRunLog>()
    private var lastLoadedTilesModMs: Long = -1L
    private var lastLoadedLogsModMs: Long = -1L

    init {
        loadOrMigrateOrSeed()
    }

    fun addListener(listener: () -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    private fun notifyListeners() {
        mainHandler.post {
            listeners.forEach { it.invoke() }
        }
        runCatching {
            val intent = Intent(ACTION_TILES_CHANGED).setPackage(appContext.packageName)
            appContext.sendBroadcast(intent)
        }
    }

    private fun loadOrMigrateOrSeed() {
        synchronized(lock) {
            slots.clear()
            if (tilesFile.exists()) {
                if (readTilesFromFileLocked()) {
                    migrateLegacyCheckScriptsLocked()
                    return
                }
            }

            // One-time migration from legacy SharedPreferences (`v1.1.3` and earlier)
            val legacyPrefs = appContext.getSharedPreferences(LEGACY_PREFS_NAME, Context.MODE_PRIVATE)
            if (legacyPrefs.getBoolean(LEGACY_KEY_INITIALIZED, false)) {
                val raw = legacyPrefs.getString(LEGACY_KEY_TILES_JSON, null)
                if (!raw.isNullOrBlank() && parseLegacyPrefsJsonLocked(raw)) {
                    ensureAllSlotsPresentLocked()
                    migrateLegacyCheckScriptsLocked()
                    persistTilesLocked()
                    if (runLogs.isNotEmpty()) {
                        persistLogsLocked()
                    }
                    syncAllComponentStatesLocked()
                    return
                }
            }

            seedDefaultTilesLocked()
        }
    }

    private fun parseLegacyPrefsJsonLocked(raw: String): Boolean = runCatching {
        val arr = JSONArray(raw)
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val cfg = TileConfig.fromJson(obj)
            slots[cfg.slotId] = cfg
            obj.optJSONObject("lastRunLog")?.let { logObj ->
                runLogs[cfg.slotId] = TileRunLog.fromJson(logObj)
            }
        }
        true
    }.getOrDefault(false)

    private fun readTilesFromFileLocked(): Boolean = runCatching {
        val raw = String(AtomicFile(tilesFile).readFully(), StandardCharsets.UTF_8)
        val arr = JSONArray(raw)
        slots.clear()
        for (i in 0 until arr.length()) {
            arr.optJSONObject(i)?.let { obj ->
                val cfg = TileConfig.fromJson(obj)
                slots[cfg.slotId] = cfg
            }
        }
        ensureAllSlotsPresentLocked()
        lastLoadedTilesModMs = tilesFile.lastModified()
        true
    }.getOrDefault(false)

    private fun reloadTilesIfDiskChangedLocked() {
        val mod = tilesFile.lastModified()
        if (mod > 0L && mod != lastLoadedTilesModMs) {
            readTilesFromFileLocked()
        }
    }

    private fun reloadLogsIfDiskChangedLocked() {
        if (!logsFile.exists()) {
            runLogs.clear()
            lastLoadedLogsModMs = -1L
            return
        }
        val mod = logsFile.lastModified()
        if (mod > 0L && mod != lastLoadedLogsModMs) {
            runCatching {
                val raw = String(AtomicFile(logsFile).readFully(), StandardCharsets.UTF_8)
                val obj = JSONObject(raw)
                runLogs.clear()
                obj.keys().forEach { key ->
                    val slotId = key.toIntOrNull() ?: return@forEach
                    obj.optJSONObject(key)?.let { logObj ->
                        runLogs[slotId] = TileRunLog.fromJson(logObj)
                    }
                }
                lastLoadedLogsModMs = mod
            }
        }
    }

    private fun seedDefaultTilesLocked() {
        slots.clear()
        for (id in 1..MAX_SLOTS) {
            slots[id] = TileConfig(slotId = id, enabled = false)
        }
        persistTilesLocked()
        syncAllComponentStatesLocked()
    }

    private fun ensureAllSlotsPresentLocked() {
        for (id in 1..MAX_SLOTS) {
            if (!slots.containsKey(id)) {
                slots[id] = TileConfig(slotId = id, enabled = false)
            }
        }
    }

    private fun migrateLegacyCheckScriptsLocked() {
        var changed = false
        for (id in 1..MAX_SLOTS) {
            val cfg = slots[id] ?: continue
            val updatedCheck = when (cfg.checkScript.trim()) {
                "wm size | grep -qE \"Override size: (1440x2560|2560x1440)\"" ->
                    "@display_size:1440x2560|2560x1440"
                "wm size | grep -qE \"Override size: (1620x2880|2880x1620)\"" ->
                    "@display_size:1620x2880|2880x1620"
                else -> null
            }
            if (updatedCheck != null) {
                slots[id] = cfg.copy(checkScript = updatedCheck)
                changed = true
            }
        }
        if (changed) {
            persistTilesLocked()
        }
    }

    private fun persistTilesLocked() {
        val arr = JSONArray()
        for (id in 1..MAX_SLOTS) {
            slots[id]?.let { arr.put(it.toJson()) }
        }
        writeAtomicUtf8(tilesFile, arr.toString())
        lastLoadedTilesModMs = tilesFile.lastModified()
    }

    private fun persistLogsLocked() {
        val obj = JSONObject()
        runLogs.forEach { (id, log) ->
            obj.put(id.toString(), log.toJson())
        }
        writeAtomicUtf8(logsFile, obj.toString())
        lastLoadedLogsModMs = logsFile.lastModified()
    }

    private fun writeAtomicUtf8(target: File, content: String) {
        val atomic = AtomicFile(target)
        val out = atomic.startWrite()
        try {
            out.write(content.toByteArray(StandardCharsets.UTF_8))
            atomic.finishWrite(out)
        } catch (t: Throwable) {
            atomic.failWrite(out)
            throw t
        }
    }

    private fun syncAllComponentStatesLocked() {
        for (id in 1..MAX_SLOTS) {
            val enabled = slots[id]?.enabled == true
            syncComponentState(id, enabled)
        }
    }

    private fun syncComponentState(slotId: Int, enabled: Boolean) {
        val pm = appContext.packageManager
        val component = componentNameForSlot(appContext, slotId)
        val desired = if (enabled) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }
        val current = pm.getComponentEnabledSetting(component)
        if (current != desired) {
            pm.setComponentEnabledSetting(component, desired, PackageManager.DONT_KILL_APP)
        }
    }

    fun getAllSlots(): List<TileConfig> = synchronized(lock) {
        reloadTilesIfDiskChangedLocked()
        (1..MAX_SLOTS).map { slots.getValue(it) }
    }

    fun getEnabledSlots(): List<TileConfig> = getAllSlots().filter { it.enabled }

    fun getSlot(slotId: Int): TileConfig = synchronized(lock) {
        reloadTilesIfDiskChangedLocked()
        slots[slotId] ?: TileConfig(slotId = slotId, enabled = false)
    }

    fun getRunLog(slotId: Int): TileRunLog? = synchronized(lock) {
        reloadLogsIfDiskChangedLocked()
        runLogs[slotId]
    }

    fun getAllRunLogs(): Map<Int, TileRunLog> = synchronized(lock) {
        reloadLogsIfDiskChangedLocked()
        HashMap(runLogs)
    }

    fun saveRunLog(slotId: Int, log: TileRunLog) {
        synchronized(lock) {
            reloadLogsIfDiskChangedLocked()
            runLogs[slotId] = log
            persistLogsLocked()
        }
        notifyListeners()
    }

    fun findNextFreeSlotId(): Int? = synchronized(lock) {
        reloadTilesIfDiskChangedLocked()
        (1..MAX_SLOTS).firstOrNull { slots[it]?.enabled != true }
    }

    fun saveSlot(config: TileConfig) {
        synchronized(lock) {
            reloadTilesIfDiskChangedLocked()
            slots[config.slotId] = config
            persistTilesLocked()
            syncComponentState(config.slotId, config.enabled)
        }
        if (config.enabled) {
            requestTileRefresh(config.slotId)
        }
        notifyListeners()
    }

    fun updateRuntimeState(
        slotId: Int,
        refreshSystemUi: Boolean = true,
        transform: (TileConfig) -> TileConfig
    ) {
        var isEnabled = false
        synchronized(lock) {
            reloadTilesIfDiskChangedLocked()
            val current = slots[slotId] ?: return
            val updated = transform(current)
            slots[slotId] = updated
            isEnabled = updated.enabled
            persistTilesLocked()
        }
        if (refreshSystemUi && isEnabled) {
            requestTileRefresh(slotId)
        }
        notifyListeners()
    }

    fun disableAndClearSlot(slotId: Int) {
        synchronized(lock) {
            reloadLogsIfDiskChangedLocked()
            runLogs.remove(slotId)
            persistLogsLocked()
        }
        saveSlot(TileConfig(slotId = slotId, enabled = false))
    }

    fun requestTileRefresh(slotId: Int) {
        runCatching {
            TileService.requestListeningState(appContext, componentNameForSlot(appContext, slotId))
        }
    }

    fun exportJson(): String = synchronized(lock) {
        reloadTilesIfDiskChangedLocked()
        val root = JSONObject()
        val arr = JSONArray()
        for (id in 1..MAX_SLOTS) {
            val cfg = slots.getValue(id)
            if (cfg.enabled || cfg.onScript.isNotBlank() || cfg.cycleSteps.isNotEmpty()) {
                arr.put(cfg.toJson())
            }
        }
        root.put("version", 1)
        root.put("tiles", arr)
        root.toString(2)
    }

    fun importJson(rawJson: String): Result<Int> = runCatching {
        val trimmed = rawJson.trim()
        val arr = if (trimmed.startsWith("[")) {
            JSONArray(trimmed)
        } else {
            JSONObject(trimmed).getJSONArray("tiles")
        }
        var importedCount = 0
        synchronized(lock) {
            for (id in 1..MAX_SLOTS) {
                slots[id] = TileConfig(slotId = id, enabled = false)
            }
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val cfg = TileConfig.fromJson(obj)
                slots[cfg.slotId] = cfg
                importedCount++
            }
            ensureAllSlotsPresentLocked()
            persistTilesLocked()
            syncAllComponentStatesLocked()
        }
        getEnabledSlots().forEach { requestTileRefresh(it.slotId) }
        notifyListeners()
        importedCount
    }

    fun componentNameForSlot(context: Context, slotId: Int): ComponentName {
        val formatted = String.format(java.util.Locale.US, "%02d", slotId.coerceIn(1, MAX_SLOTS))
        return ComponentName(context, "io.antigravity.qscreator.qs.TileSlot${formatted}Service")
    }

    fun slotIdFromComponent(componentName: ComponentName?): Int? {
        val cls = componentName?.className ?: return null
        val match = SLOT_CLASS_REGEX.find(cls) ?: return null
        return match.groupValues[1].toIntOrNull()?.takeIf { it in 1..MAX_SLOTS }
    }
}
