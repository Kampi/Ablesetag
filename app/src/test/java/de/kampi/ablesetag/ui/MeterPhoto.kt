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

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import de.kampi.ablesetag.ocr.Frame

/** A drawn meter. The counter only fills a part of the photo. */
fun meterPhoto(digits: String): Bitmap {
    val b = Bitmap.createBitmap(1200, 1500, Bitmap.Config.ARGB_8888)
    val c = Canvas(b)
    c.drawColor(Color.rgb(205, 205, 200))
    val f = Frame(330f, 690f, 560f, 62f)
    val cell = f.width / digits.length
    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD; textSize = f.height * 0.85f; textAlign = Paint.Align.CENTER }
    digits.forEachIndexed { i, d ->
        p.color = if (i < 6) Color.rgb(30, 30, 30) else Color.rgb(170, 30, 30)
        c.drawRect(f.left + i * cell + 8, f.top, f.left + (i + 1) * cell - 8, f.top + f.height, p)
        p.color = Color.rgb(230, 230, 230)
        c.drawText(d.toString(), f.left + (i + 0.5f) * cell, f.top + f.height * 0.8f, p)
    }
    return b
}
