package com.duopad.controller

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.CompoundButton
import android.widget.SeekBar
import androidx.appcompat.app.AppCompatActivity
import com.duopad.controller.databinding.ActivitySettingsBinding
import kotlin.math.max

class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private var prefs: PlayerPrefs = PlayerPrefs()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        PreferencesManager.init(this)
        prefs = PreferencesManager.load()
        loadPrefsIntoUI()
        setupListeners()
    }

    private fun loadPrefsIntoUI() {
        binding.editIp.setText(prefs.pcIp)
        binding.editPort.setText(prefs.port.toString())
        binding.switchLowLatency.isChecked = prefs.lowLatency
        binding.switchForceTakeover.isChecked = prefs.forceTakeover
        binding.switchDigitalTriggers.isChecked = prefs.digitalTriggers
        binding.switchTurbo.isChecked = prefs.turbo
        binding.switchSticky.isChecked = prefs.stickyButtons

        // Stick response
        when (prefs.stickResponse) {
            StickResponse.LINEAR -> binding.radioLinear.isChecked = true
            StickResponse.EXPONENTIAL -> binding.radioExponential.isChecked = true
            StickResponse.S_CURVE -> binding.radioSCurve.isChecked = true
        }

        // Turbo rate
        binding.seekTurbo.progress = prefs.turboRate
        binding.tvTurboRate.text = "${prefs.turboRate} Hz"
        binding.seekTurbo.isEnabled = prefs.turbo

        // Theme
        when (prefs.theme) {
            Theme.DUO -> binding.radioThemeDuo.isChecked = true
            Theme.AURORA -> binding.radioThemeAurora.isChecked = true
            Theme.EMBER -> binding.radioThemeEmber.isChecked = true
            Theme.ACID -> binding.radioThemeAcid.isChecked = true
            Theme.VIOLET -> binding.radioThemeViolet.isChecked = true
            Theme.ICE -> binding.radioThemeIce.isChecked = true
            Theme.MONO -> binding.radioThemeMono.isChecked = true
            Theme.CUSTOM -> binding.radioThemeCustom.isChecked = true
        }

        binding.tvPreset.setOnClickListener { applyPesPreset() }
    }

    private fun setupListeners() {
        binding.btnBack.setOnClickListener { finish() }
        binding.btnInstallOther.setOnClickListener { openInstallQr() }

        binding.editIp.setOnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) savePrefs()
        }
        binding.editPort.setOnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) savePrefs()
        }

        binding.switchLowLatency.setOnCheckedChangeListener { _, checked ->
            prefs.lowLatency = checked
            savePrefs()
        }

        binding.switchForceTakeover.setOnCheckedChangeListener { _, checked ->
            prefs.forceTakeover = checked
            savePrefs()
        }

        binding.switchDigitalTriggers.setOnCheckedChangeListener { _, checked ->
            prefs.digitalTriggers = checked
            savePrefs()
        }

        binding.switchTurbo.setOnCheckedChangeListener { _, checked ->
            prefs.turbo = checked
            binding.seekTurbo.isEnabled = checked
            savePrefs()
        }

        binding.switchSticky.setOnCheckedChangeListener { _, checked ->
            prefs.stickyButtons = checked
            savePrefs()
        }

        binding.seekTurbo.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                binding.tvTurboRate.text = "${max(1, progress)} Hz"
            }
            override fun onStartTrackingTouch(seekBar: SeekBar) {}
            override fun onStopTrackingTouch(seekBar: SeekBar) {
                prefs.turboRate = max(1, seekBar.progress)
                savePrefs()
            }
        })

        // Stick response radio group
        binding.radioLinear.setOnCheckedChangeListener { _, checked ->
            if (checked) { prefs.stickResponse = StickResponse.LINEAR; savePrefs() }
        }
        binding.radioExponential.setOnCheckedChangeListener { _, checked ->
            if (checked) { prefs.stickResponse = StickResponse.EXPONENTIAL; savePrefs() }
        }
        binding.radioSCurve.setOnCheckedChangeListener { _, checked ->
            if (checked) { prefs.stickResponse = StickResponse.S_CURVE; savePrefs() }
        }

        // Theme radio group
        binding.radioThemeDuo.setOnCheckedChangeListener { _, checked ->
            if (checked) { prefs.theme = Theme.DUO; savePrefs() }
        }
        binding.radioThemeAurora.setOnCheckedChangeListener { _, checked ->
            if (checked) { prefs.theme = Theme.AURORA; savePrefs() }
        }
        binding.radioThemeEmber.setOnCheckedChangeListener { _, checked ->
            if (checked) { prefs.theme = Theme.EMBER; savePrefs() }
        }
        binding.radioThemeAcid.setOnCheckedChangeListener { _, checked ->
            if (checked) { prefs.theme = Theme.ACID; savePrefs() }
        }
        binding.radioThemeViolet.setOnCheckedChangeListener { _, checked ->
            if (checked) { prefs.theme = Theme.VIOLET; savePrefs() }
        }
        binding.radioThemeIce.setOnCheckedChangeListener { _, checked ->
            if (checked) { prefs.theme = Theme.ICE; savePrefs() }
        }
        binding.radioThemeMono.setOnCheckedChangeListener { _, checked ->
            if (checked) { prefs.theme = Theme.MONO; savePrefs() }
        }
        binding.radioThemeCustom.setOnCheckedChangeListener { _, checked ->
            if (checked) { prefs.theme = Theme.CUSTOM; savePrefs() }
        }
    }

    private fun savePrefs() {
        prefs.pcIp = binding.editIp.text.toString().trim()
        prefs.port = binding.editPort.text.toString().toIntOrNull() ?: 8080
        PreferencesManager.save(prefs)
    }

    /** Opens the bridge dashboard on its "Install app" QR tab so another phone can scan it. */
    private fun openInstallQr() {
        savePrefs()
        val host = prefs.pcIp.trim().ifBlank { "192.168.137.1" }
        val url = "http://$host:${prefs.port}/#install"
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
            android.widget.Toast.makeText(this, "Could not open browser: $url", android.widget.Toast.LENGTH_LONG).show()
        }
    }

    private fun applyPesPreset() {
        prefs.stickyButtons = true
        prefs.turbo = true
        prefs.turboRate = 12
        prefs.stickResponse = StickResponse.EXPONENTIAL
        prefs.digitalTriggers = true
        savePrefs()
        loadPrefsIntoUI()
        android.widget.Toast.makeText(this, "PES 2017 preset applied", android.widget.Toast.LENGTH_SHORT).show()
    }

    override fun onDestroy() {
        savePrefs()
        super.onDestroy()
    }
}
