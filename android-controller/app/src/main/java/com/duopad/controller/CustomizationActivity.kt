package com.duopad.controller

import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.duopad.controller.databinding.ActivityCustomizationBinding

class CustomizationActivity : AppCompatActivity() {

    private lateinit var binding: ActivityCustomizationBinding
    private var prefs: PlayerPrefs = PlayerPrefs()

    private var activeTab = 0
    private var loadingUi = false
    private var layoutDirty = false

    private val themeOrder = listOf(
        Theme.DUO, Theme.AURORA, Theme.EMBER, Theme.ACID,
        Theme.VIOLET, Theme.ICE, Theme.MONO, Theme.CUSTOM
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityCustomizationBinding.inflate(layoutInflater)
        setContentView(binding.root)

        PreferencesManager.init(this)
        prefs = PreferencesManager.load()

        binding.btnBack.setOnClickListener { finish() }
        binding.tabLook.setOnClickListener { selectTab(0) }
        binding.tabMapping.setOnClickListener { selectTab(1) }
        binding.tabLayout.setOnClickListener { selectTab(2) }

        buildThemeChips()
        loadLookIntoUI()
        setupLookListeners()
        buildMappingList()
        setupMappingListeners()
        setupLayoutTab()
        selectTab(0)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private fun pillBackground(fill: Int, stroke: Int?, radiusDp: Float = 22f): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusDp * resources.displayMetrics.density
            setColor(fill)
            if (stroke != null) setStroke(dp(2), stroke)
        }

    private fun savePrefs() {
        PreferencesManager.save(prefs)
    }

    // ── Tabs ──

    private fun selectTab(index: Int) {
        if (activeTab == 2 && layoutDirty && index != 2) {
            persistLayout()
        }
        activeTab = index
        binding.panelLook.visibility = if (index == 0) View.VISIBLE else View.GONE
        binding.panelMapping.visibility = if (index == 1) View.VISIBLE else View.GONE
        binding.panelLayout.visibility = if (index == 2) View.VISIBLE else View.GONE
        styleTabs()
    }

    private fun styleTabs() {
        val accent = Color.parseColor("#22E4FF")
        val inactiveFill = Color.parseColor("#07131C")
        val inactiveStroke = Color.parseColor("#1E3A4C")
        val darkText = Color.parseColor("#04070D")
        val dimText = Color.parseColor("#8FA7BC")
        val tabs = listOf(binding.tabLook, binding.tabMapping, binding.tabLayout)
        tabs.forEachIndexed { i, tv ->
            val selected = i == activeTab
            tv.background = pillBackground(
                if (selected) accent else inactiveFill,
                if (selected) accent else inactiveStroke
            )
            tv.setTextColor(if (selected) darkText else dimText)
        }
    }

    // ── Look & LEDs ──

    private fun themePrimary(theme: Theme): Int = when (theme) {
        Theme.DUO -> Color.parseColor("#22E4FF")
        Theme.AURORA -> Color.parseColor("#34D399")
        Theme.EMBER -> Color.parseColor("#FB923C")
        Theme.ACID -> Color.parseColor("#A3E635")
        Theme.VIOLET -> Color.parseColor("#A78BFA")
        Theme.ICE -> Color.parseColor("#7DD3FC")
        Theme.MONO -> Color.parseColor("#E5E7EB")
        Theme.CUSTOM -> parseColorSafe(prefs.customAccentColor, "#22E4FF")
    }

    private fun themeName(theme: Theme): String = when (theme) {
        Theme.DUO -> "Duo"
        Theme.AURORA -> "Aurora"
        Theme.EMBER -> "Ember"
        Theme.ACID -> "Acid"
        Theme.VIOLET -> "Violet"
        Theme.ICE -> "Ice"
        Theme.MONO -> "Mono"
        Theme.CUSTOM -> "Custom"
    }

    private fun parseColorSafe(hex: String, fallback: String): Int =
        try { Color.parseColor(hex) } catch (_: Exception) { Color.parseColor(fallback) }

    private fun buildThemeChips() {
        binding.themeChips.removeAllViews()
        val darkText = Color.parseColor("#04070D")
        val dimText = Color.parseColor("#8FA7BC")
        val inactiveFill = Color.parseColor("#07131C")
        val inactiveStroke = Color.parseColor("#1E3A4C")

        themeOrder.forEach { theme ->
            val tv = TextView(this).apply {
                text = themeName(theme)
                textSize = 14f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                gravity = Gravity.CENTER
                setPadding(dp(16), dp(8), dp(16), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(8) }
                setOnClickListener {
                    prefs.theme = theme
                    savePrefs()
                    refreshThemeChips()
                }
            }
            binding.themeChips.addView(tv)
        }
        refreshThemeChips()
    }

    private fun refreshThemeChips() {
        val darkText = Color.parseColor("#04070D")
        val dimText = Color.parseColor("#8FA7BC")
        val inactiveFill = Color.parseColor("#07131C")
        val inactiveStroke = Color.parseColor("#1E3A4C")
        for (i in 0 until binding.themeChips.childCount) {
            val tv = binding.themeChips.getChildAt(i) as? TextView ?: continue
            val theme = themeOrder.getOrNull(i) ?: continue
            val selected = prefs.theme == theme
            val primary = themePrimary(theme)
            tv.background = pillBackground(
                if (selected) primary else inactiveFill,
                if (selected) primary else inactiveStroke
            )
            tv.setTextColor(if (selected) darkText else dimText)
        }
    }

    private fun loadLookIntoUI() {
        loadingUi = true
        when (prefs.buttonLedStyle) {
            LEDStyle.GLOW -> binding.radioLedGlow.isChecked = true
            LEDStyle.SOLID -> binding.radioLedSolid.isChecked = true
            LEDStyle.RING -> binding.radioLedRing.isChecked = true
            LEDStyle.PULSE -> binding.radioLedPulse.isChecked = true
            LEDStyle.OFF -> binding.radioLedOff.isChecked = true
        }
        when (prefs.analogLedStyle) {
            "halo" -> binding.radioAnalogHalo.isChecked = true
            "solid" -> binding.radioAnalogSolid.isChecked = true
            "ring" -> binding.radioAnalogRing.isChecked = true
            "pulse" -> binding.radioAnalogPulse.isChecked = true
            "dynamic" -> binding.radioAnalogDynamic.isChecked = true
            else -> binding.radioAnalogOff.isChecked = true
        }
        val accent = parseColorSafe(prefs.customAccentColor, "#22E4FF")
        binding.viewColorPreview.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 10f * resources.displayMetrics.density
            setColor(accent)
            setStroke(dp(1), Color.parseColor("#1E3A4C"))
        }
        binding.tvAccentHex.text = prefs.customAccentColor
        loadingUi = false
        refreshThemeChips()
    }

    private fun setupLookListeners() {
        binding.radioLedGlow.setOnCheckedChangeListener { _, checked ->
            if (checked && !loadingUi) { prefs.buttonLedStyle = LEDStyle.GLOW; savePrefs() }
        }
        binding.radioLedSolid.setOnCheckedChangeListener { _, checked ->
            if (checked && !loadingUi) { prefs.buttonLedStyle = LEDStyle.SOLID; savePrefs() }
        }
        binding.radioLedRing.setOnCheckedChangeListener { _, checked ->
            if (checked && !loadingUi) { prefs.buttonLedStyle = LEDStyle.RING; savePrefs() }
        }
        binding.radioLedPulse.setOnCheckedChangeListener { _, checked ->
            if (checked && !loadingUi) { prefs.buttonLedStyle = LEDStyle.PULSE; savePrefs() }
        }
        binding.radioLedOff.setOnCheckedChangeListener { _, checked ->
            if (checked && !loadingUi) { prefs.buttonLedStyle = LEDStyle.OFF; savePrefs() }
        }

        binding.radioAnalogHalo.setOnCheckedChangeListener { _, checked ->
            if (checked && !loadingUi) { prefs.analogLedStyle = "halo"; savePrefs() }
        }
        binding.radioAnalogSolid.setOnCheckedChangeListener { _, checked ->
            if (checked && !loadingUi) { prefs.analogLedStyle = "solid"; savePrefs() }
        }
        binding.radioAnalogRing.setOnCheckedChangeListener { _, checked ->
            if (checked && !loadingUi) { prefs.analogLedStyle = "ring"; savePrefs() }
        }
        binding.radioAnalogPulse.setOnCheckedChangeListener { _, checked ->
            if (checked && !loadingUi) { prefs.analogLedStyle = "pulse"; savePrefs() }
        }
        binding.radioAnalogDynamic.setOnCheckedChangeListener { _, checked ->
            if (checked && !loadingUi) { prefs.analogLedStyle = "dynamic"; savePrefs() }
        }
        binding.radioAnalogOff.setOnCheckedChangeListener { _, checked ->
            if (checked && !loadingUi) { prefs.analogLedStyle = "off"; savePrefs() }
        }

        binding.btnPickColor.setOnClickListener { showColorPicker() }
        binding.btnResetLook.setOnClickListener { resetLook() }
    }

    private fun showColorPicker() {
        val colors = listOf(
            "#22E4FF" to "Cyan",
            "#38BDF8" to "Sky",
            "#3B82F6" to "Blue",
            "#7C3AED" to "Purple",
            "#C084FC" to "Orchid",
            "#F472B6" to "Pink",
            "#FF6B6B" to "Coral",
            "#EF4444" to "Red",
            "#FB923C" to "Orange",
            "#FBBF24" to "Amber",
            "#A3E635" to "Lime",
            "#4ADE80" to "Green"
        )
        val items = (colors.map { it.second } + "Custom hex…").toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Accent Color")
            .setItems(items) { _, which ->
                if (which == colors.size) {
                    showHexDialog()
                } else {
                    applyAccent(colors[which].first)
                }
            }
            .show()
    }

    private fun applyAccent(hex: String) {
        prefs.customAccentColor = hex
        prefs.theme = Theme.CUSTOM
        savePrefs()
        loadLookIntoUI()
        toast("Accent set to $hex (Custom theme)")
    }

    private fun showHexDialog() {
        val input = EditText(this).apply {
            hint = "#RRGGBB"
            setText(prefs.customAccentColor)
            setSingleLine(true)
        }
        val container = LinearLayout(this).apply {
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(input)
        }
        AlertDialog.Builder(this)
            .setTitle("Custom Accent (hex)")
            .setView(container)
            .setPositiveButton("Apply") { _, _ ->
                val hex = normalizeHex(input.text.toString())
                if (hex != null) applyAccent(hex)
                else toast("Enter a color like #FF00AA")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun normalizeHex(raw: String): String? {
        val s = raw.trim()
        val withHash = if (s.startsWith("#")) s else "#$s"
        return if (Regex("^#[0-9a-fA-F]{6}$").matches(withHash)) withHash.uppercase() else null
    }

    private fun resetLook() {
        prefs.theme = Theme.DUO
        prefs.buttonLedStyle = LEDStyle.GLOW
        prefs.analogLedStyle = "halo"
        prefs.customAccentColor = "#22E4FF"
        savePrefs()
        loadLookIntoUI()
        toast("Look reset")
    }

    // ── Button Mapping ──

    private fun buildMappingList() {
        val list = binding.mappingList
        list.removeAllViews()

        val accent = Color.parseColor("#22E4FF")
        val white = Color.parseColor("#FFFFFF")
        val dim = Color.parseColor("#8FA7BC")
        val rowFill = Color.parseColor("#0A1823")
        val rowStroke = Color.parseColor("#1E3A4C")

        for (ctrl in REMAPPABLE_CONTROLS) {
            val mapped = prefs.customMapping[ctrl]
            val isTrigger = ctrl == ControlType.LT || ctrl == ControlType.RT
            val defBit = ctrl.defaultBit ?: 0
            val remapped = if (isTrigger) mapped != null else (mapped != null && mapped != defBit)

            val valueText = when {
                isTrigger -> if (mapped != null) "Analog + ${Buttons.shortLabelForBit(mapped)}" else "Analog only"
                remapped -> "→ ${Buttons.shortLabelForBit(mapped!!)}"
                else -> Buttons.shortLabelForBit(defBit)
            }

            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(11), dp(14), dp(11))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 12f * resources.displayMetrics.density
                    setColor(rowFill)
                    setStroke(dp(1), if (remapped) accent else rowStroke)
                }
                isClickable = true
                isFocusable = true
                setOnClickListener { showMappingDialog(ctrl) }
            }

            val nameView = TextView(this).apply {
                text = ctrl.displayName
                textSize = 15f
                setTextColor(white)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            val valueView = TextView(this).apply {
                text = valueText
                textSize = 14f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(if (remapped) accent else dim)
            }
            row.addView(nameView)
            row.addView(valueView)

            list.addView(row, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(7) })
        }
    }

    private fun showMappingDialog(ctrl: ControlType) {
        val options = mutableListOf<String>()
        val bits = mutableListOf<Int?>()
        val isTrigger = ctrl == ControlType.LT || ctrl == ControlType.RT

        if (isTrigger) {
            options.add("Analog only (no digital button)")
            bits.add(null)
        } else {
            val defBit = ctrl.defaultBit ?: 0
            options.add("Default (${Buttons.shortLabelForBit(defBit)})")
            bits.add(defBit)
        }
        for (b in Buttons.ALL_BUTTONS) {
            options.add(b.label)
            bits.add(b.bit)
        }

        AlertDialog.Builder(this)
            .setTitle("Map ${ctrl.displayName} to…")
            .setItems(options.toTypedArray()) { _, which ->
                val chosen = bits[which]
                val m = prefs.customMapping.toMutableMap()
                when {
                    chosen == null -> m.remove(ctrl)
                    isTrigger -> m[ctrl] = chosen
                    chosen == ctrl.defaultBit -> m.remove(ctrl)
                    else -> m[ctrl] = chosen
                }
                prefs.customMapping = m
                savePrefs()
                buildMappingList()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun setupMappingListeners() {
        binding.btnResetMapping.setOnClickListener {
            prefs.customMapping = emptyMap()
            savePrefs()
            buildMappingList()
            toast("All mappings reset")
        }
    }

    // ── Layout Editor ──

    private fun setupLayoutTab() {
        binding.layoutEditor.loadLayout(prefs.customLayout)
        binding.layoutEditor.onSelectionChanged = { name ->
            binding.layoutSelected.text = "Selected: ${name ?: "none"}"
        }
        binding.layoutEditor.onChanged = {
            layoutDirty = true
            val name = binding.layoutEditor.selectionName
            binding.layoutSelected.text = "Selected: ${name ?: "none"} (edited)"
        }

        binding.btnResetSelected.setOnClickListener {
            if (binding.layoutEditor.resetSelected()) {
                toast("Control reset to default")
            } else {
                toast("Tap a control to select it first")
            }
        }

        binding.btnResetLayout.setOnClickListener {
            binding.layoutEditor.resetAll()
            prefs.customLayout = emptyMap()
            PreferencesManager.save(prefs)
            layoutDirty = false
            toast("Layout reset to defaults")
        }

        binding.btnSaveLayout.setOnClickListener {
            persistLayout()
            toast("Layout saved")
        }
    }

    private fun persistLayout() {
        prefs.customLayout = binding.layoutEditor.exportLayout()
        PreferencesManager.save(prefs)
        layoutDirty = false
    }

    override fun finish() {
        if (layoutDirty) persistLayout()
        super.finish()
    }
}
