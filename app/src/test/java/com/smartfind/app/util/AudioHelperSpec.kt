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

package com.smartfind.app.util

import android.content.Context
import android.media.AudioManager
import androidx.test.core.app.ApplicationProvider
import com.smartfind.app.testing.robolectric.RobolectricTest
import io.kotest.core.spec.style.BehaviorSpec
import io.kotest.matchers.shouldBe

@RobolectricTest
class AudioHelperSpec : BehaviorSpec({

    lateinit var context: Context
    lateinit var audioManager: AudioManager

    beforeEach {
        context = ApplicationProvider.getApplicationContext()
        audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    }

    Given("maximizeAlarm sets volume to max") {

        When("maximizeAlarm is called") {
            Then("alarm volume should be set to max") {
                audioManager.setStreamVolume(AudioManager.STREAM_ALARM, 3, 0)

                AudioHelper.maximizeAlarm(audioManager)

                val maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_ALARM)
                audioManager.getStreamVolume(AudioManager.STREAM_ALARM) shouldBe maxVolume
            }
        }

        When("maximizeAlarm is called with ringer in vibrate mode") {
            Then("ringer mode should remain vibrate") {
                audioManager.ringerMode = AudioManager.RINGER_MODE_VIBRATE

                AudioHelper.maximizeAlarm(audioManager)

                audioManager.ringerMode shouldBe AudioManager.RINGER_MODE_VIBRATE
            }
        }

        When("maximizeAlarm is called and ringer is normal") {
            Then("ringer mode should remain normal and volume should be max") {
                audioManager.ringerMode = AudioManager.RINGER_MODE_NORMAL
                audioManager.setStreamVolume(AudioManager.STREAM_ALARM, 1, 0)

                AudioHelper.maximizeAlarm(audioManager)

                audioManager.ringerMode shouldBe AudioManager.RINGER_MODE_NORMAL
                val maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_ALARM)
                audioManager.getStreamVolume(AudioManager.STREAM_ALARM) shouldBe maxVolume
            }
        }

        When("volume is already at max") {
            Then("it should remain at max") {
                val maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_ALARM)
                audioManager.setStreamVolume(AudioManager.STREAM_ALARM, maxVolume, 0)
                audioManager.ringerMode = AudioManager.RINGER_MODE_NORMAL

                AudioHelper.maximizeAlarm(audioManager)

                audioManager.getStreamVolume(AudioManager.STREAM_ALARM) shouldBe maxVolume
                audioManager.ringerMode shouldBe AudioManager.RINGER_MODE_NORMAL
            }
        }
    }
})
