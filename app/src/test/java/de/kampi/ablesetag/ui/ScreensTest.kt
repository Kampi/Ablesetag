/*
 * Ablesetag – Zähler ablesen & protokollieren
 * Copyright (C) 2027 Daniel Kampert
 *
 * This program is free software: you can redistribute it and/or modify it under the terms of
 * the GNU General Public License as published by the Free Software Foundation, either
 * version 3 of the License, or (at your option) any later version. See LICENSE for details.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package de.kampi.ablesetag.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import androidx.activity.ComponentActivity
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import de.kampi.ablesetag.Graph
import de.kampi.ablesetag.data.HomeAssistantConfig
import de.kampi.ablesetag.data.Meter
import de.kampi.ablesetag.data.MeterData
import de.kampi.ablesetag.data.Reading
import de.kampi.ablesetag.data.SyncStatus
import de.kampi.ablesetag.data.WebDavConfig
import de.kampi.ablesetag.domain.MeterType
import de.kampi.ablesetag.domain.ReadingSource
import de.kampi.ablesetag.domain.ReminderSettings
import de.kampi.ablesetag.ocr.Frame
import de.kampi.ablesetag.ocr.PickedPhoto
import de.kampi.ablesetag.ui.screens.HistoryScreen
import de.kampi.ablesetag.ui.screens.HomeAssistantScreen
import de.kampi.ablesetag.ui.screens.MeterEditScreen
import de.kampi.ablesetag.ui.screens.OverviewScreen
import de.kampi.ablesetag.ui.screens.ReadingScreen
import de.kampi.ablesetag.ui.screens.SettingsScreen
import de.kampi.ablesetag.ui.screens.SyncScreen
import de.kampi.ablesetag.ui.theme.AblesetagTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDateTime

/** Renders the screens with demo data, uses them and saves a picture of each to build/screens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "de-w411dp-h891dp-xhdpi", application = Application::class)
class ScreensTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val now = LocalDateTime.of(2026, 12, 31, 19, 0)
    private val meter = Meter("m", "Strom Haus", number = "1ESY1160123456", sensorEntity = "sensor.zaehler", createdAt = 1)
    private val readings = (0..12).map { i ->
        val v = 24_310_000L + i * 265_000L + (i % 4) * 31_500L
        val time = millisAt(now.toLocalDate().minusDays(3).minusMonths(12L - i), now.toLocalTime())
        Reading("r$i", "m", time, v, ReadingSource.PHOTO, hasPhoto = i % 3 == 0, sensorValue = if (i > 9) v - (i - 9) * 7_400L else null)
    }
    private val state = AppState(MeterData(listOf(meter, Meter("g", "Gas", MeterType.GAS, digits = 5, decimals = 3, createdAt = 1)), readings), ReminderSettings(), now)

    @Before
    fun init() = Graph.init(ApplicationProvider.getApplicationContext())

    private fun show(name: String, content: @Composable () -> Unit) {
        compose.setContent { AblesetagTheme { Surface { content() } } }
        save(name)
    }

    private fun save(name: String) {
        compose.waitForIdle()
        val file = File("build/screens/$name.png").apply { parentFile!!.mkdirs() }
        val view = compose.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(Canvas(bitmap)) }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun overview() {
        var captured: Meter? = null
        show("overview") { OverviewScreen(state, { captured = it }, {}, {}) }
        compose.onNodeWithText("Der Sensor verpasst Verbrauch. Prüfe Sitz und Ausrichtung am Zähler.").assertExists()
        compose.onAllNodes(androidx.compose.ui.test.hasText("Ablesen"))[0].performClick()
        assertEquals(meter, captured)
    }

    @Test fun history() = show("history") { HistoryScreen(state, {}, {}, {}) }
    @Test fun settings() = show("settings") { SettingsScreen(ReminderSettings(), {}, WebDavConfig(), HomeAssistantConfig(), {}, {}, {}) }
    @Test fun sync() = show("sync") { SyncScreen(WebDavConfig("https://cloud.example.org/dav/", "ich", hasPassword = true), SyncStatus(1_800_000_000_000), null, false, { _, _ -> }, { _, _ -> }, {}, {}, {}, {}) }
    @Test fun homeAssistant() = show("homeassistant") { HomeAssistantScreen(HomeAssistantConfig("http://ha.local:8123", hasToken = true), SyncStatus(error = "HTTP 500"), null, state.data.meters, mapOf("m" to "sensor.strom_haus_zahlerstand"), false, { _, _ -> }, { _, _ -> }, {}, {}) }
    @Test fun scanToken() {
        show("homeassistant_scan") { HomeAssistantScreen(HomeAssistantConfig(), SyncStatus(), null, emptyList(), null, false, { _, _ -> }, { _, _ -> }, {}, {}) }
        compose.onNodeWithText("Token als QR-Code scannen").performScrollTo().performClick()
        // Without the permission the camera stays off
        compose.onNodeWithText("Kamera erlauben").assertExists()
        save("homeassistant_scan")
    }

    /** The answer to "Test" has to be visible on the screen itself. */
    @Test fun showsTheResultOfTheTest() {
        var check by mutableStateOf<CheckResult?>(null)
        compose.setContent {
            AblesetagTheme {
                HomeAssistantScreen(
                    HomeAssistantConfig("http://ha.local:8123", hasToken = true), SyncStatus(), check, emptyList(), null, false,
                    { _, _ -> }, { _, _ -> check = CheckResult(false, "Server nicht gefunden") }, {}, {},
                )
            }
        }
        compose.onNodeWithText("Testen").performScrollTo().performClick()
        compose.onNodeWithText("Server nicht gefunden").assertExists()
        // It no longer fits after a change
        compose.onNodeWithText("http://ha.local:8123").performTextInput("x")
        compose.onNodeWithText("Server nicht gefunden").assertDoesNotExist()
    }

    @Test fun explainsAnInvalidAddress() {
        compose.setContent { AblesetagTheme { HomeAssistantScreen(HomeAssistantConfig(), SyncStatus(), null, emptyList(), null, false, { _, _ -> }, { _, _ -> }, {}, {}) } }
        compose.onNodeWithText("Adresse").performTextInput("homeassistant.local:8123")
        compose.onNodeWithText("Die Adresse muss mit http:// oder https:// beginnen.").assertExists()
    }

    @Test fun meterEdit() = show("meter") { MeterEditScreen(meter, false, false, {}, {}, {}, {}) }

    @Test fun typedReading() {
        var saved: Reading? = null
        show("typed") { ReadingScreen(state, meter, null, null, { r, _ -> saved = r }, {}, {}, {}) }
        compose.onNodeWithText("Speichern").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("Zählerstand in kWh").performTextInput("100")
        compose.onNodeWithText("Trotzdem speichern").performScrollTo().assertIsEnabled()
        save("typed_doubt")
        compose.onNodeWithText("Trotzdem speichern").performClick()
        assertEquals(100_000L, saved?.value)
    }

    /** A reading of last year: the date comes first, then the value. */
    @Test fun pastReading() {
        var saved: Reading? = null
        compose.setContent { AblesetagTheme { ReadingScreen(state, meter, null, null, { r, _ -> saved = r }, {}, {}, {}, past = true) } }
        compose.onNodeWithText("OK").performClick()
        compose.onNodeWithText("Ablesung nachtragen").assertExists()
        compose.onNodeWithText("Zählerstand in kWh").performTextInput("41.791")
        compose.onNodeWithText("= 41.791,0 kWh").assertExists()
        compose.onNode(androidx.compose.ui.test.hasText("speichern", substring = true, ignoreCase = true)).performScrollTo().performClick()
        assertEquals(41_791_000L, saved?.value)
    }

    /** The whole way from a photo to the saved reading. */
    @Test fun photoReading() {
        var saved: Reading? = null
        val photo = PickedPhoto(meterPhoto("0275123"), millisAt(now.toLocalDate(), now.toLocalTime()))
        show("photo_start") { ReadingScreen(state, meter, null, photo, { r, b -> saved = r; assertNotNull(b) }, {}, {}, {}) }
        compose.mainClock.advanceTimeBy(400)
        compose.waitUntil(20_000) {
            compose.mainClock.advanceTimeBy(50)
            compose.onAllNodes(androidx.compose.ui.test.hasText("027512,3")).fetchSemanticsNodes().isNotEmpty()
        }
        save("photo")
        compose.onNodeWithText("Speichern").performScrollTo().performClick()
        assertEquals(27_512_300L, saved?.value)
        assertEquals(ReadingSource.PHOTO, saved?.source)
    }
}
