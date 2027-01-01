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

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.dp
import de.kampi.ablesetag.data.Meter
import de.kampi.ablesetag.ocr.DigitRow
import de.kampi.ablesetag.ocr.Frame

private val FoundColor = Color(0xFF69F0AE)
private val DecimalColor = Color(0xFFFF8A80)

/** Part of the camera image in which the counter is searched. The user only has to aim roughly. */
fun aimArea(width: Float, height: Float): Frame {
    val w = width * 0.92f
    val h = minOf(w * 0.5f, height * 0.6f)
    return Frame((width - w) / 2, (height - h) / 2, w, h)
}

/** Darkens everything outside of the search area. */
fun DrawScope.drawAim() {
    val f = aimArea(size.width, size.height)
    val shade = Color.Black.copy(alpha = 0.4f)
    drawRect(shade, size = Size(size.width, f.top))
    drawRect(shade, topLeft = Offset(0f, f.top + f.height), size = Size(size.width, size.height - f.top - f.height))
    drawRect(shade, topLeft = Offset(0f, f.top), size = Size(f.left, f.height))
    drawRect(shade, topLeft = Offset(f.left + f.width, f.top), size = Size(size.width - f.left - f.width, f.height))
    drawRoundRect(Color.White, Offset(f.left, f.top), Size(f.width, f.height), CornerRadius(8.dp.toPx()), style = Stroke(1.5.dp.toPx()))
}

/** One box per digit, those after the comma in red. */
fun DrawScope.drawRow(row: DigitRow, m: Meter) {
    val n = m.positions
    val w = row.boxWidth(n)
    val h = row.boxHeight()
    for (i in 0 until n) {
        val c = Offset(row.centerX(i, n), row.centerY(i, n))
        rotate(Math.toDegrees(row.angle.toDouble()).toFloat(), c) {
            drawRoundRect(
                if (i < m.digits) FoundColor else DecimalColor,
                Offset(c.x - w / 2, c.y - h / 2), Size(w, h), CornerRadius(3.dp.toPx()), style = Stroke(2.dp.toPx()),
            )
        }
    }
}

/** Round handles left of the first and right of the last digit. */
fun DrawScope.drawHandles(row: DigitRow, m: Meter) {
    for (p in handles(row, m)) {
        drawCircle(Color.Black.copy(alpha = 0.5f), 15.dp.toPx(), p)
        drawCircle(Color.White, 11.dp.toPx(), p)
    }
}

fun handles(row: DigitRow, m: Meter): List<Offset> {
    val n = m.positions
    val out = (row.boxWidth(n) / 2 + row.height * 0.5f) / row.length
    val dx = (row.x1 - row.x0) * out
    val dy = (row.y1 - row.y0) * out
    return listOf(Offset(row.x0 - dx, row.y0 - dy), Offset(row.x1 + dx, row.y1 + dy))
}
