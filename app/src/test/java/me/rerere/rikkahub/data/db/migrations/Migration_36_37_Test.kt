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
 * 36 → 37 的对账：新增 `drama_scene` 表 + 两个索引，SQL 必须和 schema 37 逐字一致。
 * 只新增，不改上游既有表。
 */
class Migration_36_37_Test {
    private val schemaDir = resolveSchemaDir()
    private val table = "drama_scene"

    @Test
    fun `migration creates the table exactly as room exports it`() {
        val expected = entity(37)["createSql"]!!.jsonPrimitive.content.replace("`\${TABLE_NAME}`", "`$table`")
        assertEquals(expected, CREATE_DRAMA_SCENE_TABLE)
    }

    @Test
    fun `migration creates both indices exactly as room exports them`() {
        val indices = entity(37)["indices"]!!.jsonArray.map { it.jsonObject }
        val expected = indices.associate { index ->
            index["name"]!!.jsonPrimitive.content to
                index["createSql"]!!.jsonPrimitive.content.replace("`\${TABLE_NAME}`", "`$table`")
        }
        assertEquals(
            expected["index_drama_scene_conversation_id"],
            CREATE_DRAMA_SCENE_CONVERSATION_INDEX,
        )
        assertEquals(
            expected["index_drama_scene_created_at"],
            CREATE_DRAMA_SCENE_CREATED_AT_INDEX,
        )
    }

    @Test
    fun `table keys on the row id and stores the scene as json`() {
        val entity = entity(37)
        assertEquals(
            listOf("id"),
            entity["primaryKey"]!!.jsonObject["columnNames"]!!.jsonArray.map { it.jsonPrimitive.content },
        )
        val columns = entity["fields"]!!.jsonArray.map { it.jsonObject["columnName"]!!.jsonPrimitive.content }
        assertEquals(
            listOf("id", "conversation_id", "type", "title", "payload", "created_at"),
            columns,
        )
    }

    @Test
    fun `v37 keeps every v36 table and adds only the drama table`() {
        assertEquals(tables(36) + table, tables(37))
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
