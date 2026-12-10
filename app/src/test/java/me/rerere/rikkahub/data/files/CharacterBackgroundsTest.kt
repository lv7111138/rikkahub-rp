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
        val base = tempFolder.newFile("角色A.png")
        val tagged = tempFolder.newFile("角色A_开心_夜景.webp")

        val baseInfo = parseCharacterArtDisplayInfo(base)
        assertEquals("角色A", baseInfo.character)
        assertTrue(baseInfo.labels.isEmpty())

        val taggedInfo = parseCharacterArtDisplayInfo(tagged)
        assertEquals("角色A", taggedInfo.character)
        assertEquals(listOf("开心", "夜景"), taggedInfo.labels)
    }

    @Test
    fun `build file name joins trimmed character and labels cleanly`() {
        assertEquals("Rikka", buildCharacterArtFileName(" Rikka ", emptyList()))
        assertEquals("Rikka_开心_常服", buildCharacterArtFileName(" Rikka ", listOf(" 开心 ", "", "常服")))
    }

    @Test
    fun `rename character art updates file name and prevents collision`() {
        val original = tempFolder.newFile("Rikka_开心.png")
        val other = tempFolder.newFile("Rikka_伤心.png")

        val renamed = renameCharacterArt(original, "角色A", listOf("开心", "夜景")).getOrThrow()
        assertEquals("角色A_开心_夜景.png", renamed.name)
        assertTrue(renamed.exists())
        assertTrue(!original.exists())

        val conflict = renameCharacterArt(renamed, "Rikka", listOf("伤心"))
        assertTrue(conflict.isFailure)
        assertTrue(other.exists())
    }
}
