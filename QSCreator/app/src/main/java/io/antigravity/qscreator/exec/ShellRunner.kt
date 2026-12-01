package io.antigravity.qscreator.exec

import android.content.ComponentCallbacks2
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Base64
import android.widget.Toast
import io.antigravity.qscreator.data.TileRepository
import io.antigravity.qscreator.model.TileConfig
import io.antigravity.qscreator.model.TileMode
import io.antigravity.qscreator.model.TileRunLog
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Executes QS tile scripts using bounded, core-timing-out thread pools, an idle-closed
 * warm `su` shell session (zero su-fork overhead on tile taps, auto-reclaimed on idle
 * or memory pressure), and <1ms in-process Settings checks.
 */
class ShellRunner(
    private val appContext: Context,
    private val repository: TileRepository
) {
    data class ExecResult(
        val exitCode: Int,
        val output: String,
        val durationMs: Long,
        val timedOut: Boolean = false
    )

    private class WarmShellSession(
        val process: Process,
        val writer: BufferedWriter,
        val reader: BufferedReader
    ) {
        fun isAlive(): Boolean = process.isAlive

        fun closeQuietly() {
            runCatching { writer.close() }
            runCatching { reader.close() }
            runCatching { process.destroyForcibly() }
        }
    }

    companion object {
        private const val PREFIX_DISPLAY_SIZE = "@display_size:"
        private const val PREFIX_DISPLAY_DENSITY = "@display_density:"
        private const val SU_IDLE_TIMEOUT_MS = 45_000L
    }

    private val workerExecutor = ThreadPoolExecutor(
        1, 2, 15L, TimeUnit.SECONDS, LinkedBlockingQueue()
    ).apply { allowCoreThreadTimeOut(true) }

    private val suExecutor = ThreadPoolExecutor(
        1, 1, 15L, TimeUnit.SECONDS, LinkedBlockingQueue()
    ).apply { allowCoreThreadTimeOut(true) }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val inFlightSlots = ConcurrentHashMap<Int, Boolean>()

    @Volatile
    private var warmSuSession: WarmShellSession? = null

    @Volatile
    private var lastSuActivityMs: Long = 0L

    @Volatile
    private var lastSuFailureMs: Long = 0L

    private val idleCloseRunnable = Runnable {
        if (warmSuSession == null) return@Runnable
        suExecutor.execute {
            val elapsed = System.currentTimeMillis() - lastSuActivityMs
            if (elapsed >= SU_IDLE_TIMEOUT_MS) {
                warmSuSession?.closeQuietly()
                warmSuSession = null
            }
        }
    }

    fun prewarmRootIfNeeded() {
        if (warmSuSession?.isAlive() == true) {
            scheduleIdleClose()
            return
        }
        val now = System.currentTimeMillis()
        if (now - lastSuFailureMs < 10_000L) return
        suExecutor.execute {
            runCatching {
                ensureWarmSuSession()
                lastSuActivityMs = System.currentTimeMillis()
                scheduleIdleClose()
            }
        }
    }

    fun onTrimMemory(level: Int) {
        if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
            level == ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN
        ) {
            mainHandler.removeCallbacks(idleCloseRunnable)
            suExecutor.execute {
                warmSuSession?.closeQuietly()
                warmSuSession = null
            }
        }
    }

    private fun scheduleIdleClose() {
        mainHandler.removeCallbacks(idleCloseRunnable)
        mainHandler.postDelayed(idleCloseRunnable, SU_IDLE_TIMEOUT_MS)
    }

    fun checkRootAccess(onResult: (Boolean, String) -> Unit) {
        runCommandAsync("id", useRoot = true, timeoutSeconds = 5) { res ->
            val granted = res.exitCode == 0 && res.output.contains("uid=0")
            mainHandler.post { onResult(granted, res.output.trim()) }
        }
    }

    fun readCurrentDisplaySummary(): String {
        val forcedSize = Settings.Global.getString(appContext.contentResolver, "display_size_forced")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.replace(',', 'x')
            ?: "Native"
        val forcedDensity = Settings.Secure.getString(appContext.contentResolver, "display_density_forced")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: "Physical"
        return "Size: $forcedSize • DPI: $forcedDensity"
    }

    fun captureDensityToken(): String {
        return Settings.Secure.getString(appContext.contentResolver, "display_density_forced")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: "reset"
    }

    fun captureSizeToken(): String {
        return Settings.Global.getString(appContext.contentResolver, "display_size_forced")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.replace(',', 'x')
            ?: "reset"
    }

    fun queryLiveToggleActive(tile: TileConfig, onResult: (Boolean) -> Unit) {
        val check = tile.checkScript.trim()
        if (check.startsWith(PREFIX_DISPLAY_SIZE) || check.startsWith(PREFIX_DISPLAY_DENSITY)) {
            val active = evaluateInternalCheck(check).exitCode == 0
            if (active != tile.lastStateActive) {
                repository.updateRuntimeState(tile.slotId, refreshSystemUi = false) {
                    it.copy(lastStateActive = active)
                }
            }
            onResult(active)
            return
        }
        workerExecutor.execute {
            val active = computeToggleActiveSync(tile)
            if (active != tile.lastStateActive) {
                repository.updateRuntimeState(tile.slotId, refreshSystemUi = false) {
                    it.copy(lastStateActive = active)
                }
            }
            mainHandler.post { onResult(active) }
        }
    }

    fun queryLiveCycleIndex(tile: TileConfig, onResult: (Int) -> Unit) {
        workerExecutor.execute {
            val idx = computeCycleIndexSync(tile)
            if (idx != tile.lastCycleIndex) {
                repository.updateRuntimeState(tile.slotId, refreshSystemUi = false) {
                    it.copy(lastCycleIndex = idx)
                }
            }
            mainHandler.post { onResult(idx) }
        }
    }

    fun triggerTileClick(slotId: Int, showErrorToast: Boolean = true, onDone: ((ExecResult) -> Unit)? = null) {
        if (inFlightSlots.putIfAbsent(slotId, true) != null) {
            return
        }
        workerExecutor.execute {
            try {
                val tile = repository.getSlot(slotId)
                val result = when (tile.mode) {
                    TileMode.TOGGLE -> runToggleStep(tile)
                    TileMode.ACTION -> runActionStep(tile)
                    TileMode.CYCLE -> runCycleStep(tile)
                }
                if (showErrorToast && result.exitCode != 0) {
                    val msg = if (result.timedOut) {
                        "QS Creator: ${tile.label} timed out"
                    } else {
                        "QS Creator: ${tile.label} failed (exit ${result.exitCode})"
                    }
                    mainHandler.post {
                        Toast.makeText(appContext, msg, Toast.LENGTH_SHORT).show()
                    }
                }
                onDone?.let { cb -> mainHandler.post { cb(result) } }
            } finally {
                inFlightSlots.remove(slotId)
                repository.requestTileRefresh(slotId)
            }
        }
    }

    fun runAdHocScript(
        tile: TileConfig,
        script: String,
        actionName: String,
        onDone: (ExecResult) -> Unit
    ) {
        workerExecutor.execute {
            val trimmed = script.trim()
            if (trimmed.startsWith(PREFIX_DISPLAY_SIZE) || trimmed.startsWith(PREFIX_DISPLAY_DENSITY)) {
                val res = evaluateInternalCheck(trimmed)
                recordRunLog(tile.slotId, actionName, res)
                mainHandler.post { onDone(res) }
                return@execute
            }

            val isTestOn = actionName == "TEST ON"
            val isTestOff = actionName == "TEST OFF"
            val latestSaved = repository.getSlot(tile.slotId)
            var prevDensity = latestSaved.savedPrevDensity ?: tile.savedPrevDensity
            var prevSize = latestSaved.savedPrevSize ?: tile.savedPrevSize

            if (isTestOn && prevDensity == null) {
                prevDensity = captureDensityToken()
                prevSize = captureSizeToken()
                repository.updateRuntimeState(tile.slotId, refreshSystemUi = false) {
                    it.copy(savedPrevDensity = prevDensity, savedPrevSize = prevSize)
                }
            }

            val effDensity = prevDensity ?: captureDensityToken()
            val effSize = prevSize ?: captureSizeToken()
            val res = runTileScriptSync(tile, script, effDensity, effSize)

            if (isTestOff && res.exitCode == 0) {
                repository.updateRuntimeState(tile.slotId, refreshSystemUi = false) {
                    it.copy(savedPrevDensity = null, savedPrevSize = null)
                }
            }
            recordRunLog(tile.slotId, actionName, res)
            mainHandler.post { onDone(res) }
        }
    }

    fun runEmergencyReset(restoreDensity: String?, onDone: (ExecResult) -> Unit) {
        val densityArg = restoreDensity?.takeIf { it.isNotBlank() } ?: "reset"
        val cmd = "cmd window size reset && cmd window density $densityArg"
        runCommandAsync(cmd, useRoot = true, timeoutSeconds = 10) { res ->
            repository.getEnabledSlots().forEach { repository.requestTileRefresh(it.slotId) }
            mainHandler.post { onDone(res) }
        }
    }

    private fun runCommandAsync(
        command: String,
        useRoot: Boolean,
        timeoutSeconds: Int,
        callback: (ExecResult) -> Unit
    ) {
        workerExecutor.execute {
            callback(executeShellSync(command, useRoot, timeoutSeconds))
        }
    }

    private fun runToggleStep(tile: TileConfig): ExecResult {
        val currentlyActive = computeToggleActiveSync(tile)
        return if (!currentlyActive) {
            val capturedDensity = tile.savedPrevDensity ?: captureDensityToken()
            val capturedSize = tile.savedPrevSize ?: captureSizeToken()
            if (tile.savedPrevDensity == null) {
                repository.updateRuntimeState(tile.slotId, refreshSystemUi = false) {
                    it.copy(savedPrevDensity = capturedDensity, savedPrevSize = capturedSize)
                }
            }
            val res = runTileScriptSync(tile, tile.onScript, capturedDensity, capturedSize)
            val newActive = if (tile.checkScript.isNotBlank()) {
                computeToggleActiveSync(tile)
            } else {
                res.exitCode == 0
            }
            repository.updateRuntimeState(tile.slotId, refreshSystemUi = false) {
                it.copy(lastStateActive = newActive)
            }
            recordRunLog(tile.slotId, "ON", res)
            res
        } else {
            val prevDensity = tile.savedPrevDensity ?: "reset"
            val prevSize = tile.savedPrevSize ?: "reset"
            val res = runTileScriptSync(tile, tile.offScript, prevDensity, prevSize)
            val newActive = if (tile.checkScript.isNotBlank()) {
                computeToggleActiveSync(tile)
            } else {
                res.exitCode != 0
            }
            repository.updateRuntimeState(tile.slotId, refreshSystemUi = false) {
                it.copy(
                    lastStateActive = newActive,
                    savedPrevDensity = if (res.exitCode == 0) null else it.savedPrevDensity,
                    savedPrevSize = if (res.exitCode == 0) null else it.savedPrevSize
                )
            }
            recordRunLog(tile.slotId, "OFF", res)
            res
        }
    }

    private fun runActionStep(tile: TileConfig): ExecResult {
        val prevDensity = captureDensityToken()
        val prevSize = captureSizeToken()
        val res = runTileScriptSync(tile, tile.onScript, prevDensity, prevSize)
        recordRunLog(tile.slotId, "ACTION", res)
        return res
    }

    private fun runCycleStep(tile: TileConfig): ExecResult {
        val steps = tile.cycleSteps
        if (steps.isEmpty()) {
            return ExecResult(1, "No cycle steps configured.", 0L)
        }
        val currentIdx = computeCycleIndexSync(tile)
        val nextIdx = (currentIdx + 1) % steps.size
        val step = steps[nextIdx]
        val prevDensity = captureDensityToken()
        val prevSize = captureSizeToken()
        val res = runTileScriptSync(tile, step.script, prevDensity, prevSize)
        repository.updateRuntimeState(tile.slotId, refreshSystemUi = false) {
            it.copy(lastCycleIndex = if (res.exitCode == 0) nextIdx else currentIdx)
        }
        recordRunLog(tile.slotId, "STEP ${nextIdx + 1}: ${step.label}", res)
        return res
    }

    private fun computeToggleActiveSync(tile: TileConfig): Boolean {
        val check = tile.checkScript.trim()
        if (check.isEmpty()) return tile.lastStateActive
        if (check.startsWith(PREFIX_DISPLAY_SIZE) || check.startsWith(PREFIX_DISPLAY_DENSITY)) {
            return evaluateInternalCheck(check).exitCode == 0
        }
        val res = executeShellSync(check, useRoot = tile.useRoot, timeoutSeconds = 3)
        return res.exitCode == 0
    }

    private fun computeCycleIndexSync(tile: TileConfig): Int {
        val steps = tile.cycleSteps
        if (steps.isEmpty()) return 0
        for (i in steps.indices) {
            val check = steps[i].checkScript.trim()
            if (check.isNotEmpty()) {
                val exit = if (check.startsWith(PREFIX_DISPLAY_SIZE) || check.startsWith(PREFIX_DISPLAY_DENSITY)) {
                    evaluateInternalCheck(check).exitCode
                } else {
                    executeShellSync(check, useRoot = tile.useRoot, timeoutSeconds = 2).exitCode
                }
                if (exit == 0) return i
            }
        }
        return tile.lastCycleIndex.coerceIn(0, steps.lastIndex)
    }

    private fun evaluateInternalCheck(token: String): ExecResult {
        val start = System.currentTimeMillis()
        return if (token.startsWith(PREFIX_DISPLAY_SIZE)) {
            val targets = token.removePrefix(PREFIX_DISPLAY_SIZE)
                .split('|')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            val current = Settings.Global.getString(appContext.contentResolver, "display_size_forced")
                ?.trim()
                ?.replace(',', 'x')
                .orEmpty()
            val matched = current.isNotEmpty() && targets.any { it.equals(current, ignoreCase = true) }
            val msg = "Fast size check: current=${current.ifEmpty { "Native" }} -> ${if (matched) "ACTIVE" else "INACTIVE"}"
            ExecResult(if (matched) 0 else 1, msg, System.currentTimeMillis() - start)
        } else {
            val targets = token.removePrefix(PREFIX_DISPLAY_DENSITY)
                .split('|')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            val current = Settings.Secure.getString(appContext.contentResolver, "display_density_forced")
                ?.trim()
                .orEmpty()
            val matched = current.isNotEmpty() && targets.any { it.equals(current, ignoreCase = true) }
            val msg = "Fast density check: current=${current.ifEmpty { "Physical" }} -> ${if (matched) "ACTIVE" else "INACTIVE"}"
            ExecResult(if (matched) 0 else 1, msg, System.currentTimeMillis() - start)
        }
    }

    private fun recordRunLog(slotId: Int, action: String, res: ExecResult) {
        repository.saveRunLog(
            slotId,
            TileRunLog(System.currentTimeMillis(), action, res.exitCode, res.durationMs, res.output)
        )
    }

    private fun runTileScriptSync(
        tile: TileConfig,
        script: String,
        prevDensity: String,
        prevSize: String
    ): ExecResult {
        val trimmed = script.trim()
        if (trimmed.isEmpty()) {
            return ExecResult(0, "(empty script)", 0L)
        }
        val fullScript = buildString {
            append("export SLOT_ID=").append(tile.slotId).append('\n')
            append("export TILE_LABEL=").append(shellQuote(tile.label)).append('\n')
            append("export PREV_DENSITY=").append(shellQuote(prevDensity)).append('\n')
            append("export PREV_SIZE=").append(shellQuote(prevSize)).append('\n')
            append(trimmed)
        }
        return executeShellSync(fullScript, tile.useRoot, tile.timeoutSeconds)
    }

    private fun executeShellSync(command: String, useRoot: Boolean, timeoutSeconds: Int): ExecResult {
        if (!useRoot) {
            return runOneShotCommand(command, useRoot = false, timeoutSeconds = timeoutSeconds)
        }
        return suExecutor.submit(Callable {
            runInsideWarmSu(command, timeoutSeconds)
        }).get()
    }

    private fun ensureWarmSuSession(): WarmShellSession? {
        warmSuSession?.takeIf { it.isAlive() }?.let { return it }
        warmSuSession?.closeQuietly()
        warmSuSession = null

        return try {
            val proc = ProcessBuilder("su")
                .redirectErrorStream(true)
                .start()
            val session = WarmShellSession(
                process = proc,
                writer = BufferedWriter(OutputStreamWriter(proc.outputStream, StandardCharsets.UTF_8)),
                reader = BufferedReader(InputStreamReader(proc.inputStream, StandardCharsets.UTF_8))
            )
            warmSuSession = session
            session
        } catch (_: Throwable) {
            lastSuFailureMs = System.currentTimeMillis()
            null
        }
    }

    private fun runInsideWarmSu(command: String, timeoutSeconds: Int): ExecResult {
        val start = System.currentTimeMillis()
        val session = ensureWarmSuSession()
            ?: return runOneShotCommand(command, useRoot = true, timeoutSeconds = timeoutSeconds)

        mainHandler.removeCallbacks(idleCloseRunnable)
        val marker = "__QS_END_${UUID.randomUUID().toString().replace("-", "")}__"
        val b64 = Base64.encodeToString(command.toByteArray(StandardCharsets.UTF_8), Base64.NO_WRAP)
        val payload = "sh -c \"\$(printf %s $b64 | base64 -d)\" </dev/null 2>&1\nprintf '\\n$marker:%d\\n' \"\$?\"\n"

        val completed = AtomicBoolean(false)
        val timedOutFlag = AtomicBoolean(false)
        val watchdog = Runnable {
            if (completed.compareAndSet(false, true)) {
                timedOutFlag.set(true)
                session.closeQuietly()
            }
        }

        return try {
            mainHandler.postDelayed(watchdog, timeoutSeconds * 1000L)
            session.writer.write(payload)
            session.writer.flush()

            val out = StringBuilder()
            var exitCode = -1
            var sawMarker = false
            while (true) {
                val line = session.reader.readLine() ?: break
                if (line.startsWith("$marker:")) {
                    exitCode = line.substringAfter("$marker:").trim().toIntOrNull() ?: 0
                    sawMarker = true
                    break
                }
                if (out.length < 4096) {
                    if (out.isNotEmpty()) out.append('\n')
                    out.append(line)
                }
            }
            mainHandler.removeCallbacks(watchdog)

            if (timedOutFlag.get()) {
                warmSuSession = null
                val partial = out.toString().trim()
                val msg = if (partial.isNotEmpty()) "$partial\n[Timed out after ${timeoutSeconds}s]" else "[Timed out after ${timeoutSeconds}s]"
                ExecResult(124, msg, System.currentTimeMillis() - start, timedOut = true)
            } else {
                completed.set(true)
                if (!sawMarker) {
                    session.closeQuietly()
                    warmSuSession = null
                    lastSuFailureMs = System.currentTimeMillis()
                    val msg = out.toString().trim().ifBlank { "Root access denied or su closed" }
                    ExecResult(-1, msg, System.currentTimeMillis() - start)
                } else {
                    lastSuActivityMs = System.currentTimeMillis()
                    scheduleIdleClose()
                    ExecResult(exitCode, out.toString().trim(), System.currentTimeMillis() - start)
                }
            }
        } catch (t: Throwable) {
            mainHandler.removeCallbacks(watchdog)
            session.closeQuietly()
            warmSuSession = null
            if (timedOutFlag.get()) {
                ExecResult(124, "[Timed out after ${timeoutSeconds}s]", System.currentTimeMillis() - start, timedOut = true)
            } else {
                lastSuFailureMs = System.currentTimeMillis()
                ExecResult(-1, t.message ?: t.javaClass.simpleName, System.currentTimeMillis() - start)
            }
        }
    }

    private fun runOneShotCommand(command: String, useRoot: Boolean, timeoutSeconds: Int): ExecResult {
        val start = System.currentTimeMillis()
        var process: Process? = null
        return try {
            val binary = if (useRoot) "su" else "sh"
            process = ProcessBuilder(binary, "-c", command)
                .redirectErrorStream(true)
                .start()

            val outBuilder = StringBuilder()
            val readerThread = Thread {
                runCatching {
                    process.inputStream.bufferedReader().use { reader ->
                        val buf = CharArray(1024)
                        var n: Int
                        while (reader.read(buf).also { n = it } != -1) {
                            if (outBuilder.length < 4096) {
                                outBuilder.append(buf, 0, n)
                            }
                        }
                    }
                }
            }
            readerThread.start()

            val finished = process.waitFor(timeoutSeconds.toLong(), TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                readerThread.join(300)
                return ExecResult(
                    exitCode = 124,
                    output = (outBuilder.toString().trim() + "\n[Timed out after ${timeoutSeconds}s]").trim(),
                    durationMs = System.currentTimeMillis() - start,
                    timedOut = true
                )
            }
            readerThread.join(500)
            ExecResult(
                exitCode = process.exitValue(),
                output = outBuilder.toString().trim(),
                durationMs = System.currentTimeMillis() - start
            )
        } catch (t: Throwable) {
            ExecResult(
                exitCode = -1,
                output = t.message ?: t.javaClass.simpleName,
                durationMs = System.currentTimeMillis() - start
            )
        } finally {
            runCatching { process?.destroy() }
        }
    }

    private fun shellQuote(value: String): String {
        return "'" + value.replace("'", "'\"'\"'") + "'"
    }
}
