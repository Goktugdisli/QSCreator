package io.antigravity.qscreator.model

import io.antigravity.qscreator.R

/**
 * Registry of built-in Quick Settings vector icons available per tile slot.
 */
object TileIcons {
    data class IconSpec(
        val key: String,
        val displayName: String,
        val drawableRes: Int
    )

    val all: List<IconSpec> = listOf(
        IconSpec("display", "Display", R.drawable.ic_tile_display),
        IconSpec("cast", "Cast", R.drawable.ic_tile_cast),
        IconSpec("aspect", "Aspect 16:9", R.drawable.ic_tile_aspect),
        IconSpec("refresh", "Refresh", R.drawable.ic_tile_refresh),
        IconSpec("terminal", "Script", R.drawable.ic_tile_terminal),
        IconSpec("bolt", "Boost", R.drawable.ic_tile_bolt),
        IconSpec("wifi", "Wi-Fi", R.drawable.ic_tile_wifi),
        IconSpec("layers", "Layers", R.drawable.ic_tile_layers),
        IconSpec("tune", "Tune", R.drawable.ic_tile_tune),
        IconSpec("power", "Power", R.drawable.ic_tile_power)
    )

    private val byKey: Map<String, IconSpec> = all.associateBy { it.key }

    fun drawableRes(key: String): Int = byKey[key]?.drawableRes ?: R.drawable.ic_tile_terminal
}
