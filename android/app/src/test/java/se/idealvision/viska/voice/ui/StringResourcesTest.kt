package se.idealvision.viska.voice.ui

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StringResourcesTest {
    private fun names(path: String): Set<String> {
        val file = File(path)
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val nodes = document.getElementsByTagName("string")
        return (0 until nodes.length)
            .map { nodes.item(it).attributes.getNamedItem("name").nodeValue }
            .toSet()
    }

    @Test
    fun englishAndSwedishHaveTheSameStrings() {
        val english = names("src/main/res/values/strings.xml")
        val swedish = names("src/main/res/values-sv/strings.xml")
        assertEquals(english - swedish, emptySet<String>())
        assertEquals(swedish - english, emptySet<String>())
    }

    @Test
    fun quickSettingsTileIsDeclared() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains(".tile.QuickDictateTileService"))
        assertTrue(manifest.contains("android.permission.BIND_QUICK_SETTINGS_TILE"))
        assertTrue(manifest.contains("android.service.quicksettings.action.QS_TILE"))
        assertTrue(names("src/main/res/values/strings.xml").contains("quick_tile_label"))
    }
}
