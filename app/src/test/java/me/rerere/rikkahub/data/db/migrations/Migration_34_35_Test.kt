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
 * 34 → 35 的对账：只加 `beat_plan` 一列。
 *
 * 与 `Migration_32_33_Test` 同一套写法：读 Room 导出的 schema，断言
 * 1. 只是「多了一列」，上游既有列一个都没变；
 * 2. 新列带安全默认值 `''`（旧行升级后读出来是「没有计划」）；
 * 3. 迁移实际执行的 SQL 与 schema 里的列定义逐字一致。
 */
class Migration_34_35_Test {
    private val schemaDir = resolveSchemaDir()

    @Test
    fun `v35 only adds the beat plan column`() {
        val oldFields = fields(conversationTable(VERSION_BEFORE))
        val newFields = fields(conversationTable(VERSION_AFTER))
        assertEquals(oldFields.keys + BEAT_PLAN_COLUMN, newFields.keys)
        oldFields.forEach { (name, definition) ->
            assertEquals("既有列 $name 不该被改动", definition, newFields.getValue(name))
        }
    }

    @Test
    fun `beat plan column has a safe default`() {
        val column = fields(conversationTable(VERSION_AFTER)).getValue(BEAT_PLAN_COLUMN)
        assertEquals("TEXT", column.affinity)
        assertTrue(column.notNull)
        assertEquals("''", column.defaultValue)
        assertTrue(
            conversationTable(VERSION_AFTER)["createSql"]!!.jsonPrimitive.content
                .contains("`$BEAT_PLAN_COLUMN` TEXT NOT NULL DEFAULT ''"),
        )
    }

    @Test
    fun `migration sql matches the exported schema`() {
        val column = fields(conversationTable(VERSION_AFTER)).getValue(BEAT_PLAN_COLUMN)
        assertEquals(expectedAddColumnSql(CONVERSATION_TABLE, BEAT_PLAN_COLUMN, column), ADD_BEAT_PLAN_COLUMN)
        assertNotNull(Migration_34_35)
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
        const val BEAT_PLAN_COLUMN = "beat_plan"
        const val VERSION_BEFORE = 34
        const val VERSION_AFTER = 35
    }
}
