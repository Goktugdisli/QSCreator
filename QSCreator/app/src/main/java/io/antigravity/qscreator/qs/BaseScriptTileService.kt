package io.antigravity.qscreator.qs

import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import io.antigravity.qscreator.QSCreatorApp
import io.antigravity.qscreator.model.TileConfig
import io.antigravity.qscreator.model.TileIcons
import io.antigravity.qscreator.model.TileMode

/**
 * Shared Quick Settings TileService base for all manifest tile slots (01..12).
 */
abstract class BaseScriptTileService : TileService() {

    protected abstract val slotId: Int

    private val app: QSCreatorApp
        get() = application as QSCreatorApp

    override fun onTileAdded() {
        super.onTileAdded()
        refreshTileVisuals()
    }

    override fun onStartListening() {
        super.onStartListening()
        val config = app.repository.getSlot(slotId)
        if (config.useRoot) {
            app.shellRunner.prewarmRootIfNeeded()
        }
        refreshTileVisuals()
    }

    override fun onClick() {
        super.onClick()
        val config = app.repository.getSlot(slotId)
        val runAction = {
            app.shellRunner.triggerTileClick(slotId, showErrorToast = true) {
                val updated = app.repository.getSlot(slotId)
                applyTileConfig(updated, active = updated.lastStateActive, cycleIdx = updated.lastCycleIndex)
            }
        }
        if (config.requireUnlock && isLocked) {
            unlockAndRun(runAction)
        } else {
            runAction()
        }
    }

    private fun refreshTileVisuals() {
        val config = app.repository.getSlot(slotId)
        applyTileConfig(config, active = config.lastStateActive, cycleIdx = config.lastCycleIndex)

        when (config.mode) {
            TileMode.TOGGLE -> {
                if (config.checkScript.isNotBlank()) {
                    app.shellRunner.queryLiveToggleActive(config) { liveActive ->
                        applyTileConfig(app.repository.getSlot(slotId), active = liveActive, cycleIdx = 0)
                    }
                }
            }
            TileMode.CYCLE -> {
                if (config.cycleSteps.any { it.checkScript.isNotBlank() }) {
                    app.shellRunner.queryLiveCycleIndex(config) { liveIdx ->
                        applyTileConfig(app.repository.getSlot(slotId), active = true, cycleIdx = liveIdx)
                    }
                }
            }
            TileMode.ACTION -> Unit
        }
    }

    private fun applyTileConfig(config: TileConfig, active: Boolean, cycleIdx: Int) {
        val tile = qsTile ?: return
        tile.label = config.label.ifBlank { "QS Slot ${config.slotId}" }
        tile.icon = Icon.createWithResource(this, TileIcons.drawableRes(config.iconKey))

        when (config.mode) {
            TileMode.TOGGLE -> {
                tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val sub = if (active) config.subtitleOn else config.subtitleOff
                    tile.subtitle = sub.ifBlank { null }
                }
            }
            TileMode.ACTION -> {
                tile.state = Tile.STATE_INACTIVE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = config.subtitleOff.ifBlank { config.subtitleOn }.ifBlank { null }
                }
            }
            TileMode.CYCLE -> {
                tile.state = if (config.cycleSteps.isNotEmpty()) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val stepLabel = config.cycleSteps.getOrNull(cycleIdx)?.label
                    tile.subtitle = stepLabel?.ifBlank { null }
                }
            }
        }
        runCatching { tile.updateTile() }
    }
}
