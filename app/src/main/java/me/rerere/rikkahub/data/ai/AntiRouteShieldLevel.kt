package me.rerere.rikkahub.data.ai

/**
 * 防路由护盾的注入档位（本项目移植件）。
 *
 * 存在助手配置里的是**字符串**（`Assistant.antiRouteShieldLevel`），不是枚举本身：
 * 老配置在枚举改名/重排后仍能读出。空串 = 用户在两个开关里都关掉了护盾。
 *
 * 解析语义与扩展规范 `AntiRouteShield.levelOf` 对齐：**认不出的档位一律回落 [TAIL_ONLY]**，
 * 而不是静默当成"关闭"——脏数据/老版本遗留值不该让护盾悄悄失效。
 */
enum class AntiRouteShieldLevel {
    /** 只在末条对话消息尾部挂一个短注释：最小扰动。 */
    TAIL_ONLY,

    /** 首部注释块 + 尾部短注释（不做同义替换/空格抖动/中段注入）。 */
    HEAD_AND_TAIL,

    /** 完整档：首部（含同义替换/空格抖动/中段注入）+ 尾部 + 采样参数微抖。 */
    FULL,
    ;

    companion object {
        /** 默认档位：未知/空档位回落它（扩展规范 `DEFAULT_LEVEL = TAIL_ONLY`）。 */
        val DEFAULT: AntiRouteShieldLevel = TAIL_ONLY

        /**
         * 档位字符串 → 档位。**未知值、空串、null 都回落 [DEFAULT]**
         * （扩展规范 `levelOf(raw) = when (raw) { … else -> DEFAULT_LEVEL }`）。
         */
        fun parse(raw: String?): AntiRouteShieldLevel {
            val value = raw?.trim().orEmpty()
            return entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: DEFAULT
        }

        /**
         * 护盾**启用状态**：`null` = 关闭。
         *
         * 关与开是独立的一层（扩展规范那边同样如此：`Assistant.antiRouteShieldLevel` 为 null 才是关，
         * `levelOf` 只负责"已经确定要开"时的档位解析）。这里用"配置字符串为空"表示关：
         * `Assistant.antiRouteShieldLevel` 的默认值就是空串，UI 的两个开关关到底也写回空串。
         *
         * 非空但认不出（老版本遗留/手改脏数据）→ 交给 [parse] 回落 [DEFAULT] 继续保护，
         * 而不是当关闭。
         */
        fun parseEnabled(raw: String?): AntiRouteShieldLevel? =
            if (raw.isNullOrBlank()) null else parse(raw)
    }
}
