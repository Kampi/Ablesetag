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

import java.util.stream.Collectors
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sin

/** Probability of the digits 0..9 for each position of the counter, from left to right. */
typealias DigitScores = List<FloatArray>

/** Finds the counter in an image and reads its digits. */
class CounterReader(private val net: DigitNet, private val finder: CounterFinder) {

    /** Finds the counter and fits the row to its digits. Null when there is none. */
    fun find(image: GrayImage, count: Int): Found? {
        val sized = finder.find(image, count).inParallel { f -> f to size(image, f.row, count) }
        val longest = sized.maxOfOrNull { (f, _) -> f.row.length } ?: return null
        // The counter is the largest number on a meter, serial numbers are smaller
        fun rank(f: Found, clarity: Float) = score(f, clarity) + 0.2f * ln(f.row.length / longest).coerceAtLeast(-1f)
        return sized.sortedByDescending { (f, s) -> rank(f, s.second) }
            .take(2)
            .inParallel { (f, s) -> f to ends(image, s, count) }
            .filter { (f, s) -> score(f, s.second) > MIN_SCORE }
            .maxByOrNull { (f, s) -> rank(f, s.second) }
            ?.let { (f, s) -> Found(s.first, score(f, s.second)) }
    }

    // A row of digits has to look like digits to both networks
    private fun score(f: Found, clarity: Float) = f.score * 0.5f + clarity * 0.5f

    private fun <T, R> List<T>.inParallel(work: (T) -> R): List<R> = parallelStream().map { work(it) }.collect(Collectors.toList())

    /** Follows a counter from one camera image to the next. */
    fun follow(image: GrayImage, count: Int, last: DigitRow): Found? =
        finder.find(image, count, last).firstOrNull()?.takeIf { it.score > MIN_SCORE }?.let { it.copy(row = it.row.copy(height = last.height)) }

    /** One look at the image, fast enough for the live camera image. */
    fun quick(image: GrayImage, row: DigitRow, count: Int): DigitScores = look(image, row, count, 0f, 0f, 1f)

    /**
     * Looks at the image several times with slightly moved and resized boxes and uses the average of
     * the clearest looks. This makes up for boxes that do not fit exactly.
     */
    fun read(image: GrayImage, row: DigitRow, count: Int): DigitScores {
        val looks = ArrayList<DigitScores>()
        for (scale in floatArrayOf(0.88f, 1f, 1.14f)) {
            for (dy in floatArrayOf(-0.1f, 0f, 0.1f)) {
                for (dx in floatArrayOf(-0.08f, 0f, 0.08f)) looks += look(image, row, count, dx, dy, scale)
            }
        }
        // Looks that fit the whole counter count, but every digit may sit a little different in its window
        val best = looks.sortedByDescending(::clarity).take(15)
        return List(count) { i ->
            val own = best.sortedByDescending { it[i].max() }.take(8)
            FloatArray(10) { d -> own.sumOf { it[i][d].toDouble() }.toFloat() / own.size }
        }
    }

    /** Tries different sizes and heights and returns the row with the clearest digits and how clear they are. */
    private fun size(image: GrayImage, row: DigitRow, count: Int): Pair<DigitRow, Float> =
        HEIGHTS.flatMap { height ->
            listOf(-0.15f, 0f, 0.15f).map { dy -> moved(row, 0f, 0f, dy * row.height, dy * row.height).copy(height = row.height * height) }
        }.clearest(image, count)

    /** Moves both ends of the row on their own, because a small error of the distance adds up over the digits. */
    private fun ends(image: GrayImage, start: Pair<DigitRow, Float>, count: Int): Pair<DigitRow, Float> {
        var best = start
        for (step in floatArrayOf(0.22f, 0.11f)) {
            val d = step * best.first.height
            best = around { l, r -> moved(best.first, l * d, r * d, 0f, 0f) }.clearest(image, count, best)
            best = around { l, r -> moved(best.first, 0f, 0f, l * d * 0.6f, r * d * 0.6f) }.clearest(image, count, best)
        }
        return best
    }

    private fun around(make: (Int, Int) -> DigitRow): List<DigitRow> =
        (-1..1).flatMap { l -> (-1..1).filter { l != 0 || it != 0 }.map { r -> make(l, r) } }

    private fun List<DigitRow>.clearest(image: GrayImage, count: Int, last: Pair<DigitRow, Float>? = null): Pair<DigitRow, Float> {
        val best = map { it to clarity(look(image, it, count, 0f, 0f, 1f)) }.maxBy { it.second }
        return if (last != null && last.second >= best.second) last else best
    }

    /** Moves the left and the right end along and across the row. */
    private fun moved(r: DigitRow, left: Float, right: Float, leftDown: Float, rightDown: Float): DigitRow {
        val c = cos(r.angle)
        val s = sin(r.angle)
        return DigitRow(
            r.x0 + left * c - leftDown * s, r.y0 + left * s + leftDown * c,
            r.x1 + right * c - rightDown * s, r.y1 + right * s + rightDown * c, r.height,
        )
    }

    /** 1 when all digits are clear. The geometric mean punishes single bad digits, but not too much. */
    private fun clarity(digits: DigitScores): Float =
        kotlin.math.exp(digits.sumOf { ln(it.max().toDouble().coerceAtLeast(0.2)) } / digits.size).toFloat()

    /** [dx] and [dy] move the boxes in heights of a digit, along and across the row. */
    private fun look(image: GrayImage, row: DigitRow, count: Int, dx: Float, dy: Float, scale: Float): DigitScores {
        val scaled = row.copy(height = row.height * scale)
        val stepX = scaled.boxWidth(count) / DigitNet.WIDTH
        val stepY = scaled.boxHeight() / DigitNet.HEIGHT
        val c = cos(row.angle)
        val s = sin(row.angle)
        return List(count) { i ->
            val cx = row.centerX(i, count) + (dx * c - dy * s) * row.height
            val cy = row.centerY(i, count) + (dx * s + dy * c) * row.height
            val cell = FloatArray(DigitNet.WIDTH * DigitNet.HEIGHT)
            for (y in 0 until DigitNet.HEIGHT) for (x in 0 until DigitNet.WIDTH) {
                val u = (x + 0.5f - DigitNet.WIDTH / 2f) * stepX
                val v = (y + 0.5f - DigitNet.HEIGHT / 2f) * stepY
                cell[y * DigitNet.WIDTH + x] = image.area(cx + u * c - v * s, cy + u * s + v * c, stepX, stepY)
            }
            net.classify(cell)
        }
    }

    companion object {
        private val HEIGHTS = listOf(0.72f, 0.85f, 1f, 1.18f, 1.36f)
        private const val MIN_SCORE = 0.5f
    }
}
