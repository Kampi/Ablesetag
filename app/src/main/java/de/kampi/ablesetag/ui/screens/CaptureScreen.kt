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

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.FlashlightOff
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFloatingActionButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import de.kampi.ablesetag.Graph
import de.kampi.ablesetag.R
import de.kampi.ablesetag.data.Meter
import de.kampi.ablesetag.ocr.DigitRow
import de.kampi.ablesetag.ocr.DigitScores
import de.kampi.ablesetag.ocr.LiveTracker
import de.kampi.ablesetag.ocr.Photos
import de.kampi.ablesetag.ocr.PickedPhoto
import de.kampi.ablesetag.ocr.ReadingDecoder
import de.kampi.ablesetag.ocr.Recognition
import de.kampi.ablesetag.ui.AppState
import de.kampi.ablesetag.ui.AppViewModel
import de.kampi.ablesetag.ui.aimArea
import de.kampi.ablesetag.ui.drawAim
import de.kampi.ablesetag.ui.drawRow
import de.kampi.ablesetag.ui.editDigits
import java.util.concurrent.Executors

/** Camera that searches the counter by itself. The user aims roughly and sees what was found. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CaptureScreen(vm: AppViewModel, state: AppState, meter: Meter, onBack: () -> Unit) {
    val context = LocalContext.current
    val permission = rememberCameraPermission()
    val granted = permission.granted
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let(vm::pickPhoto) }

    val expected = remember(state, meter) { state.expected(meter, System.currentTimeMillis()) }
    var live by remember { mutableStateOf<LiveResult?>(null) }
    var zoom by rememberSaveable { mutableFloatStateOf(2f) }
    var zoomRange by remember { mutableStateOf(1f..1f) }
    var torch by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val capture = remember {
        ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .setResolutionSelector(resolution(4000, 3000))
            .build()
    }

    fun shoot() {
        busy = true
        capture.takePicture(
            ContextCompat.getMainExecutor(context),
            object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureSuccess(image: ImageProxy) {
                    val bitmap = image.use(Photos::upright)
                    vm.photo.value = PickedPhoto(bitmap, System.currentTimeMillis())
                    busy = false
                }

                override fun onError(e: ImageCaptureException) {
                    busy = false
                }
            },
        )
    }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(meter.name) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) } },
            actions = {
                if (granted) IconButton(onClick = { torch = !torch }) {
                    Icon(if (torch) Icons.Filled.FlashlightOn else Icons.Filled.FlashlightOff, stringResource(R.string.capture_light))
                }
            },
        )
        Box(Modifier.fillMaxWidth().weight(1f).clipToBounds().background(Color.Black), contentAlignment = Alignment.Center) {
            if (granted) {
                CameraPreview(meter, capture, torch, zoom, { zoom = it }, { zoomRange = it }) { found, scores ->
                    live = found?.let { LiveResult(it, scores?.let { d -> ReadingDecoder.decode(d, expected) }) }
                }
                Canvas(Modifier.fillMaxSize()) {
                    drawAim()
                    // The row comes as a fraction of the width, the camera image has the shape of this view
                    live?.let { drawRow(it.row.transform(size.width, 0f, 0f), meter) }
                }
                Text(
                    stringResource(if (live == null) R.string.capture_hint else R.string.capture_found), Modifier.align(Alignment.TopCenter).padding(16.dp),
                    color = Color.White, textAlign = TextAlign.Center,
                )
            } else {
                CameraDenied(permission.ask)
            }
        }
        Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            RecognizedDigits(live?.digits, meter)
            if (zoomRange.endInclusive > zoomRange.start) Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.capture_zoom, zoom), style = MaterialTheme.typography.bodySmall)
                Slider(zoom.coerceIn(zoomRange), { zoom = it }, Modifier.weight(1f).padding(start = 12.dp), valueRange = zoomRange)
            }
            Box(Modifier.fillMaxWidth()) {
                IconButton(
                    onClick = { gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    modifier = Modifier.align(Alignment.CenterStart).size(56.dp),
                ) { Icon(Icons.Filled.PhotoLibrary, stringResource(R.string.capture_gallery)) }
                LargeFloatingActionButton(onClick = { if (granted && !busy) shoot() }, modifier = Modifier.align(Alignment.Center)) {
                    Icon(Icons.Filled.PhotoCamera, stringResource(R.string.capture_shoot), Modifier.size(36.dp))
                }
            }
        }
    }
}

/** Counter in the camera image, with coordinates as fractions of the width. */
private class LiveResult(val row: DigitRow, val digits: Recognition?)

/** The digits in large type, unsure ones in red. */
@Composable
fun RecognizedDigits(r: Recognition?, meter: Meter) {
    val error = MaterialTheme.colorScheme.error
    Text(
        buildAnnotatedString {
            if (r == null) append("–")
            else {
                // The comma moves the positions after it by one
                editDigits(r.digits, meter.decimals).forEachIndexed { i, c ->
                    val position = if (i > meter.digits) i - 1 else i
                    if (c.isDigit() && position in r.unsure) withStyle(SpanStyle(color = error)) { append(c) } else append(c)
                }
            }
        },
        style = MaterialTheme.typography.headlineMedium, fontFamily = FontFamily.Monospace,
    )
}

internal fun resolution(w: Int, h: Int) = ResolutionSelector.Builder()
    .setResolutionStrategy(ResolutionStrategy(android.util.Size(w, h), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
    .build()

/** Beyond this the image only gets coarser on most phones. */
private const val MAX_ZOOM = 6f

@Composable
private fun CameraPreview(
    meter: Meter,
    capture: ImageCapture,
    torch: Boolean,
    zoom: Float,
    onZoom: (Float) -> Unit,
    onZoomRange: (ClosedFloatingPointRange<Float>) -> Unit,
    onResult: (DigitRow?, DigitScores?) -> Unit,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val view = remember { PreviewView(context).apply { scaleType = PreviewView.ScaleType.FILL_CENTER } }
    var camera by remember { mutableStateOf<Camera?>(null) }
    val currentZoom by rememberUpdatedState(zoom)
    val changeZoom by rememberUpdatedState(onZoom)
    val deliver by rememberUpdatedState(onResult)

    DisposableEffect(owner) {
        val main = ContextCompat.getMainExecutor(context)
        val worker = Executors.newSingleThreadExecutor()
        val future = ProcessCameraProvider.getInstance(context)
        var closed = false
        var provider: ProcessCameraProvider? = null
        val analysis = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setResolutionSelector(resolution(1920, 1440))
            .build()
        val tracker = LiveTracker(Graph.counterReader, meter.positions)
        analysis.setAnalyzer(worker) { image ->
            val bitmap = image.use(Photos::upright)
            val cut = Photos.gray(bitmap, aimArea(bitmap.width.toFloat(), bitmap.height.toFloat()))
            val scores = tracker.next(cut.image)
            val row = tracker.row?.transform(1f, cut.left.toFloat(), cut.top.toFloat())?.transform(1f / bitmap.width, 0f, 0f)
            main.execute { if (!closed) deliver(row, scores) }
        }
        future.addListener({
            // The view has to be measured first, its size defines the part of the image that is used
            view.post {
                val port = view.viewPort
                if (closed || port == null) return@post
                val p = future.get().also { provider = it }
                val preview = Preview.Builder().build().apply { surfaceProvider = view.surfaceProvider }
                val group = UseCaseGroup.Builder().setViewPort(port).addUseCase(preview).addUseCase(capture).addUseCase(analysis).build()
                p.unbindAll()
                camera = runCatching { p.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, group) }.getOrNull()
            }
        }, main)
        onDispose {
            closed = true
            provider?.unbindAll()
            worker.shutdown()
        }
    }
    LaunchedEffect(camera, torch) { camera?.cameraControl?.enableTorch(torch) }
    LaunchedEffect(camera) {
        camera?.cameraInfo?.zoomState?.value?.let { onZoomRange(maxOf(1f, it.minZoomRatio)..it.maxZoomRatio.coerceIn(1f, MAX_ZOOM)) }
    }
    LaunchedEffect(camera, zoom) {
        val state = camera?.cameraInfo?.zoomState?.value ?: return@LaunchedEffect
        camera?.cameraControl?.setZoomRatio(zoom.coerceIn(state.minZoomRatio, state.maxZoomRatio))
    }
    AndroidView(
        { view },
        Modifier.fillMaxSize()
            .pointerInput(camera) {
                detectTransformGestures { _, _, change, _ ->
                    val max = camera?.cameraInfo?.zoomState?.value?.maxZoomRatio ?: 1f
                    if (change != 1f) changeZoom((currentZoom * change).coerceIn(1f, maxOf(1f, minOf(max, MAX_ZOOM))))
                }
            }
            // Tap to focus
            .pointerInput(camera) {
                detectTapGestures { p ->
                    camera?.cameraControl?.startFocusAndMetering(FocusMeteringAction.Builder(view.meteringPointFactory.createPoint(p.x, p.y)).build())
                }
            },
    )
}
