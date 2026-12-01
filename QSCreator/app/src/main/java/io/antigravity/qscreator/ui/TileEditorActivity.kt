package io.antigravity.qscreator.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import io.antigravity.qscreator.QSCreatorApp
import io.antigravity.qscreator.R
import io.antigravity.qscreator.databinding.ActivityTileEditorBinding
import io.antigravity.qscreator.databinding.ItemCycleStepBinding
import io.antigravity.qscreator.model.CycleStep
import io.antigravity.qscreator.model.TileConfig
import io.antigravity.qscreator.model.TileIcons
import io.antigravity.qscreator.model.TileMode
import io.antigravity.qscreator.model.TilePresets

class TileEditorActivity : Activity() {

    companion object {
        private const val EXTRA_SLOT_ID = "extra_slot_id"
        private const val EXTRA_IS_CREATE = "extra_is_create"

        fun intentForEdit(context: Context, slotId: Int): Intent =
            Intent(context, TileEditorActivity::class.java)
                .putExtra(EXTRA_SLOT_ID, slotId)
                .putExtra(EXTRA_IS_CREATE, false)

        fun intentForCreate(context: Context, slotId: Int): Intent =
            Intent(context, TileEditorActivity::class.java)
                .putExtra(EXTRA_SLOT_ID, slotId)
                .putExtra(EXTRA_IS_CREATE, true)
    }

    private lateinit var binding: ActivityTileEditorBinding
    private lateinit var palette: UiThemeHelper.Palette
    private var slotId: Int = 1
    private var isCreateMode: Boolean = false
    private var selectedIconKey: String = "display"
    private var selectedMode: TileMode = TileMode.TOGGLE
    private val iconViews = mutableMapOf<String, LinearLayout>()
    private val cycleStepBindings = mutableListOf<ItemCycleStepBinding>()

    private val app: QSCreatorApp
        get() = application as QSCreatorApp

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityTileEditorBinding.inflate(layoutInflater)
        setContentView(binding.root)

        palette = UiThemeHelper.palette(this)
        UiThemeHelper.applyEdgeToEdgeInsets(this, binding.toolbar, binding.scrollEditor)

        resolveLaunchSlot()
        setupToolbar()
        applyThemeStyling()
        setupAdvancedSection()
        setupIconChips()
        setupModeToggle()
        setupTestButtons()
        loadInitialConfig()
        setupLivePreviewListeners()
    }

    private fun resolveLaunchSlot() {
        val qsComponent: ComponentName? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_COMPONENT_NAME, ComponentName::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_COMPONENT_NAME)
        }
        val fromQs = app.repository.slotIdFromComponent(qsComponent)
        slotId = fromQs ?: intent.getIntExtra(EXTRA_SLOT_ID, 1).coerceIn(1, 12)
        isCreateMode = intent.getBooleanExtra(EXTRA_IS_CREATE, false)
    }

    private fun setupToolbar() {
        binding.toolbar.title = if (isCreateMode) "Create Slot $slotId" else "Edit Slot $slotId"
        binding.toolbar.setNavigationIcon(R.drawable.ic_back)
        binding.toolbar.setNavigationOnClickListener { finish() }
        binding.toolbar.inflateMenu(R.menu.menu_editor)
        UiThemeHelper.tintToolbar(binding.toolbar, palette)

        binding.toolbar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_load_preset -> showPresetDialog()
                R.id.action_pin_qs -> {
                    val cfg = buildConfigFromUi(enableSlot = true)
                    app.repository.saveSlot(cfg)
                    TilePinHelper.requestPinTile(this, cfg)
                }
                R.id.action_save -> saveAndClose()
                R.id.action_delete_slot -> confirmDeleteSlot()
                else -> return@setOnMenuItemClickListener false
            }
            true
        }
    }

    private fun applyThemeStyling() {
        binding.cardPreviewPill.background = UiThemeHelper.roundedBox(this, palette.cardFillElevated, radiusDp = 22)
        binding.cardAdvancedHeader.background = UiThemeHelper.roundedBox(this, palette.cardFill, palette.border, radiusDp = 12)
        binding.cardOutput.background = UiThemeHelper.roundedBox(this, palette.cardFill, palette.border, radiusDp = 12)

        listOf(
            binding.etLabel,
            binding.etTimeoutSeconds,
            binding.etSubtitleOn,
            binding.etSubtitleOff,
            binding.etOnScript,
            binding.etOffScript,
            binding.etCheckScript,
            binding.etActionSubtitle,
            binding.etActionScript
        ).forEach { edit ->
            edit.background = UiThemeHelper.roundedBox(this, palette.cardFill, palette.border, radiusDp = 10)
        }

        UiThemeHelper.styleButton(binding.btnTestOn, palette, filled = true)
        UiThemeHelper.styleButton(binding.btnTestOff, palette, filled = true)
        UiThemeHelper.styleButton(binding.btnTestCheck, palette, filled = false)
        UiThemeHelper.styleButton(binding.btnTestAction, palette, filled = true)
        UiThemeHelper.styleButton(binding.btnAddCycleStep, palette, filled = false)
    }

    private fun setupAdvancedSection() {
        binding.cardAdvancedHeader.setOnClickListener {
            val expanding = binding.sectionAdvanced.visibility != View.VISIBLE
            binding.sectionAdvanced.visibility = if (expanding) View.VISIBLE else View.GONE
            updateAdvancedSummary()
        }
        binding.switchUseRoot.setOnCheckedChangeListener { _, _ -> updateAdvancedSummary() }
        binding.switchRequireUnlock.setOnCheckedChangeListener { _, _ -> updateAdvancedSummary() }
        afterTextChanged(binding.etTimeoutSeconds) { updateAdvancedSummary() }
    }

    private fun updateAdvancedSummary() {
        val rootStr = if (binding.switchUseRoot.isChecked) "Root: ON" else "Root: OFF"
        val timeoutStr = binding.etTimeoutSeconds.text?.toString()?.trim().orEmpty().ifBlank { "10" }
        val arrow = if (binding.sectionAdvanced.visibility == View.VISIBLE) "▴" else "▾"
        binding.tvAdvancedSummary.text = "Advanced Options ($rootStr • ${timeoutStr}s)  $arrow"
    }

    private fun setupIconChips() {
        binding.llIconsRow.removeAllViews()
        iconViews.clear()
        val padH = UiThemeHelper.dp(this, 10)
        val padV = UiThemeHelper.dp(this, 6)
        val iconPx = UiThemeHelper.dp(this, 18)
        val marginEndPx = UiThemeHelper.dp(this, 8)

        TileIcons.all.forEach { spec ->
            val pill = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(padH, padV, padH, padV)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginEnd = marginEndPx
                }
            }
            val iv = ImageView(this).apply {
                setImageResource(spec.drawableRes)
                setColorFilter(palette.textPrimary)
                layoutParams = LinearLayout.LayoutParams(iconPx, iconPx).apply {
                    marginEnd = UiThemeHelper.dp(this@TileEditorActivity, 6)
                }
            }
            val tv = TextView(this).apply {
                text = spec.displayName
                textSize = 12f
                setTextColor(palette.textPrimary)
            }
            pill.addView(iv)
            pill.addView(tv)
            pill.setOnClickListener {
                selectIcon(spec.key)
            }
            iconViews[spec.key] = pill
            binding.llIconsRow.addView(pill)
        }
    }

    private fun selectIcon(key: String) {
        selectedIconKey = key
        iconViews.forEach { (k, pill) ->
            val selected = k == key
            pill.background = UiThemeHelper.roundedBox(
                this,
                fillColor = if (selected) palette.accentTintBg else palette.cardFill,
                strokeColor = if (selected) palette.accent else palette.border,
                radiusDp = 18
            )
            val iv = pill.getChildAt(0) as ImageView
            val tv = pill.getChildAt(1) as TextView
            val tint = if (selected) palette.accent else palette.textPrimary
            iv.setColorFilter(tint)
            tv.setTextColor(tint)
        }
        updatePreviewCard()
    }

    private fun setupModeToggle() {
        binding.btnModeToggle.setOnClickListener { selectMode(TileMode.TOGGLE) }
        binding.btnModeAction.setOnClickListener { selectMode(TileMode.ACTION) }
        binding.btnModeCycle.setOnClickListener { selectMode(TileMode.CYCLE) }
        binding.btnAddCycleStep.setOnClickListener {
            if (cycleStepBindings.size >= 5) {
                Toast.makeText(this, "Maximum 5 cycle steps", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            addCycleStepRow(CycleStep("Step ${cycleStepBindings.size + 1}", "", ""))
        }
    }

    private fun selectMode(mode: TileMode) {
        selectedMode = mode
        UiThemeHelper.styleButton(binding.btnModeToggle, palette, mode == TileMode.TOGGLE)
        UiThemeHelper.styleButton(binding.btnModeAction, palette, mode == TileMode.ACTION)
        UiThemeHelper.styleButton(binding.btnModeCycle, palette, mode == TileMode.CYCLE)
        updateModeVisibility()
        updatePreviewCard()
    }

    private fun setupTestButtons() {
        binding.btnTestOn.setOnClickListener {
            runPreviewScript(binding.etOnScript.text?.toString().orEmpty(), "TEST ON")
        }
        binding.btnTestOff.setOnClickListener {
            runPreviewScript(binding.etOffScript.text?.toString().orEmpty(), "TEST OFF")
        }
        binding.btnTestCheck.setOnClickListener {
            runPreviewScript(binding.etCheckScript.text?.toString().orEmpty(), "TEST CHECK")
        }
        binding.btnTestAction.setOnClickListener {
            runPreviewScript(binding.etActionScript.text?.toString().orEmpty(), "TEST ACTION")
        }
    }

    private fun setupLivePreviewListeners() {
        afterTextChanged(binding.etLabel) { updatePreviewCard() }
        afterTextChanged(binding.etSubtitleOn) { updatePreviewCard() }
        afterTextChanged(binding.etSubtitleOff) { updatePreviewCard() }
        afterTextChanged(binding.etActionSubtitle) { updatePreviewCard() }
    }

    private fun loadInitialConfig() {
        val base = if (isCreateMode) {
            TilePresets.all.last().applyTo(TileConfig(slotId = slotId, enabled = true))
        } else {
            app.repository.getSlot(slotId)
        }
        applyConfigToUi(base)
    }

    private fun applyConfigToUi(cfg: TileConfig) {
        binding.etLabel.setText(cfg.label)
        binding.etSubtitleOn.setText(cfg.subtitleOn)
        binding.etSubtitleOff.setText(cfg.subtitleOff)
        binding.etActionSubtitle.setText(cfg.subtitleOff.ifBlank { cfg.subtitleOn })
        binding.etOnScript.setText(cfg.onScript)
        binding.etOffScript.setText(cfg.offScript)
        binding.etCheckScript.setText(cfg.checkScript)
        binding.etActionScript.setText(cfg.onScript)
        binding.switchUseRoot.isChecked = cfg.useRoot
        binding.switchRequireUnlock.isChecked = cfg.requireUnlock
        binding.etTimeoutSeconds.setText(cfg.timeoutSeconds.toString())

        selectIcon(cfg.iconKey)
        selectMode(cfg.mode)

        binding.containerCycleSteps.removeAllViews()
        cycleStepBindings.clear()
        val steps = cfg.cycleSteps.ifEmpty {
            listOf(
                CycleStep("Step 1", "", ""),
                CycleStep("Step 2", "", "")
            )
        }
        steps.forEach { addCycleStepRow(it) }

        app.repository.getRunLog(slotId)?.let { log ->
            binding.tvTestOutput.text =
                "[${log.action}] exit=${log.exitCode} (${log.durationMs}ms)\n${log.output.ifBlank { "(no output)" }}"
        }

        updateModeVisibility()
        updatePreviewCard()
        updateAdvancedSummary()
    }

    private fun addCycleStepRow(step: CycleStep) {
        val rowBinding = ItemCycleStepBinding.inflate(
            LayoutInflater.from(this),
            binding.containerCycleSteps,
            false
        )
        rowBinding.cardCycleStep.background = UiThemeHelper.roundedBox(this, palette.cardFill, palette.border, radiusDp = 12)
        listOf(rowBinding.etStepLabel, rowBinding.etStepScript, rowBinding.etStepCheck).forEach { edit ->
            edit.background = UiThemeHelper.roundedBox(this, Color.TRANSPARENT, palette.border, radiusDp = 8)
        }
        UiThemeHelper.styleButton(rowBinding.btnTestStep, palette, filled = true)
        UiThemeHelper.styleButton(rowBinding.btnRemoveStep, palette, filled = false)

        rowBinding.etStepLabel.setText(step.label)
        rowBinding.etStepScript.setText(step.script)
        rowBinding.etStepCheck.setText(step.checkScript)
        rowBinding.btnTestStep.setOnClickListener {
            val label = rowBinding.etStepLabel.text?.toString().orEmpty()
            runPreviewScript(rowBinding.etStepScript.text?.toString().orEmpty(), "TEST $label")
        }
        rowBinding.btnRemoveStep.setOnClickListener {
            if (cycleStepBindings.size <= 2) {
                Toast.makeText(this, "Cycle mode needs at least 2 steps", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            binding.containerCycleSteps.removeView(rowBinding.root)
            cycleStepBindings.remove(rowBinding)
            renumberCycleSteps()
        }
        cycleStepBindings.add(rowBinding)
        binding.containerCycleSteps.addView(rowBinding.root)
        renumberCycleSteps()
    }

    private fun renumberCycleSteps() {
        cycleStepBindings.forEachIndexed { index, b ->
            b.tvStepHeader.text = "Step ${index + 1}"
        }
    }

    private fun updateModeVisibility() {
        binding.sectionToggle.visibility = if (selectedMode == TileMode.TOGGLE) View.VISIBLE else View.GONE
        binding.sectionAction.visibility = if (selectedMode == TileMode.ACTION) View.VISIBLE else View.GONE
        binding.sectionCycle.visibility = if (selectedMode == TileMode.CYCLE) View.VISIBLE else View.GONE
    }

    private fun updatePreviewCard() {
        val label = binding.etLabel.text?.toString().orEmpty().ifBlank { "QS Slot $slotId" }
        binding.tvPreviewLabel.text = label
        binding.tvSlotBadge.text = "Slot %02d".format(slotId)
        binding.ivPreviewIcon.setImageResource(TileIcons.drawableRes(selectedIconKey))
        binding.ivPreviewIcon.setColorFilter(palette.accent)

        val previewSub = when (selectedMode) {
            TileMode.TOGGLE -> binding.etSubtitleOn.text?.toString().orEmpty()
                .ifBlank { binding.etSubtitleOff.text?.toString().orEmpty() }
            TileMode.ACTION -> binding.etActionSubtitle.text?.toString().orEmpty()
            TileMode.CYCLE -> cycleStepBindings.firstOrNull()?.etStepLabel?.text?.toString().orEmpty()
        }
        binding.tvPreviewSubtitle.text = previewSub.ifBlank { selectedMode.name }
    }

    private fun runPreviewScript(script: String, label: String) {
        if (script.isBlank()) {
            binding.tvTestOutput.text = "[$label] Script is empty."
            return
        }
        binding.tvTestOutput.text = "[$label] Running..."
        val tempCfg = buildConfigFromUi(enableSlot = true)
        app.shellRunner.runAdHocScript(tempCfg, script, label) { res ->
            val out = res.output.ifBlank { "(no output)" }
            binding.tvTestOutput.text = "[$label] exit=${res.exitCode} • ${res.durationMs}ms\n$out"
        }
    }

    private fun showPresetDialog() {
        val presets = TilePresets.all
        val titles = presets.map { "${it.title}\n${it.description}" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Load Preset Template")
            .setItems(titles) { _, which ->
                val current = buildConfigFromUi(enableSlot = true)
                val applied = presets[which].applyTo(current).copy(slotId = slotId, enabled = true)
                applyConfigToUi(applied)
                Toast.makeText(this, "Loaded: ${presets[which].title}", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun buildConfigFromUi(enableSlot: Boolean): TileConfig {
        val existing = app.repository.getSlot(slotId)
        val label = binding.etLabel.text?.toString()?.trim().orEmpty().ifBlank { "QS Slot $slotId" }
        val timeout = binding.etTimeoutSeconds.text?.toString()?.toIntOrNull()?.coerceIn(2, 60) ?: 10

        val onScript = when (selectedMode) {
            TileMode.ACTION -> binding.etActionScript.text?.toString().orEmpty()
            else -> binding.etOnScript.text?.toString().orEmpty()
        }
        val subtitleOff = when (selectedMode) {
            TileMode.ACTION -> binding.etActionSubtitle.text?.toString()?.trim().orEmpty()
            else -> binding.etSubtitleOff.text?.toString()?.trim().orEmpty()
        }
        val steps = cycleStepBindings.mapIndexed { idx, row ->
            CycleStep(
                label = row.etStepLabel.text?.toString()?.trim().orEmpty().ifBlank { "Step ${idx + 1}" },
                script = row.etStepScript.text?.toString().orEmpty(),
                checkScript = row.etStepCheck.text?.toString().orEmpty()
            )
        }

        return existing.copy(
            slotId = slotId,
            enabled = enableSlot,
            label = label,
            subtitleOn = binding.etSubtitleOn.text?.toString()?.trim().orEmpty(),
            subtitleOff = subtitleOff,
            iconKey = selectedIconKey,
            mode = selectedMode,
            useRoot = binding.switchUseRoot.isChecked,
            requireUnlock = binding.switchRequireUnlock.isChecked,
            timeoutSeconds = timeout,
            onScript = onScript,
            offScript = binding.etOffScript.text?.toString().orEmpty(),
            checkScript = binding.etCheckScript.text?.toString().orEmpty(),
            cycleSteps = steps
        )
    }

    private fun saveAndClose() {
        val cfg = buildConfigFromUi(enableSlot = true)
        app.repository.saveSlot(cfg)
        Toast.makeText(this, "Saved \"${cfg.label}\" (Slot $slotId)", Toast.LENGTH_SHORT).show()
        finish()
    }

    private fun confirmDeleteSlot() {
        AlertDialog.Builder(this)
            .setTitle("Disable & Clear Slot $slotId?")
            .setMessage("This removes Slot $slotId from the Quick Settings drawer and clears its script.")
            .setPositiveButton("Delete") { _, _ ->
                app.repository.disableAndClearSlot(slotId)
                Toast.makeText(this, "Slot $slotId disabled & cleared", Toast.LENGTH_SHORT).show()
                finish()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun afterTextChanged(view: TextView, action: () -> Unit) {
        view.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) = action()
        })
    }
}
