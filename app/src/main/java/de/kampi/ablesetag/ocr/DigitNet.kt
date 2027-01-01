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
import kotlin.math.exp
import kotlin.math.sqrt

/**
 * Small neural network that recognizes one digit in a gray image of [WIDTH] x [HEIGHT] pixels.
 * Three convolutions with pooling and two dense layers, about 44000 weights. It is trained with
 * synthetic digits only (see ml/train.py), so the weights are free like the rest of the app.
 *
 * It needs no library: one digit takes about 1.3 million multiplications.
 */
class DigitNet private constructor(w: Weights) {
    private val conv1 = Conv(1, 16, 1, w)
    private val conv2 = Conv(16, 32, 1, w)
    private val conv3 = Conv(32, 48, 1, w)
    private val dense1 = Dense(384, 64, w)
    private val dense2 = Dense(64, 10, w)

    init {
        w.end()
    }

    /** Probability of each digit 0..9 for [cell] (brightness, row by row). */
    fun classify(cell: FloatArray): FloatArray {
        require(cell.size == WIDTH * HEIGHT)
        var x = normalize(cell)
        x = pool(conv1.run(x, WIDTH, HEIGHT), 16, WIDTH, HEIGHT)
        x = pool(conv2.run(x, WIDTH / 2, HEIGHT / 2), 32, WIDTH / 2, HEIGHT / 2)
        x = pool(conv3.run(x, WIDTH / 4, HEIGHT / 4), 48, WIDTH / 4, HEIGHT / 4)
        x = dense1.run(x)
        for (i in x.indices) if (x[i] < 0) x[i] = 0f
        return softmax(dense2.run(x))
    }

    private class Dense(inputs: Int, outputs: Int, w: Weights) {
        private val weight = w.take(inputs * outputs)
        private val bias = w.take(outputs)

        fun run(x: FloatArray): FloatArray = FloatArray(bias.size) { o ->
            var sum = bias[o]
            val row = o * x.size
            for (i in x.indices) sum += weight[row + i] * x[i]
            sum
        }
    }

    private fun softmax(x: FloatArray): FloatArray {
        val max = x.max()
        val e = FloatArray(x.size) { exp(x[it] - max) }
        val sum = e.sum()
        return FloatArray(x.size) { e[it] / sum }
    }

    companion object {
        const val WIDTH = 20
        const val HEIGHT = 32

        /** Same brightness and contrast for every digit, exactly as in the training. */
        private fun normalize(x: FloatArray): FloatArray {
            val mean = x.average().toFloat()
            var sum = 0f
            for (v in x) sum += (v - mean) * (v - mean)
            val std = sqrt(sum / x.size) + 0.02f
            return FloatArray(x.size) { (x[it] - mean) / std }
        }

        fun load(stream: InputStream) = DigitNet(Weights.load(stream))
    }
}
