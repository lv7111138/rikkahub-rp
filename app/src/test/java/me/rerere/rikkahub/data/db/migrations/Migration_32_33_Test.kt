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
 * 迁移与 schema 的对账：不改上游既有迁移，只加 v33。
 *
 * 这里读的是 Room 导出的 `app/schemas/...`（构建时生成），断言：
 * 1. 32 → 33 只是「多了一列」，上游既有列一个都没变；
 * 2. 新列带安全默认值 `''`，旧行升级后读出来是「没有摘要」；
 * 3. `Migration_32_33` 实际执行的 SQL 和 schema 里的列定义逐字一致。
 */
class Migration_32_33_Test {
    private val schemaDir: File = resolveSchemaDir()

    @Test
    fun `v33 only adds the rolling summary column`() {
        val oldTable = conversationTable(VERSION_BEFORE)
        val newTable = conversationTable(VERSION_AFTER)

        val oldFields = fields(oldTable)
        val newFields = fields(newTable)
        assertEquals(oldFields.keys + ROLLING_SUMMARY_COLUMN, newFields.keys)

        // 既有列的亲和性 / NOT NULL / 默认值一条都没动
        oldFields.forEach { (name, definition) ->
            assertEquals("既有列 $name 不该被改动", definition, newFields.getValue(name))
        }
        assertTrue(
            "schemas/ 里缺少 v$VERSION_AFTER",
            schemaDir.resolve("$VERSION_AFTER.json").exists(),
        )
    }

    @Test
    fun `rolling summary column has a safe default for existing rows`() {
        val column = fields(conversationTable(VERSION_AFTER)).getValue(ROLLING_SUMMARY_COLUMN)
        assertEquals("TEXT", column.affinity)
        assertTrue(column.notNull)
        assertEquals("''", column.defaultValue)
        assertTrue(
            "createSql 里没有新列",
            conversationTable(VERSION_AFTER)["createSql"]!!.jsonPrimitive.content
                .contains("`$ROLLING_SUMMARY_COLUMN` TEXT NOT NULL DEFAULT ''"),
        )
    }

    @Test
    fun `migration sql matches the exported schema`() {
        val column = fields(conversationTable(VERSION_AFTER)).getValue(ROLLING_SUMMARY_COLUMN)
        assertEquals(expectedAddColumnSql(CONVERSATION_TABLE, column), ADD_ROLLING_SUMMARY_COLUMN)
        assertNotNull("迁移对象必须是 32 → 33", Migration_32_33)
    }

    @Test
    fun `version numbers point at the migration`() {
        assertEquals(VERSION_BEFORE, 32)
        assertEquals(VERSION_AFTER, 33)
        assertTrue(ADD_ROLLING_SUMMARY_COLUMN.startsWith("ALTER TABLE"))
    }

    // ---- schema 读取 ----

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

    private fun expectedAddColumnSql(table: String, column: ColumnDefinition): String = buildString {
        append("ALTER TABLE `$table` ADD COLUMN `$ROLLING_SUMMARY_COLUMN` ${column.affinity}")
        if (column.notNull) append(" NOT NULL")
        column.defaultValue?.let { append(" DEFAULT $it") }
    }

    private fun resolveSchemaDir(): File {
        val relative = "me.rerere.rikkahub.data.db.AppDatabase"
        val candidates = listOf(
            // Gradle 单测的工作目录是 app/
            File("schemas", relative),
            File(File("app", "schemas"), relative),
            // 从仓库根目录跑
            File(File(File("upstream-rikkahub", "app"), "schemas"), relative),
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("找不到 schemas 目录，试过: ${candidates.map { it.absolutePath }}")
    }

    private companion object {
        const val CONVERSATION_TABLE = "ConversationEntity"
        const val ROLLING_SUMMARY_COLUMN = "rolling_summary"
        const val VERSION_BEFORE = 32
        const val VERSION_AFTER = 33
    }
}
