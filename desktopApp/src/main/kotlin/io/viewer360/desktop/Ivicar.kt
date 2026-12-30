package io.viewer360.desktop

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File
import java.io.IOException
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption.*
import javax.net.ssl.HttpsURLConnection

private const val API = "https://iov.ivicar.cn/mall"
private const val PUBLIC_INDEX = "https://altair571.github.io/list.json"
private const val MODELS = "https://ivicar-mall.oss-cn-beijing.aliyuncs.com/model"
private const val MB = 1024 * 1024
private val numericId = Regex("[0-9]{1,18}")

internal data class Offer(val id: String, val name: String, val chinese: String, val section: String) {
    private val keywords = "$id $name $chinese $section".lowercase()
    fun matches(query: String) = query.lowercase().split(' ').all { it in keywords }
}

private fun JsonObject.text(key: String) = get(key)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty().trim()
private fun JsonObject.id(key: String) = text(key).also { require(numericId.matches(it)) { "Invalid IVICAR ID" } }

internal class ShopIndex(groups: JsonArray) {
    val offers = groups.flatMap { group ->
        val brand = group.asJsonObject
        val section = brand.text("classifyNameEn").ifBlank { brand.text("classifyName") }
        brand.getAsJsonArray("models").map {
            val m = it.asJsonObject
            val name = m.text("goodsNameEn").ifBlank { m.text("goodsName") }
            require(name.isNotEmpty())
            Offer(m.id("goodsId"), name, m.text("goodsName"), section)
        }
    }.distinctBy { it.id }
    val sections = offers.map { it.section }.distinct().sortedBy { it.lowercase() }
    init { require(offers.isNotEmpty()) { "The IVICAR catalog is empty." } }
}

internal fun viewerStorage(): File {
    System.getProperty("viewer360.storage")?.let { return File(it) }
    val home = File(System.getProperty("user.home"))
    return if (System.getProperty("os.name").startsWith("Mac"))
        home.resolve("Library/Application Support/360 Viewer") else home.resolve(".viewer360")
}

internal fun File.replaceWith(bytes: ByteArray) {
    parentFile.mkdirs()
    val tmp = Files.createTempFile(parentFile.toPath(), "ivicar-", ".tmp")
    try {
        Files.write(tmp, bytes)
        Files.move(tmp, toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
    } finally { Files.deleteIfExists(tmp) }
}

internal class ShopError(message: String) : IOException(message)

private fun getHttps(url: String, limit: Int): ByteArray {
    val conn = URI(url).toURL().openConnection() as HttpsURLConnection
    try {
        conn.instanceFollowRedirects = false
        conn.connectTimeout = 10000
        conn.readTimeout = 30000
        conn.useCaches = false
        conn.setRequestProperty("English", "true")
        val code = conn.responseCode
        if (code != 200) throw ShopError("The server returned HTTP $code.")
        if (conn.contentLengthLong > limit) throw ShopError("The IVICAR file is too large.")
        return conn.inputStream.use { it.readNBytes(limit + 1) }.also {
            if (it.size > limit) throw ShopError("The IVICAR file is too large.")
        }
    } finally { conn.disconnect() }
}

internal class Ivicar(
    storage: File = viewerStorage(),
    val library: File = storage.resolve("models"),
    private val get: (String, Int) -> ByteArray = ::getHttps,
) {
    private val cache = storage.resolve("catalog.json")

    val cached get() = cache.isFile

    fun localIndex(): ShopIndex {
        return ShopIndex(JsonParser.parseString(cache.readText()).asJsonArray)
    }

    private fun data(url: String): JsonArray {
        val json = JsonParser.parseString(get(url, 4 * MB).decodeToString()).asJsonObject
        if (json.text("code") != "0") throw ShopError("Could not load the IVICAR catalog.")
        return json.getAsJsonArray("data") ?: throw ShopError("The server returned no data.")
    }

    // Only public metadata. A failed or cancelled refresh keeps the last complete snapshot.
    fun refresh(progress: (Int, Int) -> Unit): ShopIndex {
        val groups = data("$API/classify/list?clientId=")
        val total = groups.size() + 1
        val seen = mutableSetOf<String>()
        fun addTo(items: JsonArray, row: JsonElement) {
            val model = row.asJsonObject
            val id = model.id("goodsId")
            if (!seen.add(id)) return
            items.add(JsonObject().apply {
                addProperty("goodsId", id)
                addProperty("goodsName", model.text("goodsName"))
                addProperty("goodsNameEn", model.text("goodsNameEn"))
            })
        }
        for ((i, element) in groups.withIndex()) {
            progress(i, total)
            val group = element.asJsonObject
            val id = group.id("classifyId")
            val items = JsonArray()
            var page = 1
            while (true) {
                val rows = data("$API/goods/list?pageNum=$page&clientId=&pageSize=1000&classifyId=$id")
                val count = items.size()
                rows.forEach { addTo(items, it) }
                if (rows.size() < 1000) break
                if (items.size() == count || ++page > 20) throw ShopError("Could not load all catalog pages.")
            }
            group.add("models", items)
        }
        progress(total - 1, total)
        val extra = JsonArray()
        data(PUBLIC_INDEX).forEach { addTo(extra, it) }
        if (!extra.isEmpty) groups.add(JsonObject().apply {
            addProperty("classifyNameEn", "Altair571")
            add("models", extra)
        })
        progress(total, total)
        val result = ShopIndex(groups)
        cache.replaceWith(groups.toString().encodeToByteArray())
        return result
    }

    fun archive(id: String): File {
        require(numericId.matches(id))
        return library.resolve("$id.tar.gz")
    }

    fun localIds() = library.listFiles().orEmpty().filter { it.isFile && it.name.endsWith(".tar.gz") && it.length() > 0 }
        .map { it.name.removeSuffix(".tar.gz") }.filter { numericId.matches(it) }.toSet()

    /** As on Altair571, request only the public OSS archive for a published model ID. */
    fun load(offer: Offer): ModelPackage {
        val file = archive(offer.id)
        if (file.isFile) return ModelPackage.read(file)
        val bytes = get("$MODELS/${offer.id}.tar.gz", 64 * MB)
        val model = ModelPackage.parse(bytes)
        file.replaceWith(bytes)
        return model
    }
}
