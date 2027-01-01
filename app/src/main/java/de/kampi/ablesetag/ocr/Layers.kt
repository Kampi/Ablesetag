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
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Takes the weights of one layer after the other out of a file written by the scripts in ml/. */
internal class Weights(private val values: FloatArray) {
    private var pos = 0

    fun take(n: Int): FloatArray = values.copyOfRange(pos, pos + n).also { pos += n }
    fun end() = require(pos == values.size) { "Expected $pos weights, got ${values.size}" }

    companion object {
        /** 16-bit floats, little endian. */
        fun load(stream: InputStream): Weights {
            val buffer = ByteBuffer.wrap(stream.use { it.readBytes() }).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            return Weights(FloatArray(buffer.remaining()) { halfToFloat(buffer.get(it).toInt() and 0xFFFF) })
        }

        private fun halfToFloat(h: Int): Float {
            val sign = if (h and 0x8000 != 0) -1f else 1f
            val exponent = (h shr 10) and 0x1F
            val fraction = h and 0x3FF
            return sign * when (exponent) {
                0 -> fraction / 16777216f // 2^-24
                else -> Float.fromBits(((exponent + 112) shl 23) or (fraction shl 13))
            }
        }
    }
}

/** 3x3 convolution that keeps the size of the image, followed by ReLU. */
internal class Conv(private val inputs: Int, private val outputs: Int, private val dilation: Int, weights: Weights) {
    private val weight = weights.take(inputs * outputs * 9)
    private val bias = weights.take(outputs)

    fun run(x: FloatArray, w: Int, h: Int): FloatArray {
        val out = FloatArray(outputs * w * h)
        for (o in 0 until outputs) {
            val base = o * w * h
            out.fill(bias[o], base, base + w * h)
            for (c in 0 until inputs) {
                val source = c * w * h
                for (ky in -1..1) for (kx in -1..1) {
                    val k = weight[((o * inputs + c) * 3 + ky + 1) * 3 + kx + 1]
                    val dx = kx * dilation
                    val dy = ky * dilation
                    val x0 = maxOf(0, -dx)
                    val x1 = minOf(w, w - dx)
                    for (y in maxOf(0, -dy) until minOf(h, h - dy)) {
                        val to = base + y * w
                        val from = source + (y + dy) * w + dx
                        for (i in x0 until x1) out[to + i] += k * x[from + i]
                    }
                }
            }
            for (i in base until base + w * h) if (out[i] < 0) out[i] = 0f
        }
        return out
    }
}

/** Halves the size, keeps the largest of four values. */
internal fun pool(x: FloatArray, channels: Int, w: Int, h: Int): FloatArray {
    val pw = w / 2
    val ph = h / 2
    val out = FloatArray(channels * pw * ph)
    for (c in 0 until channels) for (y in 0 until ph) for (i in 0 until pw) {
        val s = c * w * h + 2 * y * w + 2 * i
        out[(c * ph + y) * pw + i] = maxOf(maxOf(x[s], x[s + 1]), maxOf(x[s + w], x[s + w + 1]))
    }
    return out
}
