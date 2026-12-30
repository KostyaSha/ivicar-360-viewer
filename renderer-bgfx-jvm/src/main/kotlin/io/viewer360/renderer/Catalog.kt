package io.viewer360.renderer

import io.viewer360.model.Bin360Parser
import java.io.File
import java.nio.file.Files

data class ModelEntry(val file: File, val path: String, val materials: Int? = null) {
    val title get() = file.name
    val isObj get() = file.extension.equals("obj", true)
}

object Catalog {
    val root: File by lazy {
        val external = System.getenv("VIEWER360_ASSETS")?.takeIf { it.isNotBlank() }
        val assets = external?.let(::File) ?: File(System.getProperty("user.home"), ".viewer360/assets")
        assets.absoluteFile.resolve("aw3603D")
    }

    /** Read only the header. Complete geometry is read on demand for the selected file. */
    fun inspect(file: File): ModelEntry {
        if (file.extension.equals("obj", true)) return ModelEntry(file.absoluteFile, file.parentFile?.name.orEmpty())
        val header = file.inputStream().buffered().use { Bin360Parser.inspect(it.readNBytes(256 * 1024)) }
        require(header.materials.isNotEmpty() && header.nodeOrMeshCount != null && header.modelPath.none { it.isISOControl() }) {
            "Invalid 360 model file"
        }
        return ModelEntry(file.absoluteFile, header.modelPath, header.materials.size)
    }

    fun scan(directory: File): List<ModelEntry> {
        if (!directory.isDirectory) return emptyList()
        return directory.walkTopDown().onEnter { !Files.isSymbolicLink(it.toPath()) && it.name != "shaders" }
            .filter { it.isFile && !Files.isSymbolicLink(it.toPath()) &&
                it.extension.lowercase() in listOf("bin", "obj") && !it.name.startsWith(".") }
            .mapNotNull { runCatching { inspect(it) }.getOrNull() }
            .sortedBy { it.title.lowercase() }.toList()
    }

    fun available() = scan(root.resolve("models")) + scan(root.resolve("extra_models"))
}

internal fun asset(name: String): ByteArray = Catalog.root.resolve(name).readBytes()
