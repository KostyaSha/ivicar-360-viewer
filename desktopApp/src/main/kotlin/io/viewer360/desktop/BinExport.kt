package io.viewer360.desktop

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import io.viewer360.model.*
import io.viewer360.renderer.ModelEntry
import io.viewer360.renderer.Vehicle
import java.io.File
import java.nio.file.*

internal data class SavedBin(
    val file: File, val hinge: Vec3, val splits: Int, val attachments: Int,
    val addedAxis: Boolean, val missing: List<String>,
)

internal data class ExportReport(val directory: File, val saved: Int, val skipped: Int, val errors: Int, val incomplete: Int)

private fun String.safeName(): String {
    val name = substringAfterLast('/').substringAfterLast('\\')
    require(name.isNotBlank() && !name.startsWith('.') && name.none { it.isISOControl() || it == ':' }) {
        "The model contains an invalid file name."
    }
    return name
}

// Never reuse a previous export or modify a source directory.
private fun newFolder(parent: File, base: String): File {
    var attempt = 1
    while (true) {
        val dir = parent.resolve(if (attempt == 1) base else "$base-$attempt")
        try {
            return Files.createDirectory(dir.toPath()).toFile()
        } catch (_: FileAlreadyExistsException) {
            attempt++
        }
    }
}

private fun File.saveNew(bytes: ByteArray) {
    val tmp = Files.createTempFile(parentFile.toPath(), ".export-", ".tmp")
    try {
        Files.write(tmp, bytes)
        Files.move(tmp, toPath())
    } finally {
        Files.deleteIfExists(tmp)
    }
}

/** Both variants share the texture directory. Publish each BIN only after checking its native scene. */
internal fun Vehicle.exportBin(parent: File, subfolder: String? = null): SavedBin? {
    val source = requireNotNull(bin) { "Export requires the original BIN." }
    val repair = source.repairTrunk() ?: return null
    val bytes = Bin360Writer.write(repair.model)
    val decoded = Bin360Parser.parseModel(bytes)
    val lid = decoded.toScene(estimateTrunk = false).nodes.singleOrNull { it.role == PartRole.TRUNK }
    check(lid?.pivot == repair.hinge && decoded.meshes.size == repair.model.meshes.size) {
        "Could not verify the hinge and geometry in the exported BIN."
    }

    val name = title.safeName()
    require(name.endsWith(".bin", true))
    val dir = if (subfolder == null) newFolder(parent, name.dropLast(4) + "_fixed")
        else parent.resolve(subfolder.safeName()).apply {
            check(mkdir() || isDirectory && !Files.isSymbolicLink(toPath()))
        }
    val file = dir.resolve(name)
    check(!Files.exists(file.toPath(), LinkOption.NOFOLLOW_LINKS)) { "File $name already exists." }
    val imagesDir = dir.resolve(source.header.modelPath.safeName())
    val missing = mutableListOf<String>()
    val extensions = setOf("png", "jpg", "jpeg", "bmp", "webp", "tga")
    val names = source.header.materials.flatMap { it.textures }.map { it.fileName }
        .filter { it.isNotBlank() }.toMutableSet()
    names.addAll(packagedFiles.filter { it.substringAfterLast('.').lowercase() in extensions })
    for (texture in names) {
        val image = imagesDir.resolve(texture.safeName())
        val data = if (image.extension.lowercase() in extensions)
            textureBytes(texture) else null
        if (data == null) {
            missing += image.name
            continue
        }
        check(imagesDir.mkdir() || imagesDir.isDirectory && !Files.isSymbolicLink(imagesDir.toPath()))
        if (Files.exists(image.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            check(!Files.isSymbolicLink(image.toPath()) && image.readBytes().contentEquals(data)) {
                "Conflicting textures named ${image.name}"
            }
        } else image.saveNew(data)
    }
    file.saveNew(bytes)
    return SavedBin(file, repair.hinge, repair.splits, repair.attachments, repair.addedAxis, missing)
}

/** Process one package at a time, including both logo variants. No catalog or network requests. */
internal suspend fun exportLibrary(
    parent: File, service: Ivicar, entries: List<ModelEntry>,
    lang: Language = Language.EN,
    progress: suspend (Int, Int, String) -> Boolean = { _, _, _ -> true },
): ExportReport {
    val ids = service.localIds().sorted()
    val local = entries.filterNot { it.isObj }.distinctBy { it.file.absolutePath }
    require(local.isNotEmpty() || ids.isNotEmpty()) { "The library has no local BIN files." }
    val dir = newFolder(parent, "360-BIN")
    var saved = 0
    var skipped = 0
    var errors = 0
    var incomplete = 0
    val total = ids.size + local.size
    dir.resolve("report.tsv").bufferedWriter().use { out ->
        fun row(vararg fields: Any) {
            out.write(fields.joinToString("\t") { it.toString().replace(Regex("[\\t\\r\\n]"), " ") })
            out.newLine()
            out.flush()
        }
        row(lang.source, "BIN", lang.status, "X", "Y", "Z", lang.meshesSplit, lang.partsAttached, lang.note)
        fun attempt(id: String, label: String, block: () -> Unit) {
            try {
                block()
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                errors++
                row(id, label, lang.error, "", "", "", "", "", lang.diagnostic(e.message ?: e.toString()))
            }
        }
        fun save(id: String, vehicle: Vehicle) {
            val result = vehicle.exportBin(dir, id)
            if (result == null) {
                skipped++
                row(id, vehicle.title, lang.skipped, "", "", "", "", "", lang.noLid)
            } else {
                saved++
                if (result.missing.isNotEmpty()) incomplete++
                val v = result.hinge
                row(id, vehicle.title, if (result.addedAxis) lang.newAxis else lang.originalAxis, v.x, v.y, v.z,
                    result.splits, result.attachments, result.missing.joinToString(prefix = if (result.missing.isEmpty()) "" else "${lang.missingTextures} · "))
            }
        }
        for ((i, entry) in local.withIndex()) {
            currentCoroutineContext().ensureActive()
            if (!progress(i + 1, total, entry.title)) return ExportReport(dir, saved, skipped, errors, incomplete)
            val id = "local-${i + 1}"
            attempt(id, entry.title) { save(id, Vehicle.load(entry.file)) }
        }
        for ((i, id) in ids.withIndex()) {
            currentCoroutineContext().ensureActive()
            if (!progress(local.size + i + 1, total, id)) break
            attempt(id, lang.archive) {
                val pkg = ModelPackage.read(service.archive(id))
                attempt(id, lang.withoutLogo) { save(id, pkg.vehicle(false)) }
                if (pkg.hasLogoVariant) attempt(id, lang.withLogo) { save(id, pkg.vehicle(true)) }
            }
        }
    }
    return ExportReport(dir, saved, skipped, errors, incomplete)
}
