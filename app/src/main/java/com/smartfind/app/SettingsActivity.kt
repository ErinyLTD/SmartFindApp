/*
 * SmartFind - Find your phone with an SMS from a trusted contact
 * Copyright (C) 2026 ErinyLTD
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package com.smartfind.app

import android.app.Activity
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.slider.Slider
import com.smartfind.app.data.AuditEvent
import com.smartfind.app.data.EventLogger
import com.smartfind.app.receiver.SmartFindDeviceAdmin
import com.smartfind.app.util.AuthHelper

class SettingsActivity : AppCompatActivity() {

    private lateinit var settings: SettingsManager
    private lateinit var devicePolicyManager: DevicePolicyManager
    private lateinit var deviceAdminComponent: ComponentName

    private val alarmSoundPickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@registerForActivityResult

        @Suppress("DEPRECATION")
        val pickedUri: Uri? = result.data?.getParcelableExtra(
            RingtoneManager.EXTRA_RINGTONE_PICKED_URI
        )

        settings.setAlarmSoundUri(pickedUri?.toString())
        updateAlarmSoundSummary()

        EventLogger.logSettingChanged(
            this,
            "alarm_sound_uri",
            pickedUri?.toString() ?: "default"
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        settings = SettingsManager(this)
        devicePolicyManager = getSystemService(DevicePolicyManager::class.java)
        deviceAdminComponent = ComponentName(this, SmartFindDeviceAdmin::class.java)

        val toolbar = findViewById<MaterialToolbar>(R.id.settingsToolbar)
        toolbar.setNavigationIcon(androidx.appcompat.R.drawable.abc_ic_ab_back_material)
        toolbar.setNavigationOnClickListener { finish() }

        setupUninstallProtectionSection()
        setupAlarmSoundPicker()
        setupCooldownSlider()
    }

    override fun onResume() {
        super.onResume()
        updateUninstallProtectionSummary()
    }

    private fun setupUninstallProtectionSection() {
        findViewById<MaterialButton>(R.id.manageUninstallProtectionButton).setOnClickListener {
            val isEnabled = isUninstallProtectionEnabled()
            val title = if (isEnabled) {
                "Manage Uninstall Protection"
            } else {
                "Enable Uninstall Protection"
            }
            val subtitle = if (isEnabled) {
                "Authenticate to open Android security settings"
            } else {
                "Authenticate to enable uninstall protection"
            }

            AuthHelper.authenticate(
                activity = this,
                title = title,
                subtitle = subtitle,
                onSuccess = {
                    if (isEnabled) {
                        launchDeviceAdminManageSettings()
                        EventLogger.logSettingChanged(this, "uninstall_protection", "manage_opened")
                    } else {
                        launchDeviceAdminEnrollment()
                        EventLogger.logSettingChanged(this, "uninstall_protection", "enable_requested")
                    }
                },
                onFailure = {
                    EventLogger.log(this, AuditEvent.TYPE_AUTH_FAILED, "uninstall_protection")
                }
            )
        }

        updateUninstallProtectionSummary()
    }

    private fun isUninstallProtectionEnabled(): Boolean {
        return runCatching { devicePolicyManager.isAdminActive(deviceAdminComponent) }
            .getOrDefault(false)
    }

    private fun updateUninstallProtectionSummary() {
        val summary = findViewById<TextView>(R.id.uninstallProtectionStatusValue)
        val button = findViewById<MaterialButton>(R.id.manageUninstallProtectionButton)
        val isEnabled = isUninstallProtectionEnabled()

        if (isEnabled) {
            summary.text = "Enabled"
            button.text = "Manage uninstall protection"
        } else {
            summary.text = "Disabled"
            button.text = "Enable uninstall protection"
        }
    }

    private fun launchDeviceAdminEnrollment() {
        val intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
            putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, deviceAdminComponent)
            putExtra(
                DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                "SmartFind uses device admin to prevent unauthorized uninstallation. " +
                    "You can disable this later from Android security settings."
            )
        }
        startActivity(intent)
    }

    private fun launchDeviceAdminManageSettings() {
        val securityIntent = Intent(Settings.ACTION_SECURITY_SETTINGS)
        val fallbackIntent = Intent(Settings.ACTION_SETTINGS)
        runCatching {
            startActivity(securityIntent)
        }.onFailure {
            startActivity(fallbackIntent)
        }
    }

    private fun setupAlarmSoundPicker() {
        findViewById<MaterialButton>(R.id.chooseAlarmSoundButton).setOnClickListener {
            AuthHelper.authenticate(
                activity = this,
                title = "Change Alarm Sound",
                subtitle = "Authenticate to choose the alarm tune",
                onSuccess = { launchAlarmSoundPicker() },
                onFailure = {
                    EventLogger.log(
                        this,
                        AuditEvent.TYPE_AUTH_FAILED,
                        "alarm_sound_uri"
                    )
                }
            )
        }

        updateAlarmSoundSummary()
    }

    private fun launchAlarmSoundPicker() {
        val existingUri = settings.getAlarmSoundUri()?.let { Uri.parse(it) }
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)

        val intent = Intent(RingtoneManager.ACTION_RINGTONE_PICKER).apply {
            putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM)
            putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, "Choose SmartFind alarm tune")
            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
            putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, existingUri)
        }

        alarmSoundPickerLauncher.launch(intent)
    }

    private fun updateAlarmSoundSummary() {
        val summary = findViewById<TextView>(R.id.alarmSoundValue)
        val uriString = settings.getAlarmSoundUri()

        summary.text = if (uriString.isNullOrBlank()) {
            "System default alarm"
        } else {
            runCatching {
                RingtoneManager.getRingtone(this, Uri.parse(uriString))?.getTitle(this)
            }.getOrNull() ?: "Custom alarm sound"
        }
    }

    private fun setupCooldownSlider() {
        val slider = findViewById<Slider>(R.id.cooldownSlider)
        val valueText = findViewById<TextView>(R.id.cooldownValue)

        val currentMin = settings.getCooldownMinutes()
        slider.value = currentMin.toFloat()
        valueText.text = formatCooldown(currentMin)

        slider.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            private var previousValue = currentMin

            override fun onStartTrackingTouch(slider: Slider) {
                previousValue = slider.value.toInt()
            }

            override fun onStopTrackingTouch(slider: Slider) {
                val minutes = slider.value.toInt()
                if (minutes != previousValue) {
                    AuthHelper.authenticate(
                        activity = this@SettingsActivity,
                        title = "Change Setting",
                        subtitle = "Authenticate to change cooldown period",
                        onSuccess = {
                            settings.setCooldownMinutes(minutes)
                            valueText.text = formatCooldown(minutes)
                            EventLogger.logSettingChanged(
                                this@SettingsActivity, "cooldown_minutes", minutes.toString()
                            )
                        },
                        onFailure = {
                            // Revert slider to previous value
                            slider.value = previousValue.toFloat()
                            valueText.text = formatCooldown(previousValue)
                            EventLogger.log(
                                this@SettingsActivity, AuditEvent.TYPE_AUTH_FAILED, "cooldown_minutes"
                            )
                        }
                    )
                }
            }
        })

        // Update display text as user drags (visual feedback only, not persisted)
        slider.addOnChangeListener { _, value, _ ->
            valueText.text = formatCooldown(value.toInt())
        }
    }

    private fun formatCooldown(minutes: Int): String {
        return "$minutes minutes"
    }
}
