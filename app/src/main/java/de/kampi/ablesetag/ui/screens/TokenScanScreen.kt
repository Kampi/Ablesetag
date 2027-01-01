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

import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import de.kampi.ablesetag.R
import de.kampi.ablesetag.homeassistant.TokenQr
import java.util.concurrent.Executors

/** Camera that waits for the QR code of an access token. Images are neither stored nor sent. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TokenScanScreen(onToken: (String) -> Unit, onBack: () -> Unit) {
    val permission = rememberCameraPermission()
    var wrongCode by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(stringResource(R.string.ha_scan)) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) } },
        )
        Box(Modifier.fillMaxWidth().weight(1f).clipToBounds().background(Color.Black), contentAlignment = Alignment.Center) {
            if (permission.granted) {
                QrPreview { text ->
                    val token = TokenQr.token(text)
                    if (token != null) onToken(token) else wrongCode = true
                }
                Text(
                    stringResource(if (wrongCode) R.string.ha_scan_wrong else R.string.ha_scan_hint),
                    Modifier.align(Alignment.TopCenter).fillMaxWidth().background(Color.Black.copy(alpha = 0.6f)).padding(16.dp),
                    color = Color.White, textAlign = TextAlign.Center,
                )
            } else {
                CameraDenied(permission.ask)
            }
        }
    }
}

@Composable
private fun QrPreview(onText: (String) -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val view = remember { PreviewView(context) }
    val deliver by rememberUpdatedState(onText)
    DisposableEffect(owner) {
        val main = ContextCompat.getMainExecutor(context)
        val worker = Executors.newSingleThreadExecutor()
        val future = ProcessCameraProvider.getInstance(context)
        var closed = false
        var provider: ProcessCameraProvider? = null
        // A token makes a dense code, so the image needs some resolution
        val analysis = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setResolutionSelector(resolution(1280, 960))
            .build()
        analysis.setAnalyzer(worker) { image ->
            val text = image.use {
                val plane = it.planes[0]
                // The last row may end before the full stride
                val bytes = ByteArray(plane.rowStride * it.height)
                plane.buffer.get(bytes, 0, minOf(bytes.size, plane.buffer.remaining()))
                TokenQr.decode(bytes, plane.rowStride, it.width, it.height)
            }
            if (text != null) main.execute { if (!closed) deliver(text) }
        }
        future.addListener({
            if (!closed) {
                val p = future.get().also { provider = it }
                val preview = Preview.Builder().build().apply { surfaceProvider = view.surfaceProvider }
                p.unbindAll()
                runCatching { p.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis) }
            }
        }, main)
        onDispose {
            closed = true
            provider?.unbindAll()
            worker.shutdown()
        }
    }
    AndroidView({ view }, Modifier.fillMaxSize())
}
