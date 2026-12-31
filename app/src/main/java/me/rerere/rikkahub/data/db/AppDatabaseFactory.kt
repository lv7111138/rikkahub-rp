package me.rerere.rikkahub.data.db

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import me.rerere.rikkahub.data.db.fts.createMessageFtsTables
import me.rerere.rikkahub.data.db.migrations.Migration_11_12
import me.rerere.rikkahub.data.db.migrations.Migration_13_14
import me.rerere.rikkahub.data.db.migrations.Migration_14_15
import me.rerere.rikkahub.data.db.migrations.Migration_15_16
import me.rerere.rikkahub.data.db.migrations.Migration_27_28
import me.rerere.rikkahub.data.db.migrations.Migration_30_31
import me.rerere.rikkahub.data.db.migrations.Migration_32_33
import me.rerere.rikkahub.data.db.migrations.Migration_33_34
import me.rerere.rikkahub.data.db.migrations.Migration_34_35
import me.rerere.rikkahub.data.db.migrations.Migration_35_36
import me.rerere.rikkahub.data.db.migrations.Migration_36_37
import me.rerere.rikkahub.data.db.migrations.Migration_37_38
import me.rerere.rikkahub.data.db.migrations.Migration_38_39
import me.rerere.rikkahub.data.db.migrations.Migration_39_40
import me.rerere.rikkahub.data.db.migrations.Migration_40_41
import me.rerere.rikkahub.data.db.migrations.Migration_41_42
import me.rerere.rikkahub.data.db.migrations.Migration_42_43
import me.rerere.rikkahub.data.db.migrations.Migration_43_44
import me.rerere.rikkahub.data.db.migrations.Migration_6_7
import java.io.File

/** Shared schema, migrations and extensions for the app and staged backup validation. */
internal object AppDatabaseFactory {
    fun create(context: Context, name: String = SQLiteConfiguration.DATABASE_NAME): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, name)
            .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
            .addMigrations(
                Migration_6_7,
                Migration_11_12,
                Migration_13_14,
                Migration_14_15,
                Migration_15_16,
                Migration_27_28,
                Migration_30_31,
                // 本项目：滚动压缩摘要列（v33）
                Migration_32_33,
                // 本项目：向量召回分块表（v34）
                Migration_33_34,
                // 本项目：拍列表列（v35）
                Migration_34_35,
                // 本项目：参谋会话历史列（v36）
                Migration_35_36,
                // 本项目：小剧场留档表（v37）
                Migration_36_37,
                // 本项目：滚动压缩原文碎片表（v38）
                Migration_37_38,
                Migration_38_39,
                // 本项目：剧情助手 / 工坊历史列（v40）
                Migration_39_40,
                // 本项目：合入上游 message_node 复合索引 + workspaces.storage_mounts（v41）
                Migration_40_41,
                // 本项目：故事大纲与大纲参谋历史列（v42）
                Migration_41_42,
                // 本项目：合入上游 ConversationEntity.preview 列与回填（v43）
                Migration_42_43,
            Migration_43_44,
            )
            .addCallback(object : RoomDatabase.Callback() {
                override fun onOpen(db: SupportSQLiteDatabase) {
                    // 旧版本搜索用 jieba 分词，会把词典解压到这里（约 14MB），现在不再需要
                    File(context.filesDir, "simple_dict").takeIf { it.exists() }?.deleteRecursively()
                    createMessageFtsTables(db)
                }
            })
            .openHelperFactory(SQLiteConfiguration.openHelperFactory(context))
            .build()
}
