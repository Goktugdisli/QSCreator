package io.antigravity.qscreator.model

import org.json.JSONArray
import org.json.JSONObject

enum class TileMode {
    TOGGLE,
    ACTION,
    CYCLE
}

data class CycleStep(
    val label: String,
    val script: String,
    val checkScript: String = ""
) {
    fun toJson(): JSONObject = JSONObject()
        .put("label", label)
        .put("script", script)
        .put("checkScript", checkScript)

    companion object {
        fun fromJson(obj: JSONObject): CycleStep = CycleStep(
            label = obj.optString("label", "Step"),
            script = obj.optString("script", ""),
            checkScript = obj.optString("checkScript", "")
        )
    }
}

data class TileRunLog(
    val timestampMs: Long,
    val action: String,
    val exitCode: Int,
    val durationMs: Long,
    val output: String
) {
    fun toJson(): JSONObject = JSONObject()
        .put("timestampMs", timestampMs)
        .put("action", action)
        .put("exitCode", exitCode)
        .put("durationMs", durationMs)
        .put("output", output)

    companion object {
        fun fromJson(obj: JSONObject): TileRunLog = TileRunLog(
            timestampMs = obj.optLong("timestampMs", 0L),
            action = obj.optString("action", ""),
            exitCode = obj.optInt("exitCode", -1),
            durationMs = obj.optLong("durationMs", 0L),
            output = obj.optString("output", "")
        )
    }
}

/**
 * Full configuration and runtime state for one Quick Settings tile slot (1..12).
 */
data class TileConfig(
    val slotId: Int,
    val enabled: Boolean = false,
    val label: String = "QS Slot $slotId",
    val subtitleOn: String = "",
    val subtitleOff: String = "",
    val iconKey: String = "terminal",
    val mode: TileMode = TileMode.TOGGLE,
    val useRoot: Boolean = true,
    val requireUnlock: Boolean = false,
    val timeoutSeconds: Int = 10,
    val onScript: String = "",
    val offScript: String = "",
    val checkScript: String = "",
    val cycleSteps: List<CycleStep> = emptyList(),
    val lastStateActive: Boolean = false,
    val lastCycleIndex: Int = 0,
    val savedPrevDensity: String? = null,
    val savedPrevSize: String? = null
) {
    fun toJson(): JSONObject {
        val stepsArr = JSONArray()
        cycleSteps.forEach { stepsArr.put(it.toJson()) }
        return JSONObject().apply {
            put("slotId", slotId)
            put("enabled", enabled)
            put("label", label)
            put("subtitleOn", subtitleOn)
            put("subtitleOff", subtitleOff)
            put("iconKey", iconKey)
            put("mode", mode.name)
            put("useRoot", useRoot)
            put("requireUnlock", requireUnlock)
            put("timeoutSeconds", timeoutSeconds)
            put("onScript", onScript)
            put("offScript", offScript)
            put("checkScript", checkScript)
            put("cycleSteps", stepsArr)
            put("lastStateActive", lastStateActive)
            put("lastCycleIndex", lastCycleIndex)
            if (savedPrevDensity != null) put("savedPrevDensity", savedPrevDensity)
            if (savedPrevSize != null) put("savedPrevSize", savedPrevSize)
        }
    }

    companion object {
        fun fromJson(obj: JSONObject): TileConfig {
            val modeName = obj.optString("mode", TileMode.TOGGLE.name)
            val parsedMode = runCatching { TileMode.valueOf(modeName) }.getOrDefault(TileMode.TOGGLE)
            val stepsJson = obj.optJSONArray("cycleSteps") ?: JSONArray()
            val steps = buildList {
                for (i in 0 until stepsJson.length()) {
                    stepsJson.optJSONObject(i)?.let { add(CycleStep.fromJson(it)) }
                }
            }
            val slot = obj.optInt("slotId", 1).coerceIn(1, 12)
            return TileConfig(
                slotId = slot,
                enabled = obj.optBoolean("enabled", false),
                label = obj.optString("label", "QS Slot $slot"),
                subtitleOn = obj.optString("subtitleOn", ""),
                subtitleOff = obj.optString("subtitleOff", ""),
                iconKey = obj.optString("iconKey", "terminal"),
                mode = parsedMode,
                useRoot = obj.optBoolean("useRoot", true),
                requireUnlock = obj.optBoolean("requireUnlock", false),
                timeoutSeconds = obj.optInt("timeoutSeconds", 10).coerceIn(2, 60),
                onScript = obj.optString("onScript", ""),
                offScript = obj.optString("offScript", ""),
                checkScript = obj.optString("checkScript", ""),
                cycleSteps = steps,
                lastStateActive = obj.optBoolean("lastStateActive", false),
                lastCycleIndex = obj.optInt("lastCycleIndex", 0),
                savedPrevDensity = obj.optString("savedPrevDensity", "").ifBlank { null },
                savedPrevSize = obj.optString("savedPrevSize", "").ifBlank { null }
            )
        }
    }
}
