package com.duopad.controller

import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import android.view.View
import android.widget.Button
import com.google.android.material.textfield.TextInputEditText
import androidx.appcompat.app.AppCompatActivity
import com.duopad.controller.databinding.ActivitySettingsBinding

class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private lateinit var prefs: SharedPreferences

    private const val PREFS = "duopad_controller_prefs"
    private const val KEY_HOST = "pc_host"
    private const val KEY_PORT = "pc_port"
    private const val DEFAULT_HOST = "192.168.137.1"
    private const val DEFAULT_PORT = "8080"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        prefs = getSharedPreferences(PREFS, MODE_PRIVATE)

        binding.etIp.setText(prefs.getString(KEY_HOST, DEFAULT_HOST))
        binding.etPort.setText(prefs.getString(KEY_PORT, DEFAULT_PORT))

        binding.btnSave.setOnClickListener {
            val host = binding.etIp.text?.toString().trim().takeIf { it.isNotEmpty() } ?: DEFAULT_HOST
            val port = binding.etPort.text?.toString().trim().takeIf { it.isNotEmpty() } ?: DEFAULT_PORT
            prefs.edit()
                .putString(KEY_HOST, host)
                .putString(KEY_PORT, port)
                .apply()
            finish()
        }

        binding.btnCancel.setOnClickListener { finish() }
    }
}
