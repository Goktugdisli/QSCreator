package io.antigravity.qscreator.model

/**
 * Reusable preset templates for quick tile creation.
 */
object TilePresets {
    data class Preset(
        val id: String,
        val title: String,
        val description: String,
        val applyTo: (TileConfig) -> TileConfig
    )

    val all: List<Preset> = listOf(
        Preset(
            id = "adb_wifi",
            title = "ADB over Wi-Fi (Port 5555)",
            description = "Toggles TCP/IP ADB listening on port 5555.",
            applyTo = { current ->
                current.copy(
                    label = "ADB Wi-Fi",
                    subtitleOn = "Port 5555 ON",
                    subtitleOff = "USB Only",
                    iconKey = "wifi",
                    mode = TileMode.TOGGLE,
                    useRoot = true,
                    onScript = "setprop service.adb.tcp.port 5555 && stop adbd && start adbd",
                    offScript = "setprop service.adb.tcp.port -1 && stop adbd && start adbd",
                    checkScript = "getprop service.adb.tcp.port | grep -qx '5555'"
                )
            }
        ),
        Preset(
            id = "display_reset",
            title = "Display Size & DPI Reset (One-Shot)",
            description = "Resets forced display size and density overrides back to native.",
            applyTo = { current ->
                current.copy(
                    label = "Reset Display",
                    subtitleOff = "Restore native size & DPI",
                    iconKey = "display",
                    mode = TileMode.ACTION,
                    useRoot = true,
                    onScript = "cmd window size reset && cmd window density reset"
                )
            }
        ),
        Preset(
            id = "blank",
            title = "Blank Custom Root Script",
            description = "Start empty with custom ON/OFF, One-Shot, or Cycle scripts.",
            applyTo = { current ->
                current.copy(
                    label = "Custom Tile ${current.slotId}",
                    subtitleOn = "Active",
                    subtitleOff = "Idle",
                    iconKey = "terminal",
                    mode = TileMode.TOGGLE,
                    useRoot = true,
                    onScript = "# Script to run when turning ON",
                    offScript = "# Script to run when turning OFF",
                    checkScript = ""
                )
            }
        )
    )
}
