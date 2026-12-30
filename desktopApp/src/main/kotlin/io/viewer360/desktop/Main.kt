package io.viewer360.desktop

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.*
import io.viewer360.model.*
import io.viewer360.renderer.*
import java.awt.Dimension
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import kotlin.math.*

private val Panel = Color(0xff171d25)
internal val Control = Color(0xff27303c)
internal val Foreground = Color(0xffedf2f8)
internal val Muted = Color(0xffb7c3d3)
private val Ink = Color(0xff202a36)
internal val Mint = Color(0xff6ae1c2)
internal val Line = Color(0xff333d48)
internal val Shape = RoundedCornerShape(8.dp)
private val labels = linkedMapOf(
    PartRole.FRONT_LEFT_DOOR to Language::frontLeft,
    PartRole.FRONT_RIGHT_DOOR to Language::frontRight,
    PartRole.REAR_LEFT_DOOR to Language::rearLeft,
    PartRole.REAR_RIGHT_DOOR to Language::rearRight,
    PartRole.HOOD to Language::hood,
    PartRole.TRUNK to Language::trunk,
)

fun main(args: Array<String>) = application {
    Window(
        onCloseRequest = ::exitApplication, title = "360 Viewer for IVICAR",
        state = rememberWindowState(width = 1280.dp, height = 840.dp),
    ) {
        window.minimumSize = Dimension(920, 615)
        Viewer(window, args.firstOrNull { it.startsWith("--model=") }?.substringAfter("="))
    }
}

@Composable
internal fun Viewer(owner: Frame?, initialId: String? = null,
                    languageFile: File = viewerStorage().resolve("language.txt"),
                    exportFolder: (() -> File?)? = null) {
    var language by remember(languageFile) { mutableStateOf(Language.read(languageFile)) }
    MaterialTheme(colors = darkColors(
        primary = Mint, onPrimary = Ink, background = Panel, onBackground = Foreground,
        surface = Panel, onSurface = Foreground,
    )) {
        CompositionLocalProvider(LocalLanguage provides language) {
            Surface(Modifier.fillMaxSize()) {
                Workspace(owner, initialId, exportFolder ?: { chooseExportFolder(owner, language) }) {
                    language = it
                    it.save(languageFile)
                }
            }
        }
    }
}

@Composable
private fun Workspace(owner: Frame?, initialId: String?,
                      exportFolder: () -> File?, changeLanguage: (Language) -> Unit) {
    val lang = LocalLanguage.current
    val setup = remember { CameraSetup() }
    val surroundAvailable = remember { CameraCalibration.available }
    var calibration by remember { mutableStateOf<CameraCalibration?>(null) }
    var calibrating by remember { mutableStateOf(false) }
    var autoBalance by remember { mutableStateOf(true) }
    var seamProfile by remember { mutableStateOf(SeamProfile.TEST_8296) }
    var controls by remember { mutableStateOf<Controls?>(null) }
    val estimateTrunk = remember { mutableStateOf(true) }
    var selected by remember { mutableStateOf<File?>(null) }
    var tab by remember { mutableIntStateOf(0) }
    var activeId by remember { mutableStateOf<String?>(null) }
    var hasLogoVariant by remember { mutableStateOf(false) }
    var logo by remember { mutableStateOf(false) }
    var entries by remember { mutableStateOf(emptyList<ModelEntry>()) }
    var status by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<UiMessage?>(null) }
    var pending by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<Job?>(null) }
    val shop = remember { ShopState(scope) }
    fun open(file: File, offer: Offer? = null, withLogo: Boolean = logo) {
        job?.cancel()
        error = null
        pending = offer?.name ?: file.name
        job = scope.launch {
            try {
                val (entry, pkg, next) = withContext(Dispatchers.IO) {
                    if (offer != null || file.name.endsWith(".tar.gz", true)) {
                        val pkg = if (offer != null) shop.service.load(offer) else ModelPackage.read(file)
                        Triple(null, pkg, pkg.vehicle(withLogo))
                    } else {
                        val entry = Catalog.inspect(file)
                        val next = if (entry.isObj) Vehicle(ObjWireMesh.load(file).toScene(file.name), file.name)
                            else Vehicle.load(file)
                        Triple(entry, null, next)
                    }
                }
                if (entry != null) entries = (entries + entry).distinctBy { it.file }
                if (offer != null) shop.local = shop.local + offer.id
                controls = Controls(next, estimateTrunk, controls)
                selected = file.absoluteFile
                activeId = offer?.id
                hasLogoVariant = pkg?.hasLogoVariant == true
                logo = withLogo
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                error = { it.diagnostic(e.message ?: e.toString()) }
            } finally {
                if (isActive) pending = null
            }
        }
    }
    fun openOffer(offer: Offer) = open(shop.service.archive(offer.id), offer)
    fun addFolder() {
        val chooser = folderChooser(lang).apply {
            dialogTitle = lang.chooseModelFolder
        }
        if (chooser.showDialog(owner, lang.selectFolder) != javax.swing.JFileChooser.APPROVE_OPTION) return
        val directory = chooser.selectedFile
        scope.launch {
            val found = withContext(Dispatchers.IO) { Catalog.scan(directory) }
            error = if (found.isEmpty()) Language::emptyFolder else null
            entries = (entries + found).distinctBy { it.file }
        }
    }
    LaunchedEffect(Unit) {
        calibration = withContext(Dispatchers.IO) {
            runCatching { setup.saved()?.also { it.validateProjection() } }.getOrNull()
        }
        entries = withContext(Dispatchers.IO) { Catalog.available() }
        val first = entries.firstOrNull()
        shop.initialize()
        val initial = shop.index?.offers?.find { it.id == initialId && it.id in shop.local }
        val local = initialId?.let { File(it) }?.takeIf { it.isFile &&
            (it.name.endsWith(".tar.gz", true) || it.extension.lowercase() in listOf("bin", "obj")) }
        if (local != null) {
            open(local)
        } else if (initial != null) {
            tab = 2
            openOffer(initial)
        } else if (first != null) open(first.file) else tab = 1
    }
    val state = controls
    fun selectLanguage(next: Language) {
        if (lang == next) return
        try {
            changeLanguage(next)
            if (error == Language::languageSaveError) error = null
        } catch (_: java.io.IOException) {
            error = Language::languageSaveError
        }
    }
    Column(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val surround = state?.camera?.surround == true
            // Reserve enough room for both languages, even with every 360° control visible.
            val compact = surround && maxWidth < (if (hasLogoVariant) 1180.dp else 1080.dp)
            val dense = compact && hasLogoVariant && maxWidth < 990.dp
            Row(Modifier.fillMaxWidth().height(68.dp).padding(horizontal = if (dense) 10.dp else 22.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (dense) 4.dp else 8.dp)) {
                Logo()
                if (!compact) {
                    Text("360", fontSize = 19.sp, fontWeight = FontWeight.Bold)
                    Text("Viewer", fontSize = 17.sp, color = Muted)
                    Spacer(Modifier.width(6.dp))
                }
                Action(lang.surround, active = surround, enabled = state != null) {
                    if (!surroundAvailable) error = Language::cameraAssetsHint
                    else if (state != null) state.camera = if (state.camera.surround) View() else View.panorama()
                }
                if (surround) {
                    Action(lang.calibration, marked = calibration != null) { calibrating = true }
                    SeamSelector(seamProfile) { seamProfile = it }
                    Action(lang.autoBalance, active = autoBalance) { autoBalance = !autoBalance }
                }
                Spacer(Modifier.weight(1f))
                if (hasLogoVariant) {
                    Action(lang.logo, active = logo, enabled = pending == null) {
                        selected?.let { file -> open(file, shop.index?.offers?.find { it.id == activeId }, !logo) }
                    }
                }
                if (!calibrating) LanguageSwitch(::selectLanguage)
                ExportAction(state?.preview, entries, shop.service,
                    pending == null && (state != null || entries.isNotEmpty() || shop.local.isNotEmpty()), exportFolder) { open(it) }
                Action(lang.openFile, emphasis = true) {
                    val dialog = FileDialog(owner, lang.openModel, FileDialog.LOAD)
                    dialog.setFilenameFilter { _, n -> n.endsWith(".tar.gz", true) || n.substringAfterLast('.').lowercase() in listOf("bin", "obj") }
                    dialog.isVisible = true
                    val file = dialog.files.firstOrNull()
                    dialog.dispose()
                    file?.let { open(it) }
                }
            }
        }
        error?.let { msg ->
            Row(Modifier.fillMaxWidth().background(Color(0xff5d3034)).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(msg(lang), modifier = Modifier.weight(1f))
                Action(lang.close) { error = null }
            }
        }
        val car = state?.car
        Row(Modifier.weight(1f).fillMaxWidth()) {
            Box(Modifier.weight(1f).fillMaxHeight()) {
                if (car != null) {
                    val animated = state.animatedView()
                    val pose = if (animated.surround) animated.copy(calibration = calibration, seamProfile = seamProfile, autoBalance = autoBalance) else animated
                    Preview(car, pose, Modifier.fillMaxSize().testTag("viewport"),
                        onOrbit = { dx, dy ->
                            val current = state.camera
                            state.camera = current.copy(yaw = current.yaw + dx,
                                elevation = (current.elevation + dy).coerceIn(if (current.surround) .34f else -.25f, 1.565f))
                        },
                        onZoom = { factor ->
                            val current = state.camera
                            state.camera = current.copy(zoom = (current.zoom * factor).coerceIn(if (current.surround) .78f else .5f, 2.8f))
                        }, onStatus = { status = it })
                    if (pose.eye == null) Row(Modifier.fillMaxWidth().padding(18.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween) {
                        val badge = if (pose.surround) Modifier.background(Panel.copy(alpha = .88f), Shape)
                            .padding(horizontal = 12.dp, vertical = 7.dp) else Modifier
                        Column(Modifier.weight(1f, fill = false).then(badge)) {
                            Text(car.title, color = if (pose.surround) Foreground else Ink, fontSize = if (pose.surround) 17.sp else 25.sp, fontWeight = FontWeight.SemiBold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(if (pose.surround) "360  ·  ${lang.fourCameras}  ·  1280 × 720" else car.scene.name,
                                color = if (pose.surround) Mint else Color(0xff526379), fontSize = 13.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (car.scene.meshes.any { it.surface.paint }) PaintChips(state)
                    }
                    val cabinViews = state.views.cabin
                    if (state.inCabin) {
                        Row(Modifier.align(Alignment.TopCenter).padding(top = 12.dp)
                            .background(Panel, RoundedCornerShape(12.dp)).padding(5.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            for ((label, view) in cabinViews) {
                                Action(label(lang), active = pose.eye == view.eye) { state.camera = view }
                            }
                        }
                    }
                    CameraBar(state, Modifier.align(Alignment.BottomCenter).padding(18.dp))
                } else Column(Modifier.align(Alignment.Center).padding(28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Logo()
                    Text(lang.openPrompt, color = Foreground, fontWeight = FontWeight.SemiBold)
                    Text(lang.emptyHint, color = Muted, fontSize = 14.sp)
                    Action(lang.browse, emphasis = true) { tab = 2 }
                }
            }
            Column(Modifier.width(354.dp).fillMaxHeight()) {
                TabRow(tab, backgroundColor = Panel, contentColor = Mint) {
                    listOf(lang.parts, "${lang.models} (${entries.size})", lang.catalog).forEachIndexed { index, title ->
                        Tab(tab == index, onClick = { tab = index }, enabled = index != 0 || state != null,
                            unselectedContentColor = Muted) {
                            Text(title, fontSize = 13.sp, maxLines = 1, modifier = Modifier.padding(vertical = 16.dp))
                        }
                    }
                }
                when (tab) {
                    2 -> ShopPane(shop, activeId, ::openOffer)
                    1 -> ModelLibrary(entries, selected, ::addFolder) { open(it) }
                    else -> if (state != null) Inspector(state, Modifier.fillMaxSize())
                }
            }
        }
        Row(Modifier.fillMaxWidth().background(Color(0xff10151c)).height(34.dp).padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(7.dp).background(Mint, CircleShape))
            Spacer(Modifier.width(9.dp))
            Text(pending?.let(lang::loading) ?: status ?: if (car == null) lang.ready else lang.starting, fontSize = 12.sp,
                color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (car != null) Text("${lang.meshes}  ${car.scene.meshes.size}     •     " +
                "${lang.vertices}  ${car.scene.vertexCount}     •     ${lang.triangles}  ${car.scene.triangleCount}",
                fontSize = 12.sp, color = Muted)
        }
    }
    if (calibrating) CalibrationPanel(setup, calibration ?: CameraCalibration.original,
        changeLanguage = ::selectLanguage, cancel = { calibrating = false },
        apply = { calibration = it; calibrating = false })
}

@Composable
internal fun LanguageSwitch(change: (Language) -> Unit) {
    val current = LocalLanguage.current
    Row(Modifier.height(37.dp).clip(Shape).background(Color(0xff10151c))
        .border(1.dp, Line, Shape).padding(3.dp).selectableGroup()) {
        for (language in Language.entries) {
            val selected = language == current
            Box(Modifier.fillMaxHeight().width(38.dp).clip(RoundedCornerShape(6.dp))
                .background(if (selected) Color(0xff1d4745) else Color.Transparent)
                .selectable(selected, role = Role.RadioButton) { change(language) }
                .semantics { contentDescription = language.nativeName },
                contentAlignment = Alignment.Center) {
                Text(language.name, color = if (selected) Mint else Muted, fontSize = 13.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
            }
        }
    }
}

@Composable
private fun SeamSelector(selected: SeamProfile, select: (SeamProfile) -> Unit) {
    val lang = LocalLanguage.current
    var open by remember { mutableStateOf(false) }
    Box {
        Action(if (selected == SeamProfile.TEST_8296) lang.seams8296 else lang.seams360) { open = true }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            Text(lang.leftSeams, color = Muted, fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
            for ((profile, title) in listOf(SeamProfile.TEST_8296 to "${lang.frames8296}  ·  5–16° / 9–11°",
                    SeamProfile.DEFAULT_360 to "360  ·  30–75° / 5–35°")) {
                DropdownMenuItem(onClick = { select(profile); open = false }) {
                    Text(title, color = if (selected == profile) Mint else Foreground)
                }
            }
        }
    }
}

@Composable
private fun ModelLibrary(entries: List<ModelEntry>, selected: File?, addFolder: () -> Unit, open: (File) -> Unit) {
    val lang = LocalLanguage.current
    var query by remember { mutableStateOf("") }
    val visible = remember(entries, query) {
        val term = query.trim()
        entries.filter { it.title.contains(term, true) || it.path.contains(term, true) }
    }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(query, { query = it }, singleLine = true,
            modifier = Modifier.fillMaxWidth(), placeholder = { Text(lang.searchFiles, color = Muted) },
            shape = Shape, colors = TextFieldDefaults.outlinedTextFieldColors(
                textColor = Foreground, unfocusedBorderColor = Color(0xff667588)))
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (visible.isEmpty()) item { Text(if (entries.isEmpty()) lang.noLocal else lang.noModels, color = Muted) }
            items(visible, key = { it.file.path }) { entry ->
                val active = selected == entry.file
                Column(Modifier.fillMaxWidth().clip(Shape).background(if (active) Color(0xff1d403e) else Control)
                    .border(1.dp, if (active) Mint else Line, Shape)
                    .semantics { this.selected = active }
                    .clickable(role = Role.Button) { open(entry.file) }.padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(entry.title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (active) Text(lang.active, fontSize = 12.sp, color = Mint)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(entry.path, color = Muted, fontSize = 13.sp,
                            modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (entry.materials != null) Text("${lang.materials}  ${entry.materials}", color = Muted, fontSize = 12.sp)
                    }
                }
            }
        }
        Action(lang.addFolder, modifier = Modifier.fillMaxWidth(), click = addFolder)
    }
}

private class Controls(val preview: Vehicle, estimate: MutableState<Boolean>, previous: Controls?) {
    val canEstimate = preview.scene.withoutTrunkEstimate != null
    var estimateTrunk by estimate
        private set
    val car get() = if (estimateTrunk) preview else preview.withoutTrunkEstimate ?: preview
    val scene get() = car.scene
    private val allNodes = preview.scene.nodes.filter { it.role.canOpen }.associateBy { it.role }
    private val fixedLid = allNodes - PartRole.TRUNK
    val nodes get() = if (canEstimate && !estimateTrunk) fixedLid else allNodes
    private val controller = ModelController(preview.scene.nodes)
    val amounts = mutableStateMapOf<PartRole, Float>()
    var selected by mutableStateOf(labels.keys.firstOrNull { it in nodes })
    var camera by mutableStateOf(View())
    val views = Viewpoints(scene)
    val hasEngineBay = PartRole.HOOD in allNodes
    val viewingEngine get() = hasEngineBay && camera.eye == views.engineBay.eye
    val inCabin get() = camera.eye != null && !viewingEngine
    var paint by mutableStateOf<Vec3?>(null)
    var lights by mutableStateOf(emptySet<Lamp>())
    var steer by mutableStateOf(0f)
    var roll by mutableStateOf(0f)
    var dragging by mutableStateOf(false)

    init {
        if (previous?.camera?.surround == true) camera = previous.camera
    }

    fun useEstimate(enabled: Boolean) {
        if (enabled == estimateTrunk) return
        estimateTrunk = enabled
        amounts.remove(PartRole.TRUNK)
        if (selected == PartRole.TRUNK && !enabled) {
            selected = labels.keys.firstOrNull { it in nodes }
            dragging = false
        }
    }

    fun all(open: Boolean, doorsOnly: Boolean = false) {
        for (role in nodes.keys) if (!doorsOnly || role.isDoor) amounts[role] = if (open) 1f else 0f
    }

    fun showEngineBay() {
        selected = PartRole.HOOD
        amounts[PartRole.HOOD] = 1f
        camera = views.engineBay
    }

    fun reset() {
        amounts.clear()
        lights = emptySet()
        steer = 0f
        roll = 0f
        paint = null
        camera = View()
    }

    @Composable fun animatedView(): View {
        var blink by remember(this) { mutableStateOf(true) }
        val blinking = Lamp.LEFT in lights || Lamp.RIGHT in lights
        LaunchedEffect(this, blinking) {
            blink = true
            while (blinking) {
                delay(450)
                blink = !blink
            }
        }
        val poses = mutableMapOf<PartRole, PartPose>()
        for ((role, node) in nodes) key(this, role) {
            val target = amounts[role] ?: 0f
            val timing: FiniteAnimationSpec<Float> = when {
                dragging && selected == role -> snap<Float>()
                role == PartRole.TRUNK -> {
                    // AVM3D advances at a constant rate, including on a mid-motion reversal.
                    val ms = remember(target) { (1500 * abs(target - controller.openAmount(node.id))).roundToInt() }
                    tween(ms, easing = LinearEasing)
                }
                else -> tween(360, easing = FastOutSlowInEasing)
            }
            val amount by animateFloatAsState(target, timing)
            controller.setOpenAmount(node.id, amount)
            poses[role] = controller.pose(node)
        }
        return camera.copy(poses = poses, paint = paint, steering = steer, roll = roll,
            lights = if (blink) lights else lights - Lamp.LEFT - Lamp.RIGHT)
    }
}

@Composable
private fun Inspector(state: Controls, modifier: Modifier) = with(state) {
    val lang = LocalLanguage.current
    Column(modifier.verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(lang.bodyPanels, style = MaterialTheme.typography.h6, modifier = Modifier.weight(1f))
            Text(lang.reset, color = Mint, fontSize = 13.sp,
                modifier = Modifier.clickable(role = Role.Button) { reset() }.padding(5.dp))
        }
        for (pair in labels.keys.chunked(2)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (role in pair) {
                    val amount = amounts[role] ?: 0f
                    Action(labels.getValue(role)(lang), amount > 0f, Modifier.weight(1f), enabled = role in nodes,
                        marked = selected == role) {
                        selected = role
                        amounts[role] = if (amount > 0f) 0f else 1f
                    }
                }
            }
        }
        if (hasEngineBay) {
            Action(lang.engineBay, active = viewingEngine, modifier = Modifier.fillMaxWidth()) {
                if (viewingEngine && amounts[PartRole.HOOD] == 1f) camera = View() else showEngineBay()
            }
        }
        val doors = nodes.keys.filter { it.isDoor }
        val opened = doors.isNotEmpty() && doors.all { amounts[it] == 1f }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Action(if (opened) lang.closeDoors else lang.openDoors, modifier = Modifier.weight(1f),
                enabled = doors.isNotEmpty(), emphasis = true) { all(!opened, true) }
            Action(lang.closeAll, modifier = Modifier.weight(1f), enabled = nodes.isNotEmpty()) { all(false) }
        }
        selected?.let { role ->
            val amount = amounts[role] ?: 0f
            val label = labels.getValue(role)(lang) + if (nodes[role]?.travel != null) " · ${lang.sliding}" else ""
            Range(label, amount, 0f..1f, "${(amount * 100).roundToInt()} %", finished = { dragging = false }) {
                dragging = true
                amounts[role] = it
            }
        }
        if (canEstimate) {
            Text(lang.trunkHinge, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Action(lang.fromGeometry, estimateTrunk, Modifier.weight(1f)) { useEstimate(true) }
                Action(lang.matchApk, !estimateTrunk, Modifier.weight(1f)) { useEstimate(false) }
            }
            Text(if (estimateTrunk) lang.estimatedHinge
                 else lang.inactiveHinge,
                color = Muted, fontSize = 12.sp)
        } else if (PartRole.TRUNK !in nodes) {
            Text(lang.noTrunk, color = Muted, fontSize = 12.sp)
        } else if (scene.meshes.any { it.role == PartRole.TRUNK && it.componentCode != null }) {
            Text(lang.binHinge, color = Muted, fontSize = 12.sp)
        }
        Section(lang.lights)
        val ids = scene.lamps
        @Composable fun RowScope.light(title: String, lamp: Lamp) {
            Action(title, lamp in lights, Modifier.weight(1f), enabled = lamp in ids) {
                lights = if (lamp in lights) lights - lamp else lights + lamp
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            light(lang.headlights, Lamp.HEAD)
            light(lang.brakeLights, Lamp.BRAKE)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            light(lang.left, Lamp.LEFT)
            val both = setOf(Lamp.LEFT, Lamp.RIGHT)
            val active = lights.containsAll(both)
            Action(lang.hazards, active, Modifier.weight(1f), enabled = ids.containsAll(both)) {
                lights = if (active) lights - both else lights + both
            }
            light(lang.right, Lamp.RIGHT)
        }
        if (scene.nodes.any { it.role.isWheel }) {
            Section(lang.wheels)
            Range(lang.steeringAngle, steer, -35f..35f, "${steer.roundToInt()}°") { steer = it }
            Range(lang.rotation, roll, 0f..360f, "${roll.roundToInt()}°") { roll = it }
        }
        Section(lang.partsAndMaterials)
        scene.nodes.forEach { node ->
            var expand by remember(node) { mutableStateOf(false) }
            val parts = scene.meshes.filter { it.role == node.role }
            val label = labels[node.role]?.invoke(lang) ?: when (node.role) {
                PartRole.FRONT_LEFT_WHEEL -> lang.frontLeftWheel
                PartRole.FRONT_RIGHT_WHEEL -> lang.frontRightWheel
                PartRole.REAR_LEFT_WHEEL -> lang.rearLeftWheel
                PartRole.REAR_RIGHT_WHEEL -> lang.rearRightWheel
                else -> lang.body
            }
            Row(Modifier.fillMaxWidth().clickable {
                expand = !expand
                if (node.role.canOpen) selected = node.role
            }.padding(vertical = 3.dp)) {
                Text((if (expand) "−   " else "+   ") + label, modifier = Modifier.weight(1f), fontSize = 13.sp)
                Text("${parts.size}", color = Muted, fontSize = 13.sp)
            }
            if (expand) Text(parts.joinToString("\n") {
                val code = it.componentCode?.let { value -> " · ${lang.componentCode} $value" }.orEmpty()
                "#${it.mesh.bindingIndex}$code   ${it.name}   ·   ${it.mesh.indices.size / 3} △"
            },
                color = Muted, fontSize = 12.sp, modifier = Modifier.padding(start = 16.dp))
        }
    }
}

@Composable
private fun Section(title: String) {
    Spacer(Modifier.height(2.dp))
    Divider(color = Line)
    Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(vertical = 3.dp))
}

@Composable
private fun Range(title: String, value: Float, bounds: ClosedFloatingPointRange<Float>, display: String,
                  finished: (() -> Unit)? = null, change: (Float) -> Unit) {
    Column {
        Row(modifier = Modifier.fillMaxWidth().padding(top = 5.dp)) {
            Text(title, color = Muted, fontSize = 13.sp, modifier = Modifier.weight(1f))
            Text(display, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        }
        Slider(value, change, valueRange = bounds, onValueChangeFinished = finished,
            modifier = Modifier.height(32.dp).semantics { contentDescription = title },
            colors = SliderDefaults.colors(inactiveTrackColor = Line))
    }
}

@Composable
private fun CameraBar(state: Controls, modifier: Modifier) {
    val lang = LocalLanguage.current
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (state.camera.eye == null && !state.camera.surround) Text(lang.mouseHint, fontSize = 12.sp, color = Color(0xff465260))
        Row(Modifier.background(Panel, RoundedCornerShape(12.dp)).padding(5.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            val camera = state.camera
            val exterior = if (camera.eye == null) camera else View()
            fun angle(studio: Float) = if (exterior.surround) .53f else studio
            Action(lang.front) { state.camera = exterior.copy(yaw = 0f, elevation = angle(.13f)) }
            Action(lang.side) { state.camera = exterior.copy(yaw = -PI.toFloat()/2, elevation = angle(.025f)) }
            Action(lang.rear) { state.camera = exterior.copy(yaw = PI.toFloat(), elevation = angle(.14f)) }
            Action(lang.top) { state.camera = exterior.copy(yaw = PI.toFloat(), elevation = 1.565f) }
            Action(lang.interior, active = state.inCabin) { state.camera = state.views.cabin.first().second }
            Action("3D") { state.camera = View() }
            Action("−") { state.camera = camera.copy(zoom = max(if (camera.surround) .78f else .5f, camera.zoom - .1f)) }
            Text("${(camera.zoom*100).roundToInt()}%", fontSize = 13.sp, modifier = Modifier.padding(horizontal = 4.dp))
            Action("+") { state.camera = camera.copy(zoom = min(2.8f, camera.zoom + .1f)) }
        }
    }
}

@Composable
private fun PaintChips(state: Controls) {
    val lang = LocalLanguage.current
    val paints = listOf(lang.silver to Color(0xffe6ebf0), lang.graphite to Color(0xff343e51),
        lang.blue to Color(0xff26549b), lang.red to Color(0xffb52c3b))
    Row(Modifier.background(Color.White.copy(alpha = .8f), Shape).padding(8.dp),
        horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(lang.original, color = if (state.paint == null) Ink else Color(0xff47586b), fontSize = 12.sp,
            modifier = Modifier.clickable(role = Role.Button) { state.paint = null })
        for ((name, color) in paints) {
            val paint = Vec3(color.red.pow(2.2f), color.green.pow(2.2f), color.blue.pow(2.2f))
            Box(Modifier.size(22.dp).clip(CircleShape)
                .border(if (state.paint == paint) 2.dp else 1.dp, if (state.paint == paint) Ink else Color(0x29344156), CircleShape)
                .clickable(role = Role.Button) { state.paint = paint }.semantics { contentDescription = name }
                .padding(if (state.paint == paint) 4.dp else 1.dp).background(color, CircleShape))
        }
    }
}

@Composable
internal fun Action(text: String, active: Boolean = false, modifier: Modifier = Modifier,
                   enabled: Boolean = true, emphasis: Boolean = false, marked: Boolean = false, click: () -> Unit) {
    val fill = when {
        !enabled -> Control.copy(alpha = .48f)
        emphasis -> Mint
        active -> Color(0xff1d4745)
        else -> Control
    }
    val fg = when {
        !enabled -> Color(0xff909eaf)
        emphasis -> Ink
        active -> Mint
        else -> Foreground
    }
    Box(modifier.height(37.dp).clip(Shape).background(fill)
        .border(1.dp, if (marked || active) Mint.copy(alpha = .72f) else Color.Transparent, Shape)
        .semantics { selected = active }.clickable(enabled, role = Role.Button, onClick = click)
        .padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
        Text(text, color = fg, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
private fun Logo() {
    Canvas(Modifier.size(30.dp)) {
        fun point(x: Float, y: Float) = Offset(size.width * x, size.height * y)
        val a = point(.5f,.04f)
        val b = point(.91f,.27f)
        val c = point(.91f,.73f)
        val d = point(.5f,.96f)
        val e = point(.09f,.73f)
        val f = point(.09f,.27f)
        listOf(a,b,c,d,e,f,a).zipWithNext { p,q -> drawLine(Mint, p, q, 2.dp.toPx()) }
        for (p in listOf(b, d, f)) drawLine(Mint, center, p, 2.dp.toPx())
    }
}
