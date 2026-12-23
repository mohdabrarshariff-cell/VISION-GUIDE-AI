package com.example.visionguideai

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.EditText
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts

class SettingsActivity : ComponentActivity() {
    private val prefs by lazy { getSharedPreferences("visionguide", MODE_PRIVATE) }
    private lateinit var nameInput: EditText
    private lateinit var emergencyInput: EditText
    private lateinit var aliasInput: EditText
    private lateinit var rateSeek: SeekBar
    private lateinit var rateLabel: TextView
    private lateinit var wakeSwitch: Switch
    private lateinit var quietSwitch: Switch

    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        Toast.makeText(this, "Permissions updated", Toast.LENGTH_SHORT).show()
    }

    private fun rateFor(progress: Int): Float = 0.7f + progress * 0.08f

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        nameInput = findViewById(R.id.nameInput)
        emergencyInput = findViewById(R.id.emergencyInput)
        aliasInput = findViewById(R.id.aliasInput)
        rateSeek = findViewById(R.id.rateSeek)
        rateLabel = findViewById(R.id.rateLabel)
        wakeSwitch = findViewById(R.id.wakeSwitch)
        quietSwitch = findViewById(R.id.quietSwitch)

        nameInput.setText(prefs.getString("user_name", ""))
        emergencyInput.setText(prefs.getString("emergency_number", ""))
        aliasInput.setText(prefs.getString("aliases", ""))
        wakeSwitch.isChecked = prefs.getBoolean("wake_enabled", true)
        quietSwitch.isChecked = prefs.getBoolean("minimal_talk", false)
        val savedRate = prefs.getFloat("speech_rate", 1.05f)
        rateSeek.progress = Math.round((savedRate - 0.7f) / 0.08f).coerceIn(0, 10)
        updateRateLabel()
        rateSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) { updateRateLabel() }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        findViewById<Button>(R.id.permButton).setOnClickListener {
            permLauncher.launch(arrayOf(
                Manifest.permission.READ_CONTACTS,
                Manifest.permission.CALL_PHONE,
                Manifest.permission.READ_CALL_LOG
            ))
        }
        findViewById<Button>(R.id.overlayButton).setOnClickListener {
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            } catch (e: Exception) { }
        }
        findViewById<Button>(R.id.saveButton).setOnClickListener { save() }
        findViewById<Button>(R.id.backButton).setOnClickListener { finish() }
    }

    private fun updateRateLabel() {
        rateLabel.text = "Speaking speed: " + String.format("%.1f", rateFor(rateSeek.progress)) + "x"
    }

    private fun save() {
        prefs.edit()
            .putString("user_name", nameInput.text.toString().trim())
            .putString("emergency_number", emergencyInput.text.toString().trim())
            .putString("aliases", aliasInput.text.toString())
            .putFloat("speech_rate", rateFor(rateSeek.progress))
            .putBoolean("wake_enabled", wakeSwitch.isChecked)
            .putBoolean("minimal_talk", quietSwitch.isChecked)
            .apply()
        if (wakeSwitch.isChecked) {
            try { WakeWordService.start(this) } catch (e: Exception) { }
        } else {
            WakeWordService.stop(this)
        }
        Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show()
    }

    override fun onStart() {
        super.onStart()
        WakeWordService.screenStarted()
    }

    override fun onStop() {
        WakeWordService.screenStopped()
        super.onStop()
    }
}
