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
 * 40 → 41 的对账：合入上游 v33（`message_node` 复合索引）与 v34（`workspaces.storage_mounts`）。
 */
class Migration_40_41_Test {
    private val schemaDir = resolveSchemaDir()

    @Test
    fun `v41 adds message_node composite index matching schema`() {
        val nodeTable = entity(41, "message_node")
        val indices = nodeTable["indices"]!!.jsonArray.map { it.jsonObject }
        val compositeIndex = indices.firstOrNull {
            it["name"]!!.jsonPrimitive.content == "index_message_node_conversation_id_node_index"
        }
        assertNotNull("41.json 缺少复合索引", compositeIndex)
        val createSql = compositeIndex!!["createSql"]!!.jsonPrimitive.content
            .replace("`\${TABLE_NAME}`", "`message_node`")
        assertEquals(
            "CREATE INDEX IF NOT EXISTS `index_message_node_conversation_id_node_index` " +
                "ON `message_node` (`conversation_id`, `node_index`)",
            createSql,
        )
    }

    @Test
    fun `v41 adds workspaces storage_mounts column with empty json array default`() {
        val oldWorkspaces = entity(40, "workspaces")
        val newWorkspaces = entity(41, "workspaces")

        val oldFields = fields(oldWorkspaces)
        val newFields = fields(newWorkspaces)
        assertEquals(oldFields.keys + "storage_mounts", newFields.keys)

        val storageMounts = newFields.getValue("storage_mounts")
        assertEquals("TEXT", storageMounts.affinity)
        assertTrue(storageMounts.notNull)
        assertEquals("'[]'", storageMounts.defaultValue)
        assertTrue(
            newWorkspaces["createSql"]!!.jsonPrimitive.content
                .contains("`storage_mounts` TEXT NOT NULL DEFAULT '[]'"),
        )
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
                notNull = field["notNull"]?.jsonPrimitive?.boolean ?: false,
                defaultValue = (field["defaultValue"] as? JsonPrimitive)?.content,
            )
        }

    private fun entity(version: Int, tableName: String): JsonObject {
        val file = schemaDir.resolve("$version.json")
        assertTrue("找不到 Room 导出的 schema: ${file.absolutePath}", file.exists())
        val database = Json.parseToJsonElement(file.readText()).jsonObject["database"]!!.jsonObject
        assertEquals(version, database["version"]!!.jsonPrimitive.content.toInt())
        return database["entities"]!!.jsonArray
            .map { it.jsonObject }
            .first { it["tableName"]!!.jsonPrimitive.content == tableName }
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
