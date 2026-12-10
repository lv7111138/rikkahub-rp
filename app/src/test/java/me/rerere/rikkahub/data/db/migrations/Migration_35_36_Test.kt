package me.rerere.rikkahub.data.db.migrations

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 35 → 36 的对账：只加 `beat_advisor_history` 一列。
 *
 * 与 34 → 35 分开一个迁移文件：参谋历史和拍列表生命周期不同（清历史不该动拍列表），
 * 一个迁移只做一件事，对账也简单。
 */
class Migration_35_36_Test {
    private val schemaDir = resolveSchemaDir()

    @Test
    fun `v36 only adds the advisor history column`() {
        val oldFields = fields(conversationTable(VERSION_BEFORE))
        val newFields = fields(conversationTable(VERSION_AFTER))
        assertEquals(oldFields.keys + HISTORY_COLUMN, newFields.keys)
        oldFields.forEach { (name, definition) ->
            assertEquals("既有列 $name 不该被改动", definition, newFields.getValue(name))
        }
    }

    @Test
    fun `advisor history column has a safe default`() {
        val column = fields(conversationTable(VERSION_AFTER)).getValue(HISTORY_COLUMN)
        assertEquals("TEXT", column.affinity)
        assertTrue(column.notNull)
        assertEquals("''", column.defaultValue)
    }

    @Test
    fun `migration sql matches the exported schema`() {
        val column = fields(conversationTable(VERSION_AFTER)).getValue(HISTORY_COLUMN)
        assertEquals(
            expectedAddColumnSql(CONVERSATION_TABLE, HISTORY_COLUMN, column),
            ADD_BEAT_ADVISOR_HISTORY_COLUMN,
        )
        assertNotNull(Migration_35_36)
    }

    @Test
    fun `v36 keeps the beat plan column added in v35`() {
        val planColumn = fields(conversationTable(VERSION_AFTER)).getValue("beat_plan")
        assertEquals("TEXT", planColumn.affinity)
        assertEquals("''", planColumn.defaultValue)
    }

    private data class ColumnDefinition(
        val affinity: String,
        val notNull: Boolean,
        val defaultValue: String?,
    )

    private fun fields(table: JsonObject): Map<String, ColumnDefinition> = table["fields"]!!.jsonArray
        .map { it.jsonObject }
        .associate { field ->
            val name = field["columnName"]!!.jsonPrimitive.content
            name to ColumnDefinition(
                affinity = field["affinity"]!!.jsonPrimitive.content,
                notNull = field["notNull"]!!.jsonPrimitive.boolean,
                defaultValue = (field["defaultValue"] as? JsonPrimitive)?.content,
            )
        }

    private fun conversationTable(version: Int): JsonObject {
        val file = schemaDir.resolve("$version.json")
        assertTrue("找不到 Room 导出的 schema: ${file.absolutePath}", file.exists())
        val database = Json.parseToJsonElement(file.readText()).jsonObject["database"]!!.jsonObject
        assertEquals(version, database["version"]!!.jsonPrimitive.content.toInt())
        return database["entities"]!!.jsonArray
            .map { it.jsonObject }
            .first { it["tableName"]!!.jsonPrimitive.content == CONVERSATION_TABLE }
    }

    private fun expectedAddColumnSql(
        table: String,
        columnName: String,
        column: ColumnDefinition,
    ): String = buildString {
        append("ALTER TABLE `$table` ADD COLUMN `$columnName` ${column.affinity}")
        if (column.notNull) append(" NOT NULL")
        column.defaultValue?.let { append(" DEFAULT $it") }
    }

    private fun resolveSchemaDir(): File {
        val relative = "me.rerere.rikkahub.data.db.AppDatabase"
        val candidates = listOf(
            File("schemas", relative),
            File(File("app", "schemas"), relative),
            File(File(File("upstream-rikkahub", "app"), "schemas"), relative),
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("找不到 schemas 目录，试过: ${candidates.map { it.absolutePath }}")
    }

    private companion object {
        const val CONVERSATION_TABLE = "ConversationEntity"
        const val HISTORY_COLUMN = "beat_advisor_history"
        const val VERSION_BEFORE = 35
        const val VERSION_AFTER = 36
    }
}
