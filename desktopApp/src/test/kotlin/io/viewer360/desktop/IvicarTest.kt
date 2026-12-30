package io.viewer360.desktop

import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import kotlin.test.*
import org.junit.Assume.assumeTrue

class IvicarTest {
    @Test fun downloadOnlyListedIdsAndReuseCachedArchives() {
        val temp = kotlin.io.path.createTempDirectory("catalog-test").toFile()
        try {
            val bytes = ByteArrayOutputStream()
            TarArchiveOutputStream(GZIPOutputStream(bytes)).use { tar ->
                fun entry(name: String, data: String) {
                    val content = data.encodeToByteArray()
                    tar.putArchiveEntry(TarArchiveEntry(name).apply { size = content.size.toLong() })
                    tar.write(content)
                    tar.closeArchiveEntry()
                }
                entry("info.json", """{"file_name":"sample.bin"}""")
                entry("sample.bin", "test payload")
            }
            temp.resolve("catalog.json").writeText(
                """[{"classifyNameEn":"Test","models":[{"goodsId":"123","goodsNameEn":"Sample"}]}]""")
            var requests = 0
            val service = Ivicar(temp) { url, _ ->
                assertTrue(url.endsWith("/model/123.tar.gz"))
                requests++
                bytes.toByteArray()
            }
            assertFailsWith<IllegalArgumentException> { DownloadModels.download(service, listOf("../123")) }
            assertFailsWith<IllegalArgumentException> { DownloadModels.download(service, listOf("123", "999")) }
            assertEquals(0, requests)
            DownloadModels.download(service, listOf("123", "123"))
            DownloadModels.download(service, listOf("123"))
            assertEquals(1, requests)
            assertEquals(setOf("123"), service.localIds())
        } finally { temp.deleteRecursively() }
    }

    @Test fun refreshMergesByIdAndRetainsLastCompleteSnapshot() {
        val temp = kotlin.io.path.createTempDirectory("ivicar").toFile()
        try {
            var fail = false
            val client = Ivicar(temp, temp) { url, _ ->
                val data = when {
                    "classify/list" in url -> """[{"classifyId":"16","classifyNameEn":"Test"}]"""
                    "goods/list" in url -> """[{"goodsId":"123","goodsNameEn":"Sample sedan"}]"""
                    "altair571" in url && !fail -> """[{"goodsId":"123","goodsNameEn":"duplicate"},{"goodsId":"456","goodsNameEn":"Sample SUV"}]"""
                    else -> throw ShopError("test")
                }
                """{"code":0,"data":$data}""".encodeToByteArray()
            }
            assertEquals(2, client.refresh { _, _ -> }.offers.size)
            fail = true
            assertFailsWith<ShopError> { client.refresh { _, _ -> } }
            assertEquals(listOf("Sample sedan", "Sample SUV"), client.localIndex().offers.map { it.name })
        } finally { temp.deleteRecursively() }
    }

    @Test fun liveCatalogAndDownload() {
        assumeTrue(java.lang.Boolean.getBoolean("viewer360.live"))
        val temp = kotlin.io.path.createTempDirectory("ivicar-live").toFile()
        try {
            val client = Ivicar(temp, temp)
            val index = client.refresh { _, _ -> }
            assertTrue(index.offers.isNotEmpty())
            val offer = index.offers.first { it.id == "160100" }
            val model = client.load(offer)
            assertTrue(model.hasLogoVariant)
            assertTrue(model.vehicle(false).scene.triangleCount > 0)
            assertEquals(setOf(offer.id), client.localIds())
        } finally { temp.deleteRecursively() }
    }
}
