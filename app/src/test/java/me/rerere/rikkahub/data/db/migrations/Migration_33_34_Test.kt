package me.rerere.rikkahub.data.db.migrations

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 33 → 34 的对账：新增 message_embedding 表 + 索引，SQL 必须和 Room 导出的 schema 34 逐字一致。
 * 只新增，不改上游既有表。
 */
class Migration_33_34_Test {
    private val schemaDir = resolveSchemaDir()
    private val table = "message_embedding"

    @Test
    fun `migration creates the table exactly as room exports it`() {
        val entity = entity(34)
        val expected = entity["createSql"]!!.jsonPrimitive.content.replace("`\${TABLE_NAME}`", "`$table`")
        assertEquals(expected, CREATE_MESSAGE_EMBEDDING_TABLE)
    }

    @Test
    fun `migration creates the conversation index exactly as room exports it`() {
        val index = entity(34)["indices"]!!.jsonArray.single().jsonObject
        val expected = index["createSql"]!!.jsonPrimitive.content.replace("`\${TABLE_NAME}`", "`$table`")
        assertEquals(expected, CREATE_MESSAGE_EMBEDDING_INDEX)
    }

    @Test
    fun `table survives conversation deletion and keys on one chunk`() {
        val entity = entity(34)
        assertEquals(
            listOf("conversation_id", "message_id", "chunk_index"),
            entity["primaryKey"]!!.jsonObject["columnNames"]!!.jsonArray.map { it.jsonPrimitive.content },
        )
        val foreignKey = entity["foreignKeys"]!!.jsonArray.single().jsonObject
        assertEquals("ConversationEntity", foreignKey["table"]!!.jsonPrimitive.content)
        assertEquals("CASCADE", foreignKey["onDelete"]!!.jsonPrimitive.content)
    }

    @Test
    fun `v34 keeps every v33 table and adds only the embedding table`() {
        val before = tables(33)
        val after = tables(34)
        assertEquals(before + table, after)
    }

    private fun tables(version: Int): Set<String> {
        val database = Json.parseToJsonElement(schemaDir.resolve("$version.json").readText())
            .jsonObject["database"]!!.jsonObject
        return database["entities"]!!.jsonArray.map { it.jsonObject["tableName"]!!.jsonPrimitive.content }.toSet()
    }

    private fun entity(version: Int): JsonObject {
        val database = Json.parseToJsonElement(schemaDir.resolve("$version.json").readText())
            .jsonObject["database"]!!.jsonObject
        assertEquals(version, database["version"]!!.jsonPrimitive.content.toInt())
        return database["entities"]!!.jsonArray
            .map { it.jsonObject }
            .first { it["tableName"]!!.jsonPrimitive.content == table }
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
}
