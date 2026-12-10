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
 * 37 → 38 的对账：新增 `history_fragment` 表 + 两个索引，SQL 必须和 schema 38 逐字一致。
 * 只新增，不改上游既有表；`message_embedding` 保留不删（旧表只读）。
 */
class Migration_37_38_Test {
    private val schemaDir = resolveSchemaDir()
    private val table = "history_fragment"

    @Test
    fun `migration creates the table exactly as room exports it`() {
        val expected = entity(38)["createSql"]!!.jsonPrimitive.content.replace("`\${TABLE_NAME}`", "`$table`")
        assertEquals(expected, CREATE_HISTORY_FRAGMENT_TABLE)
    }

    @Test
    fun `migration creates both indices exactly as room exports them`() {
        val indices = entity(38)["indices"]!!.jsonArray.map { it.jsonObject }
        val expected = indices.associate { index ->
            index["name"]!!.jsonPrimitive.content to
                index["createSql"]!!.jsonPrimitive.content.replace("`\${TABLE_NAME}`", "`$table`")
        }
        assertEquals(
            expected["index_history_fragment_conversation_id"],
            CREATE_HISTORY_FRAGMENT_CONVERSATION_INDEX,
        )
        assertEquals(
            expected["index_history_fragment_conversation_id_message_id"],
            CREATE_HISTORY_FRAGMENT_MESSAGE_INDEX,
        )
    }

    @Test
    fun `table keys on an autoincrement id and cascades with the conversation`() {
        val entity = entity(38)
        assertEquals(
            listOf("id"),
            entity["primaryKey"]!!.jsonObject["columnNames"]!!.jsonArray.map { it.jsonPrimitive.content },
        )
        val columns = entity["fields"]!!.jsonArray.map { it.jsonObject["columnName"]!!.jsonPrimitive.content }
        assertEquals(
            listOf(
                "id",
                "conversation_id",
                "message_id",
                "seq",
                "content",
                "embedding",
                "embedding_model_id",
                "embedding_dimension",
                "created_at",
            ),
            columns,
        )
        val foreignKey = entity["foreignKeys"]!!.jsonArray.single().jsonObject
        assertEquals("ConversationEntity", foreignKey["table"]!!.jsonPrimitive.content)
        assertEquals("CASCADE", foreignKey["onDelete"]!!.jsonPrimitive.content)
    }

    @Test
    fun `v38 keeps every v37 table and adds only the fragment table`() {
        assertEquals(tables(37) + table, tables(38))
    }

    @Test
    fun `legacy message embedding table survives the migration`() {
        // 旧召回表（message_embedding）不在迁移里删除：老用户盘上的数据保持原样
        assertTrue("message_embedding" in tables(38))
        assertTrue("message_embedding" in tables(37))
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
