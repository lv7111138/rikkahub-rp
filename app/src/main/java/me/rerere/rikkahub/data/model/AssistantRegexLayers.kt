package me.rerere.rikkahub.data.model

/**
 * 消息正则的「层级三态」互斥规则。
 *
 * 酒馆只有两个布尔位（`markdownOnly` / `promptOnly`），合起来是三种合法状态，
 * 「两个都开」对引擎来说是「按仅提示词处理」，但对用户没有任何额外含义，
 * 所以界面上必须互斥——打开一个就关掉另一个。
 *
 * | `visualOnly` | `promptOnly` | 效果 |
 * |---|---|---|
 * | false | false | 显示层与提示词层都生效（酒馆默认） |
 * | true | false | 只改显示（酒馆 `markdownOnly`） |
 * | false | true | 只改发给 AI 的内容（酒馆 `promptOnly`） |
 * | true | true | 引擎按「仅提示词」兜底，界面不允许出现 |
 *
 * 抽成纯函数是为了让「正则管理页」和「助手提示词页」用同一份规则，不各写一遍
 * （两处界面迟早都要改，复制两份必然写反）。
 */

/** 打开/关闭「仅显示」，并保证与「仅提示词」互斥。 */
fun AssistantRegex.withVisualOnly(value: Boolean): AssistantRegex = copy(
    visualOnly = value,
    promptOnly = if (value) false else promptOnly,
)

/** 打开/关闭「仅提示词」，并保证与「仅显示」互斥。 */
fun AssistantRegex.withPromptOnly(value: Boolean): AssistantRegex = copy(
    promptOnly = value,
    visualOnly = if (value) false else visualOnly,
)

/**
 * 当前层级是否「两层都生效」。
 *
 * 引擎对 `true + true` 按仅提示词处理，所以这里也返回 false，界面上不会把它显示成默认态。
 */
val AssistantRegex.bothLayersActive: Boolean
    get() = !visualOnly && !promptOnly
