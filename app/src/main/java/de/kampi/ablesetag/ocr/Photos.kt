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

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import androidx.camera.core.ImageProxy
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Area in an image, in pixels. */
data class Frame(val left: Float, val top: Float, val width: Float, val height: Float)

/** A part of a photo that starts at [left], [top]. */
data class Cutout(val image: GrayImage, val left: Int, val top: Int)

/** A photo from the gallery with the time it was taken, if the file contains it. */
class PickedPhoto(val bitmap: Bitmap, val time: Long?)

/** Conversions between camera images, files and the [GrayImage] of the recognition. */
object Photos {
    private const val MAX_SIZE = 2000

    /** Upright image of exactly the part that the camera preview shows. */
    fun upright(image: ImageProxy): Bitmap {
        val full = image.toBitmap()
        val crop = image.cropRect
        val matrix = Matrix().apply { postRotate(image.imageInfo.rotationDegrees.toFloat()) }
        return Bitmap.createBitmap(full, crop.left, crop.top, crop.width(), crop.height(), matrix, true)
    }

    /** Gray copy of the part of [bitmap] inside of [area], with its position. */
    fun gray(bitmap: Bitmap, area: Frame): Cutout {
        val left = area.left.toInt().coerceIn(0, bitmap.width - 1)
        val top = area.top.toInt().coerceIn(0, bitmap.height - 1)
        val w = (area.left + area.width).toInt().coerceIn(left + 1, bitmap.width) - left
        val h = (area.top + area.height).toInt().coerceIn(top + 1, bitmap.height) - top
        val argb = IntArray(w * h)
        bitmap.getPixels(argb, 0, w, left, top, w, h)
        val gray = FloatArray(w * h) {
            val c = argb[it]
            (0.299f * ((c shr 16) and 255) + 0.587f * ((c shr 8) and 255) + 0.114f * (c and 255)) / 255f
        }
        return Cutout(GrayImage(w, h, gray), left, top)
    }

    fun save(bitmap: Bitmap, file: File) {
        file.parentFile?.mkdirs()
        file.outputStream().use { limit(bitmap).compress(Bitmap.CompressFormat.JPEG, 85, it) }
    }

    fun load(file: File): Bitmap? = if (file.exists()) BitmapFactory.decodeFile(file.path) else null

    /** Loads a photo from the gallery, turned upright and not larger than needed. */
    fun pick(resolver: ContentResolver, uri: Uri): PickedPhoto {
        val exif = resolver.openInputStream(uri)?.use { runCatching { ExifInterface(it) }.getOrNull() }
        val time = exif?.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)?.let { text ->
            runCatching {
                LocalDateTime.parse(text, DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss")).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            }.getOrNull()
        }?.takeIf { it <= System.currentTimeMillis() }
        val bitmap = if (Build.VERSION.SDK_INT >= 28) {
            // Applies the orientation of the file by itself
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetSampleSize(maxOf(1, maxOf(info.size.width, info.size.height) / MAX_SIZE))
            }
        } else {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            val options = BitmapFactory.Options().apply { inSampleSize = maxOf(1, maxOf(bounds.outWidth, bounds.outHeight) / MAX_SIZE) }
            val raw = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) } ?: throw java.io.IOException(uri.toString())
            val angle = when (exif?.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
            if (angle == 0f) raw else Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, Matrix().apply { postRotate(angle) }, true)
        }
        return PickedPhoto(limit(bitmap), time)
    }

    private fun limit(b: Bitmap): Bitmap {
        val scale = MAX_SIZE.toFloat() / maxOf(b.width, b.height)
        return if (scale >= 1) b else Bitmap.createScaledBitmap(b, (b.width * scale).toInt(), (b.height * scale).toInt(), true)
    }
}
