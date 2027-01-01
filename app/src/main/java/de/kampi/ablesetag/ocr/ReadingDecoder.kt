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

import kotlin.math.ln

/** A recognized counter. [digits] contains all positions, [confidence] the probability of each one. */
data class Recognition(val digits: String, val confidence: List<Float>) {
    /** Positions the user should look at. */
    val unsure: Set<Int> get() = confidence.indices.filter { confidence[it] < SURE }.toSet()

    companion object {
        const val SURE = 0.8f
    }
}

/**
 * Turns the probabilities of the digits into the most likely counter value. Two things help where a
 * single digit is unclear:
 *  - A wheel only turns while the wheel to its right goes from 9 to 0. A digit between 3 and 4 is
 *    therefore a 3 next to a 9 and a 4 next to a 0.
 *  - A meter does not run backwards and does not jump: values outside of [expected] are less likely.
 */
object ReadingDecoder {
    private const val CHOICES = 4
    private const val BEAM = 300
    private const val WRONG_WHEEL = 2.0
    private const val UNEXPECTED = 4.0

    private class Candidate(val value: Long, val last: Int, val score: Double, val digits: IntArray)

    /** [expected] is given in units of the last digit, e.g. tenths for a counter with one decimal. */
    fun decode(scores: DigitScores, expected: LongRange? = null): Recognition {
        var beam = listOf(Candidate(0, -1, 0.0, IntArray(0)))
        scores.forEachIndexed { i, p ->
            val choices = p.indices.sortedByDescending { p[it] }.take(CHOICES)
            beam = beam.flatMap { c ->
                choices.map { d ->
                    val turning = if (i > 0) wheelPenalty(scores[i - 1], c.last, d) else 0.0
                    Candidate(c.value * 10 + d, d, c.score + ln(p[d] + 1e-4) - turning, c.digits + d)
                }
            }.sortedByDescending { it.score }.take(BEAM)
        }
        val best = beam.maxBy { it.score - if (expected == null || it.value in expected) 0.0 else UNEXPECTED }
        return Recognition(best.digits.joinToString(""), best.digits.mapIndexed { i, d -> scores[i][d] })
    }

    /** Penalty when the wheel with the probabilities [p] stands between two digits and [chosen] does not fit to the [right] one. */
    private fun wheelPenalty(p: FloatArray, chosen: Int, right: Int): Double {
        val next = (chosen + 1) % 10
        val previous = (chosen + 9) % 10
        return when {
            p[chosen] < 0.1f -> 0.0
            p[next] > 0.15f && right < 5 -> WRONG_WHEEL
            p[previous] > 0.15f && right >= 5 -> WRONG_WHEEL
            else -> 0.0
        }
    }
}
