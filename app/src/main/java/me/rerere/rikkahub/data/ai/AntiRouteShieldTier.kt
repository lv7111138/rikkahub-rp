package me.rerere.rikkahub.data.ai

/**
 * 反路由护盾的「两档开关」适配层（本项目移植件）。
 *
 * ## 为什么不是两个布尔字段
 * 源仓库的形态是两个互斥开关（「只改尾部」/「完整」），但它把状态存成了两个字段，
 * 于是同一个界面里两次 `assistant.copy(...)` 各写一半，第二份用的是**同一份陈旧快照**，
 * 后写的把先写的盖掉了 —— 表现就是"点了一个开关，另一个又跳回去了"。
 *
 * 这里只有一个存储字段（`Assistant.antiRouteShieldLevel`），两个开关都只是它的**只读视图**：
 * - [switchesOf] 从档位字符串反推两个开关的显示状态（互斥，不可能同时为 true）；
 * - [toggle] 一次算出唯一的目标档位字符串，调用方只发一次
 *   `onUpdate(assistant.copy(antiRouteShieldLevel = ...))`。
 *
 * 档位与噪声强度的对应关系集中在 [intensityOf]，UI 文案（[describe]）和单测都从同一张表取值，
 * 避免"注释说完整档有 X，代码其实没做 X"。
 */
object AntiRouteShieldTier {

    /** 两个互斥开关的显示状态。 */
    data class Switches(
        val tailOnly: Boolean,
        val full: Boolean,
    ) {
        /** 任意一档开启（= 护盾生效）。 */
        val enabled: Boolean get() = tailOnly || full
    }

    /**
     * 档位 → 噪声强度。每个字段都对应 [AntiRouteShield.apply]（或
     * [CustomGenerationHooks] 里的采样参数微抖）里一处真实分支。
     */
    data class Intensity(
        /** 首部注释块（`<!-- xxx -->` + Markdown 隐式引用轨道）。 */
        val headCommentBlock: Boolean,
        /** 固定套话同义替换（改的是预设正文本身，不只是挂噪声）。 */
        val signatureSubstitution: Boolean,
        /** 行尾半角空格抖动（对模型透明，但改变跨行分词）。 */
        val trailingSpaceJitter: Boolean,
        /** 中段熵注入（在正文段落边界插短注释）。 */
        val midBlockNoise: Boolean,
        /** 合并后的 contents 首块再挂一个短注释。 */
        val contentsHeadComment: Boolean,
        /** 末条对话消息尾部短注释（最低成本的"击穿尾部滑动窗口"）。 */
        val tailCommentBlock: Boolean,
        /** temperature / top_p 的 ±0.002 微抖。 */
        val samplingJitter: Boolean,
    )

    /**
     * 空串 = 关闭：两个开关都显示为关。
     * 非空但认不出的档位回落 `TAIL_ONLY`（与扩展规范一致，脏数据不该让护盾静默失效），
     * 所以显示成"只改尾部"亮着。
     */
    fun switchesOf(raw: String?): Switches = when (AntiRouteShieldLevel.parseEnabled(raw)) {
        null -> Switches(tailOnly = false, full = false)
        AntiRouteShieldLevel.TAIL_ONLY -> Switches(tailOnly = true, full = false)
        // 完整档优先：凡是"不只是尾部"的已知档位（含历史遗留的 HEAD_AND_TAIL）都归到完整档显示
        else -> Switches(tailOnly = false, full = true)
    }

    /**
     * 由"两个开关的要求值"算出要写入的唯一档位字符串。
     *
     * **FULL 优先**：两档同时被要求开启时落完整档。
     */
    fun levelFor(tailOnly: Boolean, full: Boolean): String = when {
        full -> AntiRouteShieldLevel.FULL.name
        tailOnly -> AntiRouteShieldLevel.TAIL_ONLY.name
        else -> ""
    }

    /**
     * 切换某一档开关，返回新的档位字符串。**一次只写一个字段**。
     *
     * - 打开任一档：直接落到该档，另一档随之关闭（互斥）。
     *   传 [AntiRouteShieldLevel.FULL] 或历史档位时一律升级为完整档（FULL 优先）。
     * - 关闭：只有该档当前确实生效时才清空，避免误关"另一档"。
     */
    fun toggle(raw: String?, tier: AntiRouteShieldLevel, enabled: Boolean): String {
        if (enabled) {
            return when (tier) {
                AntiRouteShieldLevel.TAIL_ONLY -> AntiRouteShieldLevel.TAIL_ONLY.name
                else -> AntiRouteShieldLevel.FULL.name
            }
        }
        val switches = switchesOf(raw)
        val thisTierIsOn = when (tier) {
            AntiRouteShieldLevel.TAIL_ONLY -> switches.tailOnly
            else -> switches.full
        }
        return if (thisTierIsOn) "" else raw.orEmpty()
    }

    /** 档位 → 噪声强度；关闭（空串）时返回 null，认不出的档位按 `TAIL_ONLY` 算。 */
    fun intensityOf(raw: String?): Intensity? =
        when (AntiRouteShieldLevel.parseEnabled(raw)) {
            null -> null
            AntiRouteShieldLevel.TAIL_ONLY -> Intensity(
                headCommentBlock = false,
                signatureSubstitution = false,
                trailingSpaceJitter = false,
                midBlockNoise = false,
                contentsHeadComment = false,
                tailCommentBlock = true,
                samplingJitter = false,
            )

            AntiRouteShieldLevel.HEAD_AND_TAIL -> Intensity(
                headCommentBlock = true,
                signatureSubstitution = false,
                trailingSpaceJitter = false,
                midBlockNoise = false,
                contentsHeadComment = false,
                tailCommentBlock = true,
                samplingJitter = false,
            )

            AntiRouteShieldLevel.FULL -> Intensity(
                headCommentBlock = true,
                signatureSubstitution = true,
                trailingSpaceJitter = true,
                midBlockNoise = true,
                contentsHeadComment = true,
                tailCommentBlock = true,
                samplingJitter = true,
            )
        }

    /** 开关下面那行说明文字：由 [intensityOf] 生成，随时和实现保持一致。 */
    fun describe(raw: String?): String {
        val intensity = intensityOf(raw) ?: return ""
        return buildList {
            if (intensity.headCommentBlock) add("首部注释块")
            if (intensity.signatureSubstitution) add("套话同义替换")
            if (intensity.trailingSpaceJitter) add("行尾空格抖动")
            if (intensity.midBlockNoise) add("中段熵注入")
            if (intensity.contentsHeadComment) add("contents 首块注释")
            if (intensity.tailCommentBlock) add("尾部注释块")
            if (intensity.samplingJitter) add("采样参数微抖")
        }.joinToString(" + ")
    }
}
