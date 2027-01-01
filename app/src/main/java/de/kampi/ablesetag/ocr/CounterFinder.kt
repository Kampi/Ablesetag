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

import java.io.InputStream
import java.util.stream.IntStream
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** A counter that was found. [score] is 1 when every digit was clearly seen. */
data class Found(val row: DigitRow, val score: Float)

/**
 * Finds the counter in a part of a photo. A small network marks the centers of digits with a height
 * of about [DIGIT] pixels, so it looks at the image in several sizes. Then the best row of equally
 * spaced marks is chosen. The number of digits is known from the settings of the meter, which
 * tells the counter apart from serial numbers. Trained with drawn meters only (ml/locator.py).
 */
class CounterFinder private constructor(w: Weights) {
    private val conv1 = Conv(1, 12, 1, w)
    private val conv2 = Conv(12, 24, 1, w)
    private val conv3 = Conv(24, 32, 1, w)
    private val conv4 = Conv(32, 32, 2, w)
    private val last = w.take(32)
    private val lastBias = w.take(1)[0]

    init {
        w.end()
    }

    /**
     * Looks for counters with [count] digits, best first. With [near], the row of the last camera
     * image, only its size is searched, which is fast enough for the live image.
     */
    fun find(image: GrayImage, count: Int, near: DigitRow? = null): List<Found> {
        val widths = if (near != null) listOf((image.width * DIGIT / near.height).coerceIn(80f, 700f).roundToInt())
        else WIDTHS
        // The sizes are independent of each other
        val lists = arrayOfNulls<List<Found>>(widths.size)
        IntStream.range(0, widths.size).parallel().forEach { lists[it] = search(image, count, widths[it]) }
        val all = lists.flatMap { it.orEmpty() }.sortedByDescending { it.score }
        // The same counter is found in several sizes
        val result = ArrayList<Found>()
        for (f in all) if (result.size < 6 && result.none { same(it.row, f.row, count) }) result += f
        return result
    }

    private fun same(a: DigitRow, b: DigitRow, count: Int): Boolean {
        val limit = a.pitch(count) * 0.3f
        return abs(a.x0 - b.x0) < limit && abs(a.x1 - b.x1) < limit && abs(a.y0 - b.y0) < limit && abs(a.y1 - b.y1) < limit &&
            a.height / b.height in 0.8f..1.25f
    }

    private class Mark(val x: Float, val y: Float, val p: Float)

    private fun search(image: GrayImage, count: Int, width: Int): List<Found> {
        val w = width / 4 * 4
        val step = image.width.toFloat() / w
        val h = (image.height / step).toInt() / 4 * 4
        if (w < 32 || h < 24) return emptyList()
        val small = FloatArray(w * h) { image.area((it % w + 0.5f) * step, (it / w + 0.5f) * step, step, step) }
        val map = marks(contrast(small, w, h), w, h)
        val mw = w / 4
        val mh = h / 4

        fun at(x: Float, y: Float): Float {
            // Small deviations are allowed, the digits are no machine drawing
            val cx = x.toInt()
            val cy = y.toInt()
            if (x < 0 || y < 0 || cx >= mw || cy >= mh) return 0f
            var best = 0f
            for (yy in maxOf(0, cy - 1)..minOf(mh - 1, cy + 1)) for (xx in maxOf(0, cx - 1)..minOf(mw - 1, cx + 1)) {
                best = maxOf(best, map[yy * mw + xx])
            }
            return best
        }

        val peaks = peaks(map, mw, mh)
        val found = ArrayList<Found>()
        for (a in peaks) for (b in peaks) {
            val dx = b.x - a.x
            val dy = b.y - a.y
            if (dx <= 2 || abs(dy) > dx * 0.25f) continue
            for (k in 1 until count) {
                val px = dx / k
                if (px * 4 < 10) break
                if (px * 4 > 42) continue
                val py = dy / k
                for (first in 0 until count - k) {
                    val sx = a.x - first * px
                    val sy = a.y - first * py
                    if (sx < 0 || sx + (count - 1) * px >= mw) continue
                    var sum = 0f
                    for (i in 0 until count) sum += at(sx + i * px, sy + i * py)
                    // A digit next to the row belongs to a longer number
                    val outside = at(sx - px, sy - py) + at(sx + count * px, sy + count * py)
                    val score = sum / count - outside * 0.12f
                    if (score < MIN_SCORE) continue
                    found += Found(DigitRow(sx * 4, sy * 4, (sx + (count - 1) * px) * 4, (sy + (count - 1) * py) * 4, DIGIT).transform(step, 0f, 0f), score)
                }
            }
        }
        return found.sortedByDescending { it.score }.take(12)
    }

    /** Local maxima of the map, with the position between the cells. */
    private fun peaks(map: FloatArray, w: Int, h: Int): List<Mark> {
        val list = ArrayList<Mark>()
        for (y in 0 until h) for (x in 0 until w) {
            val p = map[y * w + x]
            if (p < 0.25f) continue
            var sum = 0f
            var sx = 0f
            var sy = 0f
            var top = true
            for (yy in maxOf(0, y - 1)..minOf(h - 1, y + 1)) for (xx in maxOf(0, x - 1)..minOf(w - 1, x + 1)) {
                val q = map[yy * w + xx]
                if (q > p) top = false
                sum += q
                sx += q * (xx + 0.5f)
                sy += q * (yy + 0.5f)
            }
            if (top) list += Mark(sx / sum, sy / sum, p)
        }
        return list.sortedByDescending { it.p }.take(50)
    }

    /** Brightness compared with the surroundings of 33 x 33 pixels, as in the training. */
    private fun contrast(x: FloatArray, w: Int, h: Int): FloatArray {
        val sum = DoubleArray((w + 1) * (h + 1))
        val squares = DoubleArray((w + 1) * (h + 1))
        for (y in 0 until h) {
            var s = 0.0
            var q = 0.0
            for (i in 0 until w) {
                val v = x[y * w + i].toDouble()
                s += v
                q += v * v
                sum[(y + 1) * (w + 1) + i + 1] = sum[y * (w + 1) + i + 1] + s
                squares[(y + 1) * (w + 1) + i + 1] = squares[y * (w + 1) + i + 1] + q
            }
        }
        return FloatArray(w * h) {
            val x0 = maxOf(0, it % w - 16)
            val x1 = minOf(w, it % w + 17)
            val y0 = maxOf(0, it / w - 16) * (w + 1)
            val y1 = minOf(h, it / w + 17) * (w + 1)
            val n = (x1 - x0) * ((y1 - y0) / (w + 1))
            val mean = (sum[y1 + x1] - sum[y1 + x0] - sum[y0 + x1] + sum[y0 + x0]) / n
            val square = (squares[y1 + x1] - squares[y1 + x0] - squares[y0 + x1] + squares[y0 + x0]) / n
            ((x[it] - mean) / (sqrt(maxOf(0.0, square - mean * mean)) + 0.04)).toFloat()
        }
    }

    /** Probability of a digit center for every cell of 4 x 4 pixels. */
    private fun marks(image: FloatArray, w: Int, h: Int): FloatArray {
        var x = pool(conv1.run(image, w, h), 12, w, h)
        x = pool(conv2.run(x, w / 2, h / 2), 24, w / 2, h / 2)
        val mw = w / 4
        val mh = h / 4
        x = conv4.run(conv3.run(x, mw, mh), mw, mh)
        return FloatArray(mw * mh) { i ->
            var sum = lastBias
            for (c in 0 until 32) sum += last[c] * x[c * mw * mh + i]
            1 / (1 + exp(-sum))
        }
    }

    companion object {
        /** Height of the digits the network reacts to best. */
        private const val DIGIT = 21f
        private const val MIN_SCORE = 0.35f

        /** Widths to which the image is scaled, for counters that fill about a third of it up to all of it. */
        private val WIDTHS = listOf(100, 145, 210, 305, 440, 600)

        fun load(stream: InputStream) = CounterFinder(Weights.load(stream))
    }
}
