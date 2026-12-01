package io.antigravity.qscreator.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import io.antigravity.qscreator.QSCreatorApp
import io.antigravity.qscreator.R
import io.antigravity.qscreator.data.TileRepository
import io.antigravity.qscreator.databinding.ActivityMainBinding
import io.antigravity.qscreator.databinding.ItemTileCardBinding
import io.antigravity.qscreator.model.TileConfig
import io.antigravity.qscreator.model.TileIcons
import io.antigravity.qscreator.model.TileMode
import io.antigravity.qscreator.model.TileRunLog
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var palette: UiThemeHelper.Palette
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    private val app: QSCreatorApp
        get() = application as QSCreatorApp

    private val repoListener: () -> Unit = {
        refreshUi()
    }

    private val crossProcessReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            refreshUi()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        palette = UiThemeHelper.palette(this)
        UiThemeHelper.applyEdgeToEdgeInsets(this, binding.toolbar, binding.scrollMain)

        setupToolbar()
        applyThemeStyling()

        binding.btnCheckRoot.setOnClickListener { checkRootStatus() }
        binding.btnNewTile.setOnClickListener { createNewTile() }

        checkRootStatus()
    }

    override fun onStart() {
        super.onStart()
        app.repository.addListener(repoListener)
        val filter = IntentFilter(TileRepository.ACTION_TILES_CHANGED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(crossProcessReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(crossProcessReceiver, filter)
        }
        refreshUi()
        syncLiveToggleStates()
    }

    override fun onStop() {
        super.onStop()
        app.repository.removeListener(repoListener)
        runCatching { unregisterReceiver(crossProcessReceiver) }
    }

    private fun applyThemeStyling() {
        binding.cardRootBanner.background = UiThemeHelper.roundedBox(
            this,
            fillColor = palette.cardFillElevated,
            radiusDp = 14
        )
        UiThemeHelper.styleButton(binding.btnCheckRoot, palette, filled = false)
        UiThemeHelper.styleButton(binding.btnNewTile, palette, filled = true)
    }

    private fun setupToolbar() {
        binding.toolbar.inflateMenu(R.menu.menu_main)
        UiThemeHelper.tintToolbar(binding.toolbar, palette)
        binding.toolbar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_emergency_reset -> showEmergencyResetDialog()
                R.id.action_export_json -> exportJson()
                R.id.action_import_json -> showImportJsonDialog()
                else -> return@setOnMenuItemClickListener false
            }
            true
        }
    }

    private fun refreshUi() {
        val enabled = app.repository.getEnabledSlots()
        val logs = app.repository.getAllRunLogs()
        renderTileCards(enabled, logs)
        binding.tvEmptyState.visibility = if (enabled.isEmpty()) View.VISIBLE else View.GONE
        binding.tvDisplaySummary.text = app.shellRunner.readCurrentDisplaySummary()
    }

    private fun renderTileCards(tiles: List<TileConfig>, logs: Map<Int, TileRunLog>) {
        binding.llTilesContainer.removeAllViews()
        val inflater = LayoutInflater.from(this)
        val isTwoCol = resources.configuration.smallestScreenWidthDp >= 600 &&
            resources.configuration.screenWidthDp >= 720

        if (!isTwoCol) {
            tiles.forEach { tile ->
                val card = createTileCardView(inflater, binding.llTilesContainer, tile, logs[tile.slotId])
                binding.llTilesContainer.addView(card)
            }
            return
        }

        var row: LinearLayout? = null
        tiles.forEachIndexed { idx, tile ->
            if (idx % 2 == 0) {
                row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                }
                binding.llTilesContainer.addView(row)
            }
            val currentRow = row ?: return@forEachIndexed
            val card = createTileCardView(inflater, currentRow, tile, logs[tile.slotId])
            val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (idx % 2 == 0) marginEnd = UiThemeHelper.dp(this@MainActivity, 5)
                else marginStart = UiThemeHelper.dp(this@MainActivity, 5)
                bottomMargin = UiThemeHelper.dp(this@MainActivity, 10)
            }
            card.layoutParams = lp
            currentRow.addView(card)
        }
        if (tiles.size % 2 == 1 && row != null) {
            val spacer = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, 0, 1f).apply {
                    marginStart = UiThemeHelper.dp(this@MainActivity, 5)
                }
            }
            row?.addView(spacer)
        }
    }

    private fun createTileCardView(
        inflater: LayoutInflater,
        parent: LinearLayout,
        tile: TileConfig,
        log: TileRunLog?
    ): View {
        val b = ItemTileCardBinding.inflate(inflater, parent, false)
        b.cardTile.background = UiThemeHelper.roundedBox(
            this,
            fillColor = palette.cardFill,
            strokeColor = palette.border,
            strokeDp = 1,
            radiusDp = 16
        )
        b.iconContainer.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(palette.accentTintBg)
        }
        b.ivTileIcon.setImageResource(TileIcons.drawableRes(tile.iconKey))
        b.ivTileIcon.setColorFilter(palette.accent)

        b.tvTileTitle.text = tile.label.ifBlank { "QS Slot ${tile.slotId}" }
        val subtitle = when (tile.mode) {
            TileMode.TOGGLE -> if (tile.lastStateActive) tile.subtitleOn else tile.subtitleOff
            TileMode.ACTION -> tile.subtitleOff.ifBlank { tile.subtitleOn }
            TileMode.CYCLE -> tile.cycleSteps.getOrNull(tile.lastCycleIndex)?.label ?: "Cycle"
        }
        b.tvTileSubtitle.text = subtitle.ifBlank { "${tile.mode.name} tile" }

        when (tile.mode) {
            TileMode.TOGGLE -> {
                b.tvStateBadge.text = if (tile.lastStateActive) "ACTIVE" else "INACTIVE"
                b.btnRunTile.text = if (tile.lastStateActive) "Turn OFF" else "Turn ON"
                val badgeBg = if (tile.lastStateActive) palette.accentTintBg else palette.cardFillElevated
                b.tvStateBadge.background = UiThemeHelper.roundedBox(this, badgeBg, radiusDp = 12)
                b.tvStateBadge.setTextColor(if (tile.lastStateActive) palette.accent else palette.textSecondary)
            }
            TileMode.ACTION -> {
                b.tvStateBadge.text = "ACTION"
                b.btnRunTile.text = "Run"
                b.tvStateBadge.background = UiThemeHelper.roundedBox(this, palette.cardFillElevated, radiusDp = 12)
                b.tvStateBadge.setTextColor(palette.textSecondary)
            }
            TileMode.CYCLE -> {
                val idx = tile.lastCycleIndex + 1
                val total = tile.cycleSteps.size.coerceAtLeast(1)
                b.tvStateBadge.text = "STEP $idx/$total"
                b.btnRunTile.text = "Next"
                b.tvStateBadge.background = UiThemeHelper.roundedBox(this, palette.accentTintBg, radiusDp = 12)
                b.tvStateBadge.setTextColor(palette.accent)
            }
        }

        val priv = if (tile.useRoot) "su" else "sh"
        b.tvSlotMeta.text = "Slot %02d • %s • %s".format(Locale.US, tile.slotId, tile.mode.name, priv)

        if (log != null) {
            b.tvLastRun.visibility = View.VISIBLE
            val ts = timeFormat.format(Date(log.timestampMs))
            val outSnippet = log.output.replace('\n', ' ').take(90)
            val suffix = if (outSnippet.isNotBlank()) " — $outSnippet" else ""
            b.tvLastRun.text = "Last [$ts] ${log.action}: exit=${log.exitCode} (${log.durationMs}ms)$suffix"
        } else {
            b.tvLastRun.visibility = View.GONE
        }

        UiThemeHelper.styleButton(b.btnRunTile, palette, filled = true)
        UiThemeHelper.styleButton(b.btnPinTile, palette, filled = false)
        UiThemeHelper.styleButton(b.btnEditTile, palette, filled = false)

        b.cardTile.setOnClickListener {
            startActivity(TileEditorActivity.intentForEdit(this, tile.slotId))
        }
        b.btnRunTile.setOnClickListener {
            app.shellRunner.triggerTileClick(tile.slotId, showErrorToast = true) { res ->
                val status = if (res.exitCode == 0) "OK (${res.durationMs}ms)" else "exit=${res.exitCode}"
                Toast.makeText(this, "${tile.label}: $status", Toast.LENGTH_SHORT).show()
                refreshUi()
            }
        }
        b.btnPinTile.setOnClickListener {
            TilePinHelper.requestPinTile(this, tile)
        }
        b.btnEditTile.setOnClickListener {
            startActivity(TileEditorActivity.intentForEdit(this, tile.slotId))
        }
        return b.root
    }

    private fun syncLiveToggleStates() {
        app.repository.getEnabledSlots().forEach { tile ->
            when (tile.mode) {
                TileMode.TOGGLE -> {
                    if (tile.checkScript.isNotBlank()) {
                        app.shellRunner.queryLiveToggleActive(tile) { }
                    }
                }
                TileMode.CYCLE -> {
                    if (tile.cycleSteps.any { it.checkScript.isNotBlank() }) {
                        app.shellRunner.queryLiveCycleIndex(tile) { }
                    }
                }
                TileMode.ACTION -> Unit
            }
        }
    }

    private fun checkRootStatus() {
        binding.tvRootStatus.text = getString(R.string.root_checking)
        app.shellRunner.checkRootAccess { granted, output ->
            binding.tvRootStatus.text = if (granted) {
                getString(R.string.root_ready)
            } else {
                "${getString(R.string.root_missing)} ($output)"
            }
        }
    }

    private fun createNewTile() {
        val nextSlot = app.repository.findNextFreeSlotId()
        if (nextSlot == null) {
            Toast.makeText(
                this,
                "All ${TileRepository.MAX_SLOTS} Quick Settings slots are already active.",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        startActivity(TileEditorActivity.intentForCreate(this, nextSlot))
    }

    private fun showEmergencyResetDialog() {
        val savedPrev = app.repository.getAllSlots().firstOrNull { it.savedPrevDensity != null }?.savedPrevDensity
        val options = if (savedPrev != null) {
            arrayOf("Reset Size + Restore $savedPrev DPI", "Reset Size & Density (Native)")
        } else {
            arrayOf("Reset Size & Density (Native)")
        }
        AlertDialog.Builder(this)
            .setTitle("Emergency Display Reset")
            .setItems(options) { _, which ->
                val targetDensity = if (savedPrev != null && which == 0) savedPrev else "reset"
                app.shellRunner.runEmergencyReset(targetDensity) { res ->
                    val msg = if (res.exitCode == 0) "Display reset complete" else "Failed: ${res.output}"
                    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                    syncLiveToggleStates()
                    refreshUi()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun exportJson() {
        val json = app.repository.exportJson()
        val clipboard = getSystemService(ClipboardManager::class.java)
        clipboard?.setPrimaryClip(ClipData.newPlainText("QS Creator Tiles JSON", json))

        AlertDialog.Builder(this)
            .setTitle("Exported Tiles JSON (Copied)")
            .setMessage(json)
            .setPositiveButton("OK", null)
            .show()
    }

    private fun showImportJsonDialog() {
        val input = EditText(this).apply {
            hint = "Paste exported QS Creator JSON here"
            minLines = 6
            maxLines = 12
            textSize = 12f
        }
        AlertDialog.Builder(this)
            .setTitle("Import Tiles JSON")
            .setView(input)
            .setPositiveButton("Import") { _, _ ->
                val raw = input.text?.toString().orEmpty()
                app.repository.importJson(raw)
                    .onSuccess { count ->
                        Toast.makeText(this, "Imported $count tile(s)", Toast.LENGTH_SHORT).show()
                        refreshUi()
                    }
                    .onFailure { err ->
                        Toast.makeText(this, "Import failed: ${err.message}", Toast.LENGTH_LONG).show()
                    }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
