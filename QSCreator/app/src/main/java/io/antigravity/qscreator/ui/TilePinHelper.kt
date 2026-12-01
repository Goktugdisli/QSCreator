package io.antigravity.qscreator.ui

import android.app.Activity
import android.app.StatusBarManager
import android.graphics.drawable.Icon
import android.os.Build
import android.widget.Toast
import io.antigravity.qscreator.QSCreatorApp
import io.antigravity.qscreator.model.TileConfig
import io.antigravity.qscreator.model.TileIcons

/**
 * Shared helper for requesting SystemUI to pin a configured tile slot to Quick Settings.
 */
object TilePinHelper {
    fun requestPinTile(activity: Activity, tile: TileConfig) {
        val app = activity.application as QSCreatorApp
        val enabledTile = if (!tile.enabled) {
            tile.copy(enabled = true).also { app.repository.saveSlot(it) }
        } else {
            tile
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            Toast.makeText(
                activity,
                "Open Quick Settings -> Edit -> drag \"${enabledTile.label}\" into your panel.",
                Toast.LENGTH_LONG
            ).show()
            return
        }

        val sbm = activity.getSystemService(StatusBarManager::class.java)
        if (sbm == null) {
            Toast.makeText(activity, "StatusBarManager unavailable", Toast.LENGTH_SHORT).show()
            return
        }

        val component = app.repository.componentNameForSlot(activity, enabledTile.slotId)
        val icon = Icon.createWithResource(activity, TileIcons.drawableRes(enabledTile.iconKey))
        val label = enabledTile.label.ifBlank { "QS Slot ${enabledTile.slotId}" }

        sbm.requestAddTileService(component, label, icon, activity.mainExecutor) { result ->
            val msg = when (result) {
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ->
                    "\"$label\" added to Quick Settings"
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED ->
                    "\"$label\" is already in Quick Settings"
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED ->
                    "Tile add cancelled"
                else ->
                    "Quick Settings returned code $result (you can also add from QS Edit drawer)"
            }
            Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
        }
    }
}
