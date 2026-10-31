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

import android.Manifest
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.smartfind.app.data.AuditEvent
import com.smartfind.app.data.EventLogger
import com.smartfind.app.receiver.BatterySaverMonitor
import com.smartfind.app.receiver.SmartFindDeviceAdmin
import com.smartfind.app.util.AuthHelper
import com.smartfind.app.util.PhoneNumberHelper

/**
 * First-run onboarding screen shown once when the app is launched for the first time.
 * Explains what SmartFind does, its limitations, and offers to enable device admin
 * for uninstall protection.
 *
 * S2: Both "Enable Protection" and "Get Started" require device-credential
 * authentication when a lock screen is configured. This prevents an abuser
 * from silently setting up the app on a victim's unlocked phone without
 * re-entering the PIN/pattern/password.
 *
 * A primary contact is mandatory during onboarding. Once selected and setup
 * is completed, SmartFind is auto-enabled for background SMS monitoring.
 *
 * After the user completes onboarding, the flag is stored in SettingsManager
 * and they're redirected to MainActivity.
 */
class OnboardingActivity : AppCompatActivity() {

    companion object {
        private const val DEVICE_ADMIN_REQUEST_CODE = 5001
        private const val STATE_PRIMARY_NAME = "state_primary_name"
        private const val STATE_PRIMARY_NUMBER = "state_primary_number"
        private const val STATE_PRIMARY_DISPLAY_NUMBER = "state_primary_display_number"
    }

    private data class ContactNumberChoice(
        val displayNumber: String,
        val normalizedNumber: String,
        val labels: List<String>
    )

    /** Single instance for the activity lifetime.  Avoids creating a new
     *  [SettingsManager] in [completeOnboarding], which could resolve to a
     *  different SharedPreferences backend (encrypted vs. plain fallback)
     *  than the one [MainActivity] used to check [SettingsManager.isFirstRunComplete]. */
    private lateinit var settings: SettingsManager

    private lateinit var continueButton: MaterialButton
    private lateinit var selectPrimaryContactButton: MaterialButton
    private lateinit var primaryContactSummary: TextView

    private var selectedPrimaryName: String? = null
    private var selectedPrimaryNumber: String? = null
    private var selectedPrimaryDisplayNumber: String? = null

    private val contactsPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            contactPickerLauncher.launch(null)
        } else {
            Toast.makeText(
                this,
                getString(R.string.contacts_permission_required),
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private val contactPickerLauncher = registerForActivityResult(
        ActivityResultContracts.PickContact()
    ) { contactUri ->
        if (contactUri != null) {
            handlePrimaryContactPicked(contactUri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = SettingsManager(this)
        setContentView(R.layout.activity_onboarding)

        continueButton = findViewById(R.id.onboardingContinueButton)
        val enableProtectionButton = findViewById<MaterialButton>(R.id.enableProtectionButton)
        selectPrimaryContactButton = findViewById(R.id.selectPrimaryContactButton)
        primaryContactSummary = findViewById(R.id.onboardingPrimaryContactSummary)

        selectedPrimaryName = savedInstanceState?.getString(STATE_PRIMARY_NAME)
        selectedPrimaryNumber = savedInstanceState?.getString(STATE_PRIMARY_NUMBER)
        selectedPrimaryDisplayNumber = savedInstanceState?.getString(STATE_PRIMARY_DISPLAY_NUMBER)
        updatePrimaryContactUi()

        selectPrimaryContactButton.setOnClickListener {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS)
                == PackageManager.PERMISSION_GRANTED
            ) {
                contactPickerLauncher.launch(null)
            } else {
                contactsPermissionLauncher.launch(Manifest.permission.READ_CONTACTS)
            }
        }

        // Request device admin for uninstall protection
        // S2: Require auth before enrolling device admin
        enableProtectionButton.setOnClickListener {
            AuthHelper.authenticate(
                activity = this,
                title = "Enable Protection",
                subtitle = "Authenticate to enable uninstall protection",
                onSuccess = {
                    EventLogger.log(this, "AUTH_SUCCESS", "onboarding_device_admin")
                    val componentName = ComponentName(this, SmartFindDeviceAdmin::class.java)
                    val intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
                        putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, componentName)
                        putExtra(
                            DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                            "SmartFind uses device admin to prevent unauthorized uninstallation. " +
                                "This ensures the app cannot be silently removed."
                        )
                    }
                    @Suppress("DEPRECATION")
                    startActivityForResult(intent, DEVICE_ADMIN_REQUEST_CODE)
                },
                onFailure = {
                    EventLogger.log(this, AuditEvent.TYPE_AUTH_FAILED, "onboarding_device_admin")
                }
            )
        }

        // S2: Require auth before completing onboarding
        continueButton.setOnClickListener {
            authenticateAndCompleteOnboarding()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_PRIMARY_NAME, selectedPrimaryName)
        outState.putString(STATE_PRIMARY_NUMBER, selectedPrimaryNumber)
        outState.putString(STATE_PRIMARY_DISPLAY_NUMBER, selectedPrimaryDisplayNumber)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == DEVICE_ADMIN_REQUEST_CODE) {
            // Whether they accepted or not, they can continue
            // The button text could update to show status, but keeping it simple
        }
    }

    private fun resolveContactName(contactUri: Uri): String? {
        contentResolver.query(
            contactUri,
            arrayOf(android.provider.ContactsContract.Contacts.DISPLAY_NAME),
            null, null, null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                return cursor.getString(
                    cursor.getColumnIndexOrThrow(android.provider.ContactsContract.Contacts.DISPLAY_NAME)
                )
            }
        }
        return null
    }

    private fun handlePrimaryContactPicked(contactUri: Uri) {
        val contactName = resolveContactName(contactUri) ?: getString(R.string.unknown_contact)

        var resolvedContactId: String? = null
        contentResolver.query(
            contactUri,
            arrayOf(android.provider.ContactsContract.Contacts._ID),
            null, null, null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                resolvedContactId = cursor.getString(
                    cursor.getColumnIndexOrThrow(android.provider.ContactsContract.Contacts._ID)
                )
            }
        }

        val contactId = resolvedContactId ?: return
        val phoneCursor = contentResolver.query(
            android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(
                android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER,
                android.provider.ContactsContract.CommonDataKinds.Phone.TYPE,
                android.provider.ContactsContract.CommonDataKinds.Phone.LABEL
            ),
            "${android.provider.ContactsContract.CommonDataKinds.Phone.CONTACT_ID} = ?",
            arrayOf(contactId),
            null
        )

        val rawNumbers = mutableListOf<Pair<String, String>>()
        phoneCursor?.use { cursor ->
            while (cursor.moveToNext()) {
                val number = cursor.getString(
                    cursor.getColumnIndexOrThrow(
                        android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER
                    )
                ) ?: continue
                val type = cursor.getInt(
                    cursor.getColumnIndexOrThrow(
                        android.provider.ContactsContract.CommonDataKinds.Phone.TYPE
                    )
                )
                val customLabel = cursor.getString(
                    cursor.getColumnIndexOrThrow(
                        android.provider.ContactsContract.CommonDataKinds.Phone.LABEL
                    )
                )
                val label = android.provider.ContactsContract.CommonDataKinds.Phone.getTypeLabel(
                    resources,
                    type,
                    customLabel
                ).toString()
                rawNumbers.add(number to label)
            }
        }

        val numbers = buildContactNumberChoices(rawNumbers)
        when {
            numbers.isEmpty() -> {
                Toast.makeText(this, getString(R.string.contact_no_numbers), Toast.LENGTH_SHORT).show()
            }
            numbers.size == 1 -> {
                applyPrimaryContactSelection(contactName, numbers.first())
            }
            else -> {
                val items = numbers.map { choice ->
                    formatContactNumberChoice(choice)
                }.toTypedArray()

                MaterialAlertDialogBuilder(this)
                    .setTitle(getString(R.string.choose_number_title, contactName))
                    .setItems(items) { _, which ->
                        applyPrimaryContactSelection(contactName, numbers[which])
                    }
                    .setNegativeButton(getString(R.string.cancel_button), null)
                    .show()
            }
        }
    }

    private fun applyPrimaryContactSelection(contactName: String, choice: ContactNumberChoice) {
        if (PhoneNumberHelper.isAlphanumericSender(choice.normalizedNumber)) {
            // Alphanumeric sender IDs are not authenticated — confirm before trusting one
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.alphanumeric_sender_warning_title)
                .setMessage(getString(R.string.alphanumeric_sender_warning_message, choice.normalizedNumber))
                .setPositiveButton(R.string.alphanumeric_sender_warning_confirm) { _, _ ->
                    selectPrimaryContact(contactName, choice)
                }
                .setNegativeButton(getString(R.string.cancel_button), null)
                .show()
        } else {
            selectPrimaryContact(contactName, choice)
        }
    }

    private fun selectPrimaryContact(contactName: String, choice: ContactNumberChoice) {
        selectedPrimaryName = contactName
        selectedPrimaryNumber = choice.normalizedNumber
        selectedPrimaryDisplayNumber = choice.displayNumber
        updatePrimaryContactUi()
        showPrimaryContactSelectionDialog(
            contactName = contactName,
            displayNumber = choice.displayNumber.ifBlank { choice.normalizedNumber }
        )
    }

    private fun showPrimaryContactSelectionDialog(contactName: String, displayNumber: String) {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.onboarding_primary_contact_selected_title)
            .setMessage(
                getString(
                    R.string.onboarding_primary_contact_selected_message,
                    contactName,
                    displayNumber
                )
            )
            .setPositiveButton(R.string.onboarding_primary_contact_action_main_app) { _, _ ->
                authenticateAndCompleteOnboarding()
            }
            .setNegativeButton(R.string.onboarding_primary_contact_action_continue, null)
            .show()
    }

    private fun buildContactNumberChoices(rawNumbers: List<Pair<String, String>>): List<ContactNumberChoice> {
        val choicesByNormalized = linkedMapOf<String, Pair<String, LinkedHashSet<String>>>()

        for ((number, label) in rawNumbers) {
            val displayNumber = number.trim()
            if (displayNumber.isEmpty()) continue

            val normalized = PhoneNumberHelper.normalizeSender(this, displayNumber) ?: continue

            val cleanedLabel = label.trim()
            val existing = choicesByNormalized[normalized]
            if (existing == null) {
                val labels = linkedSetOf<String>()
                if (cleanedLabel.isNotEmpty()) labels.add(cleanedLabel)
                choicesByNormalized[normalized] = displayNumber to labels
            } else if (cleanedLabel.isNotEmpty()) {
                existing.second.add(cleanedLabel)
            }
        }

        return choicesByNormalized.map { (normalized, displayAndLabels) ->
            ContactNumberChoice(
                displayNumber = displayAndLabels.first,
                normalizedNumber = normalized,
                labels = displayAndLabels.second.toList()
            )
        }
    }

    private fun formatContactNumberChoice(choice: ContactNumberChoice): String {
        if (choice.labels.isEmpty()) return choice.displayNumber
        return "${choice.displayNumber} (${choice.labels.joinToString(" / ")})"
    }

    private fun updatePrimaryContactUi() {
        if (!hasPrimaryContactSelected()) {
            primaryContactSummary.setText(R.string.onboarding_primary_contact_required)
            primaryContactSummary.setTextColor(ContextCompat.getColor(this, R.color.warning_text))
            selectPrimaryContactButton.setText(R.string.onboarding_select_primary_contact)
            continueButton.isEnabled = false
            return
        }

        val name = selectedPrimaryName ?: getString(R.string.unknown_contact)
        val displayNumber = selectedPrimaryDisplayNumber ?: selectedPrimaryNumber.orEmpty()
        primaryContactSummary.text = getString(R.string.onboarding_primary_contact_selected, name, displayNumber)
        primaryContactSummary.setTextColor(ContextCompat.getColor(this, R.color.status_active))
        selectPrimaryContactButton.setText(R.string.onboarding_change_primary_contact)
        continueButton.isEnabled = true
    }

    private fun hasPrimaryContactSelected(): Boolean {
        return !selectedPrimaryNumber.isNullOrBlank()
    }

    private fun authenticateAndCompleteOnboarding() {
        if (!hasPrimaryContactSelected()) {
            Toast.makeText(
                this,
                getString(R.string.onboarding_primary_contact_required),
                Toast.LENGTH_SHORT
            ).show()
            return
        }

        AuthHelper.authenticate(
            activity = this,
            title = "Complete Setup",
            subtitle = "Authenticate to finish SmartFind setup",
            onSuccess = {
                EventLogger.log(this, AuditEvent.TYPE_AUTH_SUCCESS, "onboarding_complete")
                completeOnboarding()
            },
            onFailure = {
                EventLogger.log(this, AuditEvent.TYPE_AUTH_FAILED, "onboarding_complete")
            }
        )
    }

    private fun completeOnboarding() {
        val primaryNumber = selectedPrimaryNumber
        if (primaryNumber.isNullOrBlank()) {
            Toast.makeText(
                this,
                getString(R.string.onboarding_primary_contact_required),
                Toast.LENGTH_SHORT
            ).show()
            updatePrimaryContactUi()
            return
        }

        settings.addPhoneNumber(primaryNumber, selectedPrimaryName)
        if (settings.getNumbersConfirmedTimestamp() == 0L) {
            settings.setNumbersConfirmedTimestamp(System.currentTimeMillis())
        }
        EventLogger.logContactAdded(this, primaryNumber)

        settings.setServiceEnabled(true)
        settings.resetServiceUnlockCount()
        EventLogger.logServiceToggled(this, true)
        BatterySaverMonitor.syncReceiverState(this)
        SmartFindApplication.updateServiceActiveNotification(this)
        SmartFindApplication.scheduleNumbersReminder(this)

        settings.setFirstRunComplete(true)
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }
}
