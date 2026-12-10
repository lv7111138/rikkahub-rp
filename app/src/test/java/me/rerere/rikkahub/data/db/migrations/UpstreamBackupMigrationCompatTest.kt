package me.rerere.rikkahub.data.db.migrations

import android.database.Cursor
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.lang.reflect.Proxy

/**
 * 验证从原版 RikkaHub（≤3.2.0 / 3.3.0-v33 / 3.3.0-v34）与本分支历史版本迁移到 v42 时，
 * 所有表、列、索引都与 Room 导出的 `42.json` 完全一致，且不会出现重复加列或漏列报错。
 */
class UpstreamBackupMigrationCompatTest {
    private val schemaDir = resolveSchemaDir()

    private val customChain: List<Migration> = listOf(
        Migration_32_33,
        Migration_33_34,
        Migration_34_35,
        Migration_35_36,
        Migration_36_37,
        Migration_37_38,
        Migration_38_39,
        Migration_39_40,
        Migration_40_41,
        Migration_41_42,
    )

    @Test
    fun `upstream v32 backup migrates cleanly to v42`() {
        val db = FakeSchemaDb.fromSchemaFile(schemaDir.resolve("32.json"))
        runMigrationsFrom(db, startVersion = 32)
        assertMatchesV42(db)
    }

    @Test
    fun `upstream v33 backup migrates cleanly to v42`() {
        // 原版 v33 = v32 + message_node 复合索引，没有本分支的 rolling_summary
        val db = FakeSchemaDb.fromSchemaFile(schemaDir.resolve("32.json"))
        db.addIndex("index_message_node_conversation_id_node_index")
        db.dropIndex("index_message_node_conversation_id")

        runMigrationsFrom(db, startVersion = 33)
        assertMatchesV42(db)
    }

    @Test
    fun `upstream v34 (RikkaHub 3_3_0) backup migrates cleanly to v42`() {
        // 原版 3.3.0 (DB v34) = v32 + message_node 复合索引 + workspaces.storage_mounts，
        // 没有本分支的 rolling_summary 与 message_embedding
        val db = FakeSchemaDb.fromSchemaFile(schemaDir.resolve("32.json"))
        db.addIndex("index_message_node_conversation_id_node_index")
        db.dropIndex("index_message_node_conversation_id")
        db.addColumn("workspaces", "storage_mounts")

        runMigrationsFrom(db, startVersion = 34)
        assertMatchesV42(db)
    }

    @Test
    fun `custom v33 and v34 databases migrate cleanly to v42 without duplicate column errors`() {
        for (startVersion in listOf(33, 34, 35, 39, 40, 41)) {
            val db = FakeSchemaDb.fromSchemaFile(schemaDir.resolve("$startVersion.json"))
            runMigrationsFrom(db, startVersion = startVersion)
            assertMatchesV42(db)
        }
    }

    private fun runMigrationsFrom(db: FakeSchemaDb, startVersion: Int) {
        val proxy = db.asSupportSQLiteDatabase()
        var current = startVersion
        while (current < 42) {
            val migration = customChain.first { it.startVersion == current }
            migration.migrate(proxy)
            current = migration.endVersion
        }
    }

    private fun assertMatchesV42(db: FakeSchemaDb) {
        val v42 = parseSchema(schemaDir.resolve("42.json"))
        val expectedEntities = v42["entities"]!!.jsonArray.map { it.jsonObject }

        assertEquals(
            "表集合应与 42.json 完全一致",
            expectedEntities.map { it["tableName"]!!.jsonPrimitive.content.lowercase() }.toSet(),
            db.tableNamesLower(),
        )

        for (entity in expectedEntities) {
            val tableName = entity["tableName"]!!.jsonPrimitive.content
            val expectedCols = entity["fields"]!!.jsonArray
                .map { it.jsonObject["columnName"]!!.jsonPrimitive.content.lowercase() }
                .toSet()
            assertEquals("表 $tableName 的列应与 42.json 一致", expectedCols, db.columnsLower(tableName))

            val expectedIndices = entity["indices"]?.jsonArray.orEmpty()
                .map { it.jsonObject["name"]!!.jsonPrimitive.content.lowercase() }
            for (idx in expectedIndices) {
                assertTrue("表 $tableName 缺少索引 $idx", db.hasIndex(idx))
            }
        }
        assertFalse(
            "旧单列索引 index_message_node_conversation_id 应被删除",
            db.hasIndex("index_message_node_conversation_id"),
        )
    }

    private fun parseSchema(file: File): JsonObject =
        Json.parseToJsonElement(file.readText()).jsonObject["database"]!!.jsonObject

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

    /**
     * 轻量 SQLite DDL 模拟器：跟踪表/列/索引，遇到重复 ADD COLUMN 时按 SQLite 行为直接抛错。
     */
    private class FakeSchemaDb {
        private val tables = linkedMapOf<String, LinkedHashSet<String>>()
        private val indices = linkedSetOf<String>()

        fun addColumn(table: String, column: String) {
            val cols = tables[table.lowercase()]
                ?: error("no such table: $table")
            if (!cols.add(column.lowercase())) {
                error("duplicate column name: $column in $table")
            }
        }

        fun addIndex(name: String) {
            indices.add(name.lowercase())
        }

        fun dropIndex(name: String) {
            indices.remove(name.lowercase())
        }

        fun tableNamesLower(): Set<String> = tables.keys.toSet()

        fun columnsLower(table: String): Set<String> =
            tables[table.lowercase()]?.toSet() ?: emptySet()

        fun hasIndex(name: String): Boolean = name.lowercase() in indices

        fun execSql(sql: String) {
            val trimmed = sql.trim()
            ALTER_ADD_COLUMN_REGEX.find(trimmed)?.let { match ->
                addColumn(match.groupValues[1], match.groupValues[2])
                return
            }
            CREATE_TABLE_REGEX.find(trimmed)?.let { match ->
                val table = match.groupValues[1].lowercase()
                val body = match.groupValues[2]
                if (table !in tables) {
                    val cols = linkedSetOf<String>()
                    body.split(',').forEach { part ->
                        val p = part.trim()
                        val upper = p.uppercase()
                        if (!upper.startsWith("PRIMARY KEY") && !upper.startsWith("FOREIGN KEY")) {
                            val colMatch = Regex("^`([^`]+)`").find(p)
                            if (colMatch != null) {
                                cols.add(colMatch.groupValues[1].lowercase())
                            }
                        }
                    }
                    tables[table] = cols
                }
                return
            }
            CREATE_INDEX_REGEX.find(trimmed)?.let { match ->
                addIndex(match.groupValues[1])
                return
            }
            DROP_INDEX_REGEX.find(trimmed)?.let { match ->
                dropIndex(match.groupValues[1])
                return
            }
            // INSERT / UPDATE 数据搬迁语句在空库上无需改变 schema，仅验证目标表存在
            if (trimmed.uppercase().startsWith("INSERT") || trimmed.uppercase().startsWith("UPDATE")) {
                return
            }
            error("Unhandled SQL in FakeSchemaDb: $trimmed")
        }

        fun query(sql: String): Cursor {
            val match = PRAGMA_TABLE_INFO_REGEX.find(sql.trim())
                ?: error("Unhandled query in FakeSchemaDb: $sql")
            val cols = tables[match.groupValues[1].lowercase()]?.toList().orEmpty()
            return fakeTableInfoCursor(cols)
        }

        fun asSupportSQLiteDatabase(): SupportSQLiteDatabase =
            Proxy.newProxyInstance(
                SupportSQLiteDatabase::class.java.classLoader,
                arrayOf(SupportSQLiteDatabase::class.java),
            ) { _, method, args ->
                when (method.name) {
                    "beginTransaction", "beginTransactionNonExclusive",
                    "setTransactionSuccessful", "endTransaction" -> null
                    "execSQL" -> {
                        execSql(args[0] as String)
                        null
                    }
                    "query" -> query(args[0] as String)
                    else -> error("Unexpected SupportSQLiteDatabase method: ${method.name}")
                }
            } as SupportSQLiteDatabase

        private fun fakeTableInfoCursor(columns: List<String>): Cursor {
            var pos = -1
            return Proxy.newProxyInstance(
                Cursor::class.java.classLoader,
                arrayOf(Cursor::class.java),
            ) { _, method, args ->
                when (method.name) {
                    "getColumnIndex" -> if (args[0] == "name") 0 else -1
                    "moveToNext" -> {
                        pos++
                        pos < columns.size
                    }
                    "getString" -> columns[pos]
                    "close" -> null
                    else -> error("Unexpected Cursor method: ${method.name}")
                }
            } as Cursor
        }

        companion object {
            private val ALTER_ADD_COLUMN_REGEX =
                Regex("""(?i)^ALTER\s+TABLE\s+`?(\w+)`?\s+ADD\s+COLUMN\s+`?(\w+)`?\s+""")
            private val CREATE_TABLE_REGEX =
                Regex("""(?i)^CREATE\s+TABLE\s+(?:IF\s+NOT\s+EXISTS\s+)?`?(\w+)`?\s*\((.+)\)$""")
            private val CREATE_INDEX_REGEX =
                Regex("""(?i)^CREATE\s+(?:UNIQUE\s+)?INDEX\s+(?:IF\s+NOT\s+EXISTS\s+)?`?(\w+)`?\s+ON\s+""")
            private val DROP_INDEX_REGEX =
                Regex("""(?i)^DROP\s+INDEX\s+(?:IF\s+EXISTS\s+)?`?(\w+)`?$""")
            private val PRAGMA_TABLE_INFO_REGEX =
                Regex("""(?i)^PRAGMA\s+table_info\(`?(\w+)`?\)$""")

            fun fromSchemaFile(file: File): FakeSchemaDb {
                val db = FakeSchemaDb()
                val root = Json.parseToJsonElement(file.readText()).jsonObject["database"]!!.jsonObject
                root["entities"]!!.jsonArray.forEach { elem ->
                    val entity = elem.jsonObject
                    val table = entity["tableName"]!!.jsonPrimitive.content.lowercase()
                    val cols = linkedSetOf<String>()
                    entity["fields"]!!.jsonArray.forEach { f ->
                        cols.add(f.jsonObject["columnName"]!!.jsonPrimitive.content.lowercase())
                    }
                    db.tables[table] = cols
                    entity["indices"]?.jsonArray.orEmpty().forEach { idx ->
                        db.addIndex(idx.jsonObject["name"]!!.jsonPrimitive.content)
                    }
                }
                return db
            }
        }
    }
}
