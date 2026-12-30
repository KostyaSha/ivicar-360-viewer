package io.viewer360.desktop

import io.viewer360.model.*
import io.viewer360.renderer.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.runBlocking
import kotlin.test.*
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class LibraryTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun preferenceSurvivesRestart() {
        val file = folder.root.resolve("prefs/language.txt")
        assertEquals(Language.EN, Language.read(file))
        Language.RU.save(file)
        assertEquals(Language.RU, Language.read(file))
        file.writeText("unsupported")
        assertEquals(Language.EN, Language.read(file))
    }

    @Test fun inspectLocalFiles() {
        val obj = folder.newFile("test.obj")
        obj.writeText("v 0 0 0\nv 0 1 0\nv 1 1 0\nv 1 0 0\ng hood\nf -4 -3 -2 -1\n")
        folder.newFile("invalid.bin").writeText("invalid")
        assertEquals(obj, Catalog.scan(folder.root).single().file)
        val scene = ObjWireMesh.load(obj).toScene(obj.name)
        assertEquals(2, scene.triangleCount)
        assertEquals(PartRole.HOOD, scene.nodes.single().role)
    }

    @Test fun syntheticBinRoundTripAndReport() = runBlocking {
        val min = Vec3(0f, 0f, 0f)
        val max = Vec3(1f, 1f, 1f)
        val raw = ByteBuffer.allocate(48).order(ByteOrder.LITTLE_ENDIAN).putFloat(44, 1f).array()
        val material = Model360Material("test", raw, emptyList())
        val header = Bin360Header("models/test", min, max, listOf(material), 0, 1, 0)
        val vertices = listOf(min, max, Vec3(1f, 0f, 0f)).map { Model360Vertex(it, Vec3(0f, 0f, 1f), min) }
        val model = Bin360Model(header, listOf(Model360NodeRecord('V'.code, 1, min, max)),
            listOf(Model360Binding(16, 0, 1f), Model360Binding(97, 0, 1f)),
            List(2) { Model360Mesh(it, vertices, intArrayOf(0, 1, 2)) })
        val bytes = Bin360Writer.write(model)
        val file = folder.newFile("test.bin").apply { writeBytes(bytes) }
        assertContentEquals(bytes, Bin360Writer.write(Bin360Parser.parseModel(bytes)))
        assertFailsWith<Bin360FormatException> { Bin360Parser.parseModel(bytes.copyOf(bytes.size - 1)) }
        val service = Ivicar(folder.root)
        for (language in Language.entries) {
            val result = exportLibrary(folder.root, service, listOf(Catalog.inspect(file)), language)
            assertEquals(1, result.saved)
            val rows = result.directory.resolve("report.tsv").readLines()
            assertEquals(language.source, rows.first().substringBefore('\t'))
            assertEquals(language.originalAxis, rows.last().split('\t')[2])
            assertContentEquals(bytes, file.readBytes())
        }
    }
}
