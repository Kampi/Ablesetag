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
import android.graphics.BitmapFactory
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.abs

/**
 * Measures the recognition with your own photos. Skipped unless TEST_PHOTOS names a folder with the
 * photos and a file cases.csv: name;reading as regular expression;x of the first digit;x of the
 * last digit;y of the first digit;y of the last digit.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class)
class PhotoMeasureTest {
    private fun raw(name: String) = listOf("src/main/res/raw/$name", "app/src/main/res/raw/$name").map(::File).first { it.exists() }.inputStream()

    @Test
    fun measure() {
        val dir = System.getenv("TEST_PHOTOS").orEmpty()
        assumeTrue(dir.isNotEmpty())
        val reader = CounterReader(DigitNet.load(raw("digits.bin")), CounterFinder.load(raw("locator.bin")))
        var all = 0
        var found = 0
        var right = 0
        var digitsRight = 0
        var digits = 0
        var time = 0L
        File(dir, "cases.csv").readLines().filter { it.isNotBlank() }.forEach { line ->
            val (name, pattern, a, b) = line.split(';')
            val (ya, yb) = line.split(';').drop(4).map { it.toFloat() }
            val x0 = a.toFloat()
            val x1 = b.toFloat()
            val parts = Regex("""\[[^]]*]|.""").findAll(pattern).map { it.value }.toList()
            val bitmap = BitmapFactory.decodeFile(File(dir, name).path)
            // The user aims roughly: the counter is not in the middle and fills a part of the area
            for ((share, ox, oy) in listOf(Triple(0.35f, 0.15f, 0.1f), Triple(0.5f, -0.1f, 0.2f), Triple(0.65f, 0.05f, -0.15f), Triple(0.8f, 0f, 0f))) {
                val w = (x1 - x0) / share
                val h = w * 0.6f
                val area = Frame((x0 + x1) / 2 - w / 2 + ox * w, (ya + yb) / 2 - h / 2 + oy * h, w, h)
                val (gray, left, top) = Photos.gray(bitmap, area)
                val start = System.nanoTime()
                val f = reader.find(gray, parts.size)
                val text = f?.let { ReadingDecoder.decode(reader.read(gray, it.row, parts.size)).digits }
                time += System.nanoTime() - start
                val r = f?.row?.transform(1f, left.toFloat(), top.toFloat())
                val limit = (x1 - x0) / (parts.size - 1) * 0.35f
                val hit = r != null && abs(r.x0 - x0) < limit && abs(r.x1 - x1) < limit && abs(r.y0 - ya) < limit
                val good = text?.indices?.count { Regex(parts[it]).matches(text[it].toString()) } ?: 0
                all++
                digits += parts.size
                if (hit) found++
                if (hit) digitsRight += good
                if (hit && good == parts.size) right++
                println("MEASURE %-10s share %.2f %s score %.2f read %-8s want %s  row %s".format(name, share, if (hit) "FOUND" else "miss ", f?.score ?: 0f, text, pattern, r))
            }
        }
        println("MEASURE found $found/$all, complete $right/$all, digits $digitsRight/$digits, ${time / all / 1_000_000} ms each")
    }
}
