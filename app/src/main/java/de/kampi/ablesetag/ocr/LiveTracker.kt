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

/** Follows the counter through the images of the camera and averages what it reads. */
class LiveTracker(private val reader: CounterReader, private val count: Int) {
    /** Counter in the last image, null while none is visible. */
    var row: DigitRow? = null
        private set
    private var smooth: DigitScores? = null
    private var missed = 0

    fun next(image: GrayImage): DigitScores? {
        val last = row
        // The size is known from the image before, which makes the search several times faster
        val found = if (last != null) reader.follow(image, count, last) else reader.find(image, count)
        if (found == null) {
            // A single blurred image is no reason to start again
            if (++missed > 2) {
                row = null
                smooth = null
            }
            return smooth
        }
        missed = 0
        row = found.row
        val now = reader.quick(image, found.row, count)
        val before = smooth
        return (if (before == null) now else now.mapIndexed { i, p -> FloatArray(10) { before[i][it] * 0.6f + p[it] * 0.4f } }).also { smooth = it }
    }
}
