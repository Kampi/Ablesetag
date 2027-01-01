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

package de.kampi.ablesetag.ocr

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.Random

/** Runs the real network on drawn counters. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class)
class RecognitionTest {
    private fun raw(name: String) = listOf("src/main/res/raw/$name", "app/src/main/res/raw/$name").map(::File).first { it.exists() }.inputStream()
    private val reader = CounterReader(DigitNet.load(raw("digits.bin")), CounterFinder.load(raw("locator.bin")))

    /** Draws a counter with dark wheels like the one of a Ferraris meter: 60 px per digit. */
    private fun counter(digits: String, seed: Long, lastTurn: Float = 0f): GrayImage {
        val rnd = Random(seed)
        val cell = 60
        val w = cell * digits.length + 80
        val h = 170
        val im = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val g = Canvas(im)
        g.drawColor(Color.rgb(190, 190, 190))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD; textSize = 62f; textAlign = Paint.Align.CENTER }
        digits.forEachIndexed { i, c ->
            val x = 40f + i * cell
            g.save()
            g.clipRect(x + 5, 45f, x + cell - 5, 125f)
            g.drawColor(Color.rgb(35, 35, 35))
            paint.color = Color.rgb(225, 225, 225)
            val turn = if (i == digits.lastIndex) lastTurn else 0f
            g.drawText(c.toString(), x + cell / 2, 107 - turn * 80, paint)
            g.drawText(((c - '0' + 1) % 10).toString(), x + cell / 2, 187 - turn * 80, paint)
            g.restore()
        }
        val argb = IntArray(w * h).also { im.getPixels(it, 0, w, 0, 0, w, h) }
        return GrayImage(w, h, FloatArray(w * h) { (argb[it] and 255) / 255f + rnd.nextGaussian().toFloat() * 0.03f })
    }

    /** A larger piece of the meter around the counter, with some writing. */
    private fun photo(counter: GrayImage, x: Int, y: Int): GrayImage {
        val w = 1100
        val h = 620
        val im = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val g = Canvas(im)
        g.drawColor(Color.rgb(190, 190, 190))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 44f; color = Color.rgb(50, 50, 50) }
        g.drawText("Drehstromzähler", 300f, 60f, paint)
        g.drawText("Nr. 43 707 590", 500f, 590f, paint)
        val argb = IntArray(w * h).also { im.getPixels(it, 0, w, 0, 0, w, h) }
        return GrayImage(w, h, FloatArray(w * h) {
            val cx = it % w - x
            val cy = it / w - y
            if (cx in 0 until counter.width && cy in 0 until counter.height) counter.pixels[cy * counter.width + cx] else (argb[it] and 255) / 255f
        })
    }

    @Test
    fun findsAndReadsCounters() {
        var right = 0
        val rnd = Random(7)
        val all = 30
        repeat(all) { n ->
            val digits = (1..7).joinToString("") { rnd.nextInt(10).toString() }
            val image = photo(counter(digits, n.toLong()), 50 + rnd.nextInt(450), 100 + rnd.nextInt(250))
            val found = reader.find(image, 7)
            if (found != null && ReadingDecoder.decode(reader.read(image, found.row, 7)).digits == digits) right++
        }
        assertTrue("$right of $all counters", right >= all * 9 / 10)
    }

    @Test
    fun findsNothingWithoutACounter() {
        val empty = GrayImage(800, 400, FloatArray(800 * 400) { 0.5f + (it % 7) * 0.01f })
        org.junit.Assert.assertNull(reader.find(empty, 7))
    }

    @Test
    fun fastEnoughForTheCamera() {
        val image = photo(counter("0123456", 1), 300, 200)
        val tracker = LiveTracker(reader, 7)
        repeat(8) { tracker.next(image) }
        org.junit.Assert.assertNotNull(tracker.row)
        val start = System.nanoTime()
        repeat(10) { tracker.next(image) }
        val ms = (System.nanoTime() - start) / 10 / 1e6
        println("live look: $ms ms")
        assertTrue("$ms ms", ms < 400)
    }

    private fun sure(vararg digits: Int) = digits.map { d -> FloatArray(10) { if (it == d) 0.99f else 0.001f } }
    private fun between(a: Int, pa: Float, b: Int, pb: Float) = FloatArray(10) { if (it == a) pa else if (it == b) pb else 0.001f }

    @Test
    fun turningWheelFollowsTheOneToItsRight() {
        // The wheel stands between 3 and 4: next to a 9 it is still a 3, next to a 0 already a 4
        val turning = between(3, 0.45f, 4, 0.55f)
        assertEquals("139", ReadingDecoder.decode(sure(1) + listOf(turning) + sure(9)).digits)
        val other = between(3, 0.55f, 4, 0.45f)
        assertEquals("140", ReadingDecoder.decode(sure(1) + listOf(other) + sure(0)).digits)
    }

    @Test
    fun previousReadingDecidesUnclearDigits() {
        val unclear = between(1, 0.6f, 7, 0.38f)
        val scores = sure(1, 2) + listOf(unclear) + sure(5)
        assertEquals("1215", ReadingDecoder.decode(scores).digits)
        assertEquals("1275", ReadingDecoder.decode(scores, 1250L..1300L).digits)
        assertEquals("a clear value wins", "1215", ReadingDecoder.decode(sure(1, 2, 1, 5), 1250L..1300L).digits)
        assertEquals(setOf(2), ReadingDecoder.decode(scores).unsure)
    }
}
