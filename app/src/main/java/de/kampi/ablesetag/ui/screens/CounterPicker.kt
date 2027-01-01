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

package de.kampi.ablesetag.ui.screens

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import de.kampi.ablesetag.Graph
import de.kampi.ablesetag.R
import de.kampi.ablesetag.data.Meter
import de.kampi.ablesetag.ocr.DigitRow
import de.kampi.ablesetag.ocr.Frame
import de.kampi.ablesetag.ocr.Photos
import de.kampi.ablesetag.ocr.ReadingDecoder
import de.kampi.ablesetag.ocr.Recognition
import de.kampi.ablesetag.ui.aimArea
import de.kampi.ablesetag.ui.drawHandles
import de.kampi.ablesetag.ui.drawRow
import de.kampi.ablesetag.ui.handles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private enum class Search { RUNNING, FOUND, FAILED }

/** The visible part of the photo: [center] of the view in the photo and pixels of the view per pixel of the photo. */
private data class Look(val center: Offset, val scale: Float) {
    fun toView(p: Offset, view: Offset) = (p - center) * scale + view / 2f
    fun row(r: DigitRow, view: Offset) = r.transform(scale, view.x / 2 - center.x * scale, view.y / 2 - center.y * scale)
}

/**
 * Searches the counter in the photo and shows one box per digit. When the boxes do not fit, the user
 * moves them: two handles set the distance of the digits and the tilt, the slider the size of the boxes.
 */
@Composable
fun CounterPicker(bitmap: Bitmap, meter: Meter, expected: LongRange?, onResult: (Recognition?) -> Unit) {
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    val n = meter.positions
    var search by remember(bitmap) { mutableStateOf(Search.RUNNING) }
    var attempt by remember(bitmap) { mutableIntStateOf(0) }
    var row by remember(bitmap) { mutableStateOf(DigitRow.default(bitmap.width.toFloat(), bitmap.height.toFloat(), n)) }
    var view by remember { mutableStateOf(Offset.Zero) }
    var look by remember(bitmap) { mutableStateOf<Look?>(null) }
    val deliver by rememberUpdatedState(onResult)

    // Shows the counter with some space around it
    fun show(r: DigitRow) {
        if (view.x <= 0) return
        val scale = view.x * 0.72f / (r.length + r.height)
        look = Look(Offset((r.x0 + r.x1) / 2, (r.y0 + r.y1) / 2), scale)
    }

    LaunchedEffect(bitmap, attempt) {
        search = Search.RUNNING
        val found = withContext(Dispatchers.Default) { findCounter(bitmap, n) }
        if (found != null) row = found
        show(row)
        search = if (found != null) Search.FOUND else Search.FAILED
    }
    LaunchedEffect(view) { if (look == null) show(row) }
    LaunchedEffect(bitmap, row, search) {
        // Without a counter the boxes are somewhere, their digits would be nonsense
        if (search == Search.RUNNING || search == Search.FAILED) {
            deliver(null)
            return@LaunchedEffect
        }
        delay(200) // wait until the finger rests
        val r = row
        deliver(
            withContext(Dispatchers.Default) {
                val cut = Photos.gray(bitmap, areaAround(r))
                ReadingDecoder.decode(Graph.counterReader.read(cut.image, r.transform(1f, -cut.left.toFloat(), -cut.top.toFloat()), n), expected)
            },
        )
    }

    Canvas(
        Modifier.fillMaxWidth().aspectRatio(1.7f).clipToBounds().background(Color.Black)
            .onSizeChanged { view = Offset(it.width.toFloat(), it.height.toFloat()) }
            .pointerInput(bitmap) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val start = look ?: return@awaitEachGesture
                    val size = size.toSize().let { Offset(it.width, it.height) }
                    val shown = start.row(row, size)
                    // The nearest handle within reach of a finger, else the whole row
                    val near = handles(shown, meter).withIndex().minBy { (it.value - down.position).getDistance() }
                    val handle = near.index.takeIf { (near.value - down.position).getDistance() < 36.dp.toPx() }
                    val onRow = handle == null && down.position.x in shown.x0 - shown.height..shown.x1 + shown.height &&
                        kotlin.math.abs(down.position.y - (shown.y0 + shown.y1) / 2) < shown.boxHeight()
                    down.consume()
                    var zooming = false
                    do {
                        val event = awaitPointerEvent()
                        val l = look ?: break
                        if (event.changes.count { it.pressed } > 1) zooming = true
                        val pan = event.calculatePan() / l.scale
                        if (zooming) {
                            val zoom = event.calculateZoom()
                            val c = event.calculateCentroid(useCurrent = false)
                            if (c != Offset.Unspecified) {
                                val scale = (l.scale * zoom).coerceIn(size.x / bitmap.width * 0.5f, size.x / 60f)
                                // The point between the fingers stays where it is
                                val point = l.center + (c - size / 2f) / l.scale
                                look = Look(point - (c - size / 2f) / scale - pan, scale)
                            }
                        } else if (pan != Offset.Zero) {
                            if (handle != null || onRow) {
                                val r = row
                                val moved = when (handle) {
                                    0 -> r.copy(x0 = r.x0 + pan.x, y0 = r.y0 + pan.y)
                                    1 -> r.copy(x1 = r.x1 + pan.x, y1 = r.y1 + pan.y)
                                    else -> r.transform(1f, pan.x, pan.y)
                                }
                                // The first digit stays left of the last one
                                if (moved.x1 - moved.x0 > r.height * 0.5f * (n - 1)) row = moved
                                if (search == Search.FAILED) search = Search.FOUND
                            } else {
                                look = l.copy(center = l.center - pan)
                            }
                        }
                        event.changes.forEach { if (it.positionChanged()) it.consume() }
                    } while (event.changes.any { it.pressed })
                }
            },
    ) {
        val l = look ?: return@Canvas
        val v = Offset(size.width, size.height)
        val origin = l.toView(Offset.Zero, v)
        drawImage(
            image, dstOffset = IntOffset(origin.x.roundToInt(), origin.y.roundToInt()),
            dstSize = IntSize((bitmap.width * l.scale).roundToInt(), (bitmap.height * l.scale).roundToInt()), filterQuality = FilterQuality.Medium,
        )
        if (search != Search.RUNNING) {
            val shown = l.row(row, v)
            drawRow(shown, meter)
            drawHandles(shown, meter)
        }
    }
    when (search) {
        Search.RUNNING -> Text(stringResource(R.string.picker_searching))
        Search.FAILED -> Text(stringResource(R.string.picker_not_found), color = MaterialTheme.colorScheme.error)
        Search.FOUND -> Unit
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.picker_size), style = MaterialTheme.typography.bodySmall)
        // Relative to the distance of the digits
        val ratio = row.height / row.pitch(n)
        Slider(
            ratio.coerceIn(SIZES), { row = row.copy(height = row.pitch(n) * it); if (search == Search.FAILED) search = Search.FOUND },
            Modifier.weight(1f).padding(horizontal = 12.dp), valueRange = SIZES,
        )
        TextButton(onClick = { attempt++ }, enabled = search != Search.RUNNING) { Text(stringResource(R.string.picker_again)) }
    }
    Text(stringResource(R.string.picker_hint), style = MaterialTheme.typography.bodySmall)
}

private val SIZES = 0.5f..2f

/** First where the camera aimed, then in the whole photo, e.g. for a photo from the gallery. */
private fun findCounter(bitmap: Bitmap, count: Int): DigitRow? {
    val w = bitmap.width.toFloat()
    val h = bitmap.height.toFloat()
    val reader = Graph.counterReader
    fun inArea(area: Frame) = Photos.gray(bitmap, area).let { cut ->
        reader.find(cut.image, count)?.let { it.copy(row = it.row.transform(1f, cut.left.toFloat(), cut.top.toFloat())) }
    }
    inArea(aimArea(w, h))?.takeIf { it.score > 0.65f }?.let { return it.row }
    // Overlapping tiles, so that a small counter is large enough in one of them
    val areas = buildList {
        add(aimArea(w, h))
        add(Frame(0f, 0f, w, h))
        val tw = w * 0.6f
        val th = minOf(tw * 0.6f, h)
        var y = 0f
        while (true) {
            for (x in listOf(0f, w * 0.2f, w * 0.4f)) add(Frame(x, y, tw, th))
            if (y + th >= h) break
            y = minOf(y + th * 0.6f, h - th)
        }
    }
    return areas.mapNotNull(::inArea).maxByOrNull { it.score }?.row
}

private fun areaAround(r: DigitRow): Frame {
    val m = r.height * 1.5f
    val top = minOf(r.y0, r.y1) - m
    return Frame(r.x0 - m, top, r.x1 - r.x0 + 2 * m, maxOf(r.y0, r.y1) + m - top)
}
