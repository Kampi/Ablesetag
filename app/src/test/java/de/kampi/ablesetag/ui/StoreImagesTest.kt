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
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import androidx.activity.ComponentActivity
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.content.ContextCompat
import androidx.test.core.app.ApplicationProvider
import de.kampi.ablesetag.Graph
import de.kampi.ablesetag.R
import de.kampi.ablesetag.data.HomeAssistantConfig
import de.kampi.ablesetag.data.Meter
import de.kampi.ablesetag.data.MeterData
import de.kampi.ablesetag.data.Reading
import de.kampi.ablesetag.data.SyncStatus
import de.kampi.ablesetag.data.WebDavConfig
import de.kampi.ablesetag.domain.MeterType
import de.kampi.ablesetag.domain.ReadingSource
import de.kampi.ablesetag.domain.ReminderSettings
import de.kampi.ablesetag.ocr.PickedPhoto
import de.kampi.ablesetag.ui.screens.HistoryScreen
import de.kampi.ablesetag.ui.screens.HomeAssistantScreen
import de.kampi.ablesetag.ui.screens.OverviewScreen
import de.kampi.ablesetag.ui.screens.ReadingScreen
import de.kampi.ablesetag.ui.screens.SettingsScreen
import de.kampi.ablesetag.ui.theme.AblesetagTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDateTime

/** Draws icon, feature graphic and screenshots for the stores in both languages to build/store. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class)
class StoreImagesTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private var content by mutableStateOf<(@Composable () -> Unit)?>(null)

    @Test
    @Config(qualifiers = "de-w411dp-h891dp-xhdpi")
    fun german() = images("de-DE", "Strom Haus", "Gas", "strom_haus_zahlerstand", "027512,3", "Zähler ablesen per Foto", "Ohne Werbung. Ohne Konto.")

    @Test
    @Config(qualifiers = "en-w411dp-h891dp-xhdpi")
    fun english() = images("en-US", "Electricity", "Gas", "electricity_meter_reading", "027512.3", "Read your meters by photo", "No ads. No account.")

    private fun images(locale: String, power: String, gas: String, entity: String, value: String, line1: String, line2: String) {
        Graph.init(ApplicationProvider.getApplicationContext())
        val now = LocalDateTime.of(2026, 12, 31, 19, 0)
        val meter = Meter("m", power, number = "1ESY1160123456", createdAt = 1)
        val gasMeter = Meter("g", gas, MeterType.GAS, digits = 5, decimals = 3, createdAt = 2)
        val month = { i: Int -> millisAt(now.toLocalDate().minusDays(3).minusMonths(24L - i), now.toLocalTime()) }
        val readings = (0..24).map { i -> Reading("r$i", "m", month(i), 21_150_000L + i * 265_000L - (if (i > 12) (i - 12) * 9_000L else 0L) + (i % 4) * 31_500L, ReadingSource.PHOTO, hasPhoto = true) } +
            (0..24).map { i -> Reading("g$i", "g", month(i), 3_400_000L + i * 61_000L + (i % 3) * 9_250L, ReadingSource.PHOTO, hasPhoto = true) }
        val state = AppState(MeterData(listOf(meter, gasMeter), readings), ReminderSettings(), now)
        val ha = HomeAssistantConfig("https://homeassistant.local:8123", hasToken = true)
        compose.setContent { AblesetagTheme { Surface { content?.invoke() } } }

        val overview = shot(locale, "1_overview") { OverviewScreen(state, {}, {}, {}) }
        content = { ReadingScreen(state, meter, null, PickedPhoto(meterPhoto("0275123"), millisAt(now.toLocalDate(), now.toLocalTime())), { _, _ -> }, {}, {}, {}) }
        compose.waitUntil(30_000) {
            compose.mainClock.advanceTimeBy(50)
            compose.onAllNodes(hasText(value)).fetchSemanticsNodes().isNotEmpty()
        }
        save(locale, "phoneScreenshots/2_photo", picture())
        shot(locale, "3_history") { HistoryScreen(state, {}, {}, {}) }
        shot(locale, "4_settings") { SettingsScreen(ReminderSettings(), {}, WebDavConfig("https://cloud.example.org/"), ha, {}, {}, {}) }
        shot(locale, "5_homeassistant") {
            HomeAssistantScreen(
                ha, SyncStatus(month(24)), null, listOf(meter), mapOf("m" to "sensor.$entity"), false,
                { _, _ -> }, { _, _ -> }, {}, {},
            )
        }
        save(locale, "icon", icon(512))
        save(locale, "featureGraphic", featureGraphic(overview, line1, line2))
    }

    private fun shot(locale: String, name: String, screen: @Composable () -> Unit): Bitmap {
        content = screen
        compose.waitForIdle()
        return picture().also { save(locale, "phoneScreenshots/$name", it) }
    }

    private fun picture(): Bitmap {
        compose.waitForIdle()
        val view = compose.activity.window.decorView
        val b = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(Canvas(b)) }
        return b
    }

    private fun save(locale: String, name: String, b: Bitmap) {
        val file = File("build/store/$locale/images/$name.png").apply { parentFile!!.mkdirs() }
        file.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** The launcher shows the middle 72 of 108 units. */
    private fun drawLogo(c: Canvas, left: Int, top: Int, size: Int) {
        val extra = size / 4
        ContextCompat.getDrawable(compose.activity, R.drawable.ic_launcher_foreground)!!.apply {
            setBounds(left - extra, top - extra, left + size + extra, top + size + extra)
            draw(c)
        }
    }

    private fun icon(size: Int) = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also {
        val c = Canvas(it)
        c.drawColor(compose.activity.getColor(R.color.ic_launcher_background))
        drawLogo(c, 0, 0, size)
    }

    private fun featureGraphic(screen: Bitmap, line1: String, line2: String): Bitmap {
        val b = Bitmap.createBitmap(1024, 500, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(compose.activity.getColor(R.color.ic_launcher_background))
        drawLogo(c, 34, 50, 190)
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        fun text(s: String, y: Float, size: Float, color: Int, bold: Boolean) {
            p.color = color
            p.textSize = size
            p.typeface = Typeface.create(Typeface.DEFAULT, if (bold) Typeface.BOLD else Typeface.NORMAL)
            c.drawText(s, 62f, y, p)
        }
        text(compose.activity.getString(R.string.app_name), 322f, 76f, Color.WHITE, true)
        text(line1, 374f, 36f, Color.rgb(220, 232, 246), true)
        text(line2, 418f, 30f, Color.rgb(170, 196, 226), false)
        p.color = Color.rgb(28, 28, 32)
        c.drawRoundRect(RectF(600f, 40f, 980f, 800f), 44f, 44f, p)
        c.clipPath(Path().apply { addRoundRect(RectF(610f, 50f, 970f, 790f), 36f, 36f, Path.Direction.CW) })
        c.drawBitmap(screen, null, Rect(610, 50, 970, 50 + 360 * screen.height / screen.width), p)
        return b
    }
}
