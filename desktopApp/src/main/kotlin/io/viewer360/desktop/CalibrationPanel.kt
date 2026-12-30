package io.viewer360.desktop

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*
import io.viewer360.renderer.CameraCalibration
import io.viewer360.renderer.TargetPixel
import kotlin.math.*

private val names = listOf(Language::frontCamera, Language::rearCamera, Language::leftCamera, Language::rightCamera)
private val amber = Color(0xffffc660)

// Decode the same Y and VU planes as the preview, including its YUV coefficients.
private fun cameraFrame(index: Int): ImageBitmap {
    val nv21 = CameraCalibration.frame(index)
    val pixels = ByteArray(1280*720*4)
    fun channel(x: Float) = x.roundToInt().coerceIn(0, 255).toByte()
    for (i in 0 until 1280*720) {
        val c = 1280*720 + (i/2560)*1280 + ((i % 1280) and -2)
        val y = (nv21[i].toInt() and 255).toFloat()
        val v = (nv21[c].toInt() and 255) - 127.5f
        val u = (nv21[c+1].toInt() and 255) - 127.5f
        pixels[4*i] = channel(y + 1.13983f*v)
        pixels[4*i+1] = channel(y - .39465f*u - .5806f*v)
        pixels[4*i+2] = channel(y + 2.03211f*u)
        pixels[4*i+3] = -1
    }
    val info = org.jetbrains.skia.ImageInfo(1280, 720, org.jetbrains.skia.ColorType.RGBA_8888,
        org.jetbrains.skia.ColorAlphaType.OPAQUE)
    return org.jetbrains.skia.Image.makeRaster(info, pixels, 1280*4).use { it.toComposeImageBitmap() }
}

@Composable
internal fun CalibrationPanel(setup: CameraSetup, profile: CameraCalibration,
                             changeLanguage: (Language) -> Unit, cancel: () -> Unit,
                             apply: (CameraCalibration?) -> Unit) {
    val lang = LocalLanguage.current
    var camera by remember { mutableIntStateOf(0) }
    var selected by remember { mutableIntStateOf(0) }
    val points = remember { profile.targets.flatten().toMutableStateList() }
    val bitmap = remember(camera) { cameraFrame(camera) }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val index = camera*8 + selected
    val pixel = points[index]
    val opticalCenter = profile.centers[camera]
    fun move(i: Int, x: Int, y: Int) {
        if (busy) return
        points[camera*8 + i] = TargetPixel(x.coerceIn(0,1279), y.coerceIn(0,719))
        error = null
    }
    fun solve(reset: Boolean = false, auto: Boolean = false) {
        val marks = points.chunked(8)
        busy = true
        error = null
        scope.launch {
            try {
                val result = runInterruptible(Dispatchers.IO) {
                    if (reset) { setup.reset(); null } else setup.solve(if (auto) null else marks)
                }
                apply(result)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                error = e.message ?: Language.EN.calibrationFailed
            } finally { busy = false }
        }
    }

    Surface(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures {} }, color = Color(0xff11161e)) {
        Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(lang.calibrate360, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                for ((i, title) in names.withIndex()) Action(title(lang), active = i == camera) {
                    camera = i
                    selected = 0
                }
                Spacer(Modifier.weight(1f))
                LanguageSwitch(changeLanguage)
                Action(lang.cancel, enabled = !busy, click = cancel)
            }
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("8296_1017    /    frame0_$camera.nv21    /    1280 × 720    /    ${lang.pattern1}", color = Muted, fontSize = 13.sp)
                    Box(Modifier.fillMaxWidth().weight(1f).background(Color.Black, Shape), contentAlignment = Alignment.Center) {
                        fun closest(p: Offset, width: Int): Int? {
                            fun distance(j: Int): Float {
                                val m = points[camera*8+j]
                                return (Offset(m.x+.5f,m.y+.5f) * (width/1280f) - p).getDistance()
                            }
                            return (0..7).minBy(::distance).takeIf { distance(it) < 24f }
                        }
                        Canvas(Modifier.aspectRatio(16f/9).testTag("camera-frame")
                            .pointerInput(camera, busy) {
                                detectTapGestures { p -> closest(p, size.width)?.let { selected = it } }
                            }.pointerInput(camera, busy) {
                                var handle: Int? = null
                                var position = Offset.Zero
                                detectDragGestures(onDragStart = { p ->
                                    handle = closest(p, size.width)
                                    handle?.let {
                                        selected = it
                                        val m = points[camera*8+it]
                                        position = Offset(m.x.toFloat(), m.y.toFloat())
                                    }
                                }) { event, drag ->
                                    handle?.let {
                                        event.consume()
                                        position += drag * (1280f / size.width)
                                        move(it, position.x.roundToInt(), position.y.roundToInt())
                                    }
                                }
                            }) {
                            drawImage(bitmap, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()))
                            fun xy(j: Int): Offset {
                                val m = points[camera*8+j]
                                return Offset(m.x+.5f,m.y+.5f) * (size.width/1280f)
                            }
                            for (start in listOf(0,4)) for ((a,b) in listOf(0 to 1,1 to 3,3 to 2,2 to 0))
                                drawLine(Mint, xy(start+a), xy(start+b), 1.3.dp.toPx())
                            for (j in 0..7) {
                                val radius = if (selected == j) 7.dp.toPx() else 4.dp.toPx()
                                drawCircle(Color.Black, radius, xy(j), style = Stroke(3.dp.toPx()))
                                drawCircle(if (selected == j) amber else Mint, radius, xy(j), style = Stroke(1.7.dp.toPx()))
                            }
                        }
                    }
                    Text(lang.moveTargets,
                        fontSize = 14.sp, color = Muted)
                }
                Column(Modifier.width(300.dp).fillMaxHeight().background(Color(0xff1a222e), Shape)
                    .verticalScroll(rememberScrollState()).padding(15.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
                    Text("${lang.point(selected+1)}     ·     ${pixel.x}, ${pixel.y}", fontWeight = FontWeight.SemiBold, color = amber)
                    Canvas(Modifier.fillMaxWidth().aspectRatio(1.6f)) {
                        val scale = size.width/60
                        val origin = center - Offset(pixel.x+.5f, pixel.y+.5f) * scale
                        drawRect(Color.Black)
                        val left = (pixel.x-30).coerceAtLeast(0)
                        val top = (pixel.y-20).coerceAtLeast(0)
                        val width = min(61, 1280-left)
                        val height = min(41, 720-top)
                        val delta = origin + Offset(left.toFloat(),top.toFloat())*scale
                        drawContext.canvas.save()
                        drawContext.canvas.clipRect(0f,0f,size.width,size.height)
                        drawImage(bitmap, srcOffset = IntOffset(left, top), srcSize = IntSize(width,height),
                            dstOffset = IntOffset(delta.x.roundToInt(),delta.y.roundToInt()),
                            dstSize = IntSize((width*scale).roundToInt(),(height*scale).roundToInt()),
                            filterQuality = FilterQuality.None)
                        drawContext.canvas.restore()
                        drawLine(amber, Offset(0f,center.y), Offset(size.width,center.y), 1.dp.toPx())
                        drawLine(amber, Offset(center.x,0f), Offset(center.x,size.height), 1.dp.toPx())
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (j in 0..7) Action("${j+1}", selected == j, Modifier.weight(1f)) { selected = j }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        for ((label,dir) in listOf("←" to (-1 to 0), "↑" to (0 to -1), "↓" to (0 to 1), "→" to (1 to 0)))
                            Action(label, modifier = Modifier.weight(1f), enabled = !busy) {
                                move(selected, pixel.x + dir.first, pixel.y + dir.second)
                            }
                    }
                    Divider(color = Line)
                    Text(lang.activeProfile, fontSize = 13.sp, color = Muted)
                    Text("${lang.opticalCenter}    ${opticalCenter.x}, ${opticalCenter.y} px", fontSize = 15.sp)
                    Text("${lang.estimatedError}    ${"%.3f".format(lang.locale, profile.scores[camera])}", fontSize = 14.sp)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Action(lang.restoreDefaults, enabled = !busy) { solve(reset = true) }
                val status = when {
                    busy -> lang.calibrating
                    !setup.available -> lang.missingSolver
                    else -> lang.calibrationHint
                }
                Text(error?.let(lang::diagnostic) ?: status, fontSize = 13.sp, color = if (error == null) Muted else amber, modifier = Modifier.weight(1f))
                if (busy) CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                Action(lang.autoCalibration, enabled = !busy && setup.available) { solve(auto = true) }
                Action(lang.applyPoints, emphasis = true, enabled = !busy && setup.available) { solve() }
            }
        }
    }
}
