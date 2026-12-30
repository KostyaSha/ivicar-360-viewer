package io.viewer360.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import io.viewer360.model.*
import io.viewer360.renderer.*
import java.util.concurrent.Executors
import kotlin.math.*

private data class Request(val vehicle: Vehicle, val view: View, val size: IntSize)
private class Frame(val source: Vehicle, val view: View, val bitmap: ImageBitmap)

internal data class PreviewStatus(val renderer: String? = null, val missing: List<String> = emptyList()) {
    fun text(lang: Language): String {
        if (renderer == null) return lang.bgfxError
        return renderer + if (missing.isEmpty()) "" else "    ${lang.missingTextures} · ${missing.joinToString()}"
    }
}

/** Only the last requested pose matters when the mouse moves faster than readback. */
@Composable
fun Preview(
    vehicle: Vehicle, view: View, modifier: Modifier,
    onOrbit: (Float, Float) -> Unit, onZoom: (Float) -> Unit,
    onStatus: (String) -> Unit,
) {
    val lang = LocalLanguage.current
    val queue = remember { Channel<Request>(Channel.CONFLATED) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    var frame by remember { mutableStateOf<Frame?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val orbit by rememberUpdatedState(onOrbit)
    val zoom by rememberUpdatedState(onZoom)
    var status by remember { mutableStateOf<PreviewStatus?>(null) }
    LaunchedEffect(status, lang) { status?.let { onStatus(it.text(lang)) } }
    LaunchedEffect(queue) {
        try {
            Executors.newSingleThreadExecutor { Thread(it, "bgfx-preview") }.asCoroutineDispatcher().use { gpu ->
                val renderer = CarRenderer()
                try {
                    val backend = withContext(gpu) { renderer.initialize() }
                    for (request in queue) {
                        val (car, pose, s) = request
                        // Supersample fine instruments and the calibration pattern
                        // on small viewports, within the same GPU cap.
                        val scale = min(if (pose.eye == null && !pose.surround) 1.0 else 2.0, 1920.0 / max(s.width, s.height))
                        val w = max(1, (s.width * scale).roundToInt())
                        val h = max(1, (s.height * scale).roundToInt())
                        try {
                            val result = withContext(gpu) {
                                val pixels = renderer.render(car, pose, w, h)
                                val info = ImageInfo(w, h, ColorType.BGRA_8888, ColorAlphaType.PREMUL)
                                val bitmap = org.jetbrains.skia.Image.makeRaster(info, pixels, w * 4).use { it.toComposeImageBitmap() }
                                Frame(car, pose, bitmap) to renderer.missingTextures.toList()
                            }
                            frame = result.first
                            error = null
                            val missing = result.second
                            val mode = if (pose.surround) "    •    360°   /   NV21   /   8296_1017" else ""
                            status = PreviewStatus("bgfx   /   $backend$mode", missing)
                        } catch (e: Exception) {
                            if (e is CancellationException) throw e
                            error = e.message ?: e.toString()
                        }
                    }
                } finally {
                    withContext(NonCancellable + gpu) { renderer.close() }
                }
            }
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            e.printStackTrace()
            error = e.message ?: e.toString()
            status = PreviewStatus()
        }
    }
    LaunchedEffect(vehicle, view, size) {
        if (size.width > 0 && size.height > 0) queue.trySend(Request(vehicle, view, size))
    }
    Box(modifier.background(Brush.verticalGradient(listOf(Color(0xffdce2e9), Color(0xfff6f7fa), Color(0xffd2dbe4))))
        .onSizeChanged { size = it }
        .pointerInput(vehicle) {
            detectDragGestures { event, drag ->
                event.consume()
                orbit(drag.x / size.width * 5.2f, drag.y / size.height * 3f)
            }
        }.pointerInput(vehicle) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent()
                    if (event.type == PointerEventType.Scroll) {
                        val amount = event.changes.first().scrollDelta.y
                        zoom(exp(-amount * .095f))
                        event.changes.forEach { it.consume() }
                    }
                }
            }
        }, contentAlignment = Alignment.Center) {
        val current = frame?.takeIf { it.source === vehicle }
        if (error != null) {
            Text("${lang.renderingFailed}\n${lang.diagnostic(error.orEmpty())}", color = Color(0xff9b2b23), modifier = Modifier.padding(40.dp))
        } else if (current != null) {
            if (current.view.eye == null && !current.view.surround) GroundShadow(current.source.scene, current.view)
            Image(current.bitmap, current.source.title, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
        } else Text(lang.preparingModel, color = Color(0xff45576a))
    }
}

// A neutral studio floor. Ground contact follows projected wheel positions, not the car's bounding box.
@Composable
private fun GroundShadow(scene: CarScene, view: View) {
    Canvas(Modifier.fillMaxSize()) {
        val sn = sin(view.yaw)
        val cs = cos(view.yaw)
        val el = sin(view.elevation)
        if (el <= 0f) return@Canvas
        val scale = size.height / (2f * max(.425f, .685f * size.height / size.width)) * view.zoom / view.clearance(scene)
        val z = (scene.min.z - scene.center.z) / scene.size
        fun project(x: Float, y: Float): Offset {
            val depth = x * sn + y * cs
            val k = scale / (1 - (depth * cos(view.elevation) + z * el) / 2.25f)
            return center + Offset((y * sn - x * cs) * k, (depth * el - z * cos(view.elevation)) * k)
        }
        fun shadow(c: Offset, radius: Float, opacity: Float) {
            withTransform({ scale(1f, .18f + el * .82f, c) }) {
                drawCircle(Brush.radialGradient(listOf(Color(0xff142032).copy(alpha = opacity), Color.Transparent),
                    c, radius), radius, c)
            }
        }
        for (i in -5..5) shadow(project(0f, i * .074f), .32f * scale, .145f)
        scene.nodes.filter { it.role.isWheel }.forEach {
            val p = (it.pivot - scene.center) * (1f / scene.size)
            shadow(project(p.x, p.y), .10f * scale, .64f)
        }
    }
}
