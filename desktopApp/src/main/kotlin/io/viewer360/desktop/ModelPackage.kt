package io.viewer360.desktop

import com.google.gson.JsonParser
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import io.viewer360.renderer.Vehicle
import java.io.File
import java.security.MessageDigest
import java.util.HexFormat
import java.util.zip.GZIPInputStream

/** Read an IVICAR package in memory. Archive paths are never used as filesystem paths. */
internal class ModelPackage private constructor(
    private val files: Map<String, ByteArray>,
    private val standard: String,
    private val branded: String,
) {
    val hasLogoVariant get() = standard != branded

    fun vehicle(logo: Boolean): Vehicle {
        val name = if (logo) branded else standard
        return Vehicle.fromBin(files.getValue(name), name, images = files.filterKeys { !it.endsWith(".bin", true) })
    }

    companion object {
        fun read(file: File): ModelPackage {
            require(file.length() in 1L..64L*1024*1024) { "Invalid package size" }
            return parse(file.readBytes())
        }

        fun parse(bytes: ByteArray): ModelPackage {
            val files = mutableMapOf<String, ByteArray>()
            TarArchiveInputStream(GZIPInputStream(bytes.inputStream())).use { tar ->
                var size = 0L
                var count = 0
                while (true) {
                    val entry = tar.nextEntry ?: break
                    val path = entry.name.replace('\\', '/')
                    if (++count > 1024 || path.startsWith('/') || ".." in path.split('/') ||
                        entry.isSymbolicLink || entry.isLink || entry.isSparse)
                        throw ShopError("Invalid package entry")
                    if (entry.isDirectory) continue
                    if (!entry.isFile || entry.size !in 0L..64L*1024*1024)
                        throw ShopError("Invalid file in package")
                    size += entry.size
                    if (size > 192L*1024*1024) throw ShopError("The package is too large.")
                    val name = path.substringAfterLast('/')
                    if (name.startsWith('.') || "__MACOSX/" in path) continue
                    val content = tar.readNBytes(entry.size.toInt())
                    if (content.size.toLong() != entry.size) throw ShopError("Incomplete model file")
                    files[name] = content
                }
            }
            val manifest = files["info.json"] ?: throw ShopError("The archive is missing info.json.")
            val info = JsonParser.parseString(manifest.decodeToString()).asJsonObject
            fun variant(key: String, checksum: String): String? {
                val name = info.get(key)?.takeIf { it.isJsonPrimitive }?.asString?.substringAfterLast('/')
                    ?.takeIf { it.endsWith(".bin", true) } ?: return null
                val bin = files[name] ?: throw ShopError("The archive is missing $name.")
                val expected = info.get(checksum)?.takeIf { it.isJsonPrimitive }?.asString
                if (!expected.isNullOrBlank()) {
                    val actual = HexFormat.of().formatHex(MessageDigest.getInstance("MD5").digest(bin))
                    if (!actual.equals(expected.trim(), true)) throw ShopError("Checksum mismatch for $name")
                }
                return name
            }
            val logo = variant("file_name", "logo_md5")
            val standard = variant("no_logo_file_name", "no_logo_md5") ?: logo
                ?: throw ShopError("No BIN model specified in info.json.")
            return ModelPackage(files, standard, logo ?: standard)
        }
    }
}
