package io.viewer360.desktop

import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalTestApi::class)
class ViewerTest {
    @get:Rule val ui = createComposeRule()
    @get:Rule val folder = TemporaryFolder()

    private fun capture(name: String) {
        val dir = File(System.getProperty("viewer360.views")).apply { mkdirs() }
        ImageIO.write(ui.onRoot().captureToImage().toAwtImage(), "png", dir.resolve("$name.png"))
    }

    @Test fun startWithoutAssets() {
        assumeTrue(java.lang.Boolean.getBoolean("viewer360.gpu"))
        val prefs = folder.root.resolve("language.txt")
        ui.setContent { Viewer(null, languageFile = prefs) }
        ui.waitUntil(10000) { ui.onAllNodesWithText("Add folder…").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("Open file…").assertIsEnabled()
        ui.onNodeWithText("360° view").assertIsNotEnabled()
        capture("welcome")
        ui.onNodeWithText("RU").performClick()
        ui.onNodeWithText("Добавить папку…").assertIsDisplayed()
        ui.onNodeWithText("Перейти в каталог").performClick()
        ui.onNodeWithText("Обновить").assertIsEnabled()
        ui.onNodeWithText("EN").performClick()
        ui.onNodeWithText("Refresh").assertIsEnabled()
        assertEquals(Language.EN, Language.read(prefs))
    }

    @Test fun previewWithoutBundledShaders() {
        assumeTrue(java.lang.Boolean.getBoolean("viewer360.gpu"))
        val file = folder.newFile("triangle.obj")
        file.writeText("v -1 0 0\nv 1 0 0\nv 0 1 0\ng door_front_left\nf 1 2 3\n")
        val prefs = folder.root.resolve("language.txt")
        Language.RU.save(prefs)
        ui.setContent { Viewer(null, file.path, languageFile = prefs) }
        ui.waitUntil(15000) { ui.onAllNodesWithContentDescription(file.name).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("RU").assertIsSelected()
        ui.onNodeWithText("Спереди").performClick()
        ui.onNodeWithText("+").performClick()
        ui.onNodeWithText("Открыть двери").performClick()
        ui.onNodeWithText("EN").performClick()
        ui.onNodeWithText("110%").assertExists()
        ui.onNodeWithText("Close doors").assertIsEnabled()
        ui.onNodeWithText("Interior").performClick()
        ui.onNodeWithText("Overview").assertIsSelected()
    }
}
