package me.rerere.rikkahub.data.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CharacterBackgroundsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `parse display info keeps original character name and labels`() {
        val base = tempFolder.newFile("林若薇.png")
        val tagged = tempFolder.newFile("林若薇_开心_事后.webp")

        val baseInfo = parseCharacterArtDisplayInfo(base)
        assertEquals("林若薇", baseInfo.character)
        assertTrue(baseInfo.labels.isEmpty())

        val taggedInfo = parseCharacterArtDisplayInfo(tagged)
        assertEquals("林若薇", taggedInfo.character)
        assertEquals(listOf("开心", "事后"), taggedInfo.labels)
    }

    @Test
    fun `build file name joins trimmed character and labels cleanly`() {
        assertEquals("Rikka", buildCharacterArtFileName(" Rikka ", emptyList()))
        assertEquals("Rikka_开心_睡衣", buildCharacterArtFileName(" Rikka ", listOf(" 开心 ", "", "睡衣")))
    }

    @Test
    fun `rename character art updates file name and prevents collision`() {
        val original = tempFolder.newFile("Rikka_开心.png")
        val other = tempFolder.newFile("Rikka_伤心.png")

        val renamed = renameCharacterArt(original, "林若薇", listOf("开心", "事后")).getOrThrow()
        assertEquals("林若薇_开心_事后.png", renamed.name)
        assertTrue(renamed.exists())
        assertTrue(!original.exists())

        val conflict = renameCharacterArt(renamed, "Rikka", listOf("伤心"))
        assertTrue(conflict.isFailure)
        assertTrue(other.exists())
    }
}
