package me.rerere.rikkahub.data.ai.transformers

/**
 * [TemplateTransformer] 渲染 Pebble 模板时喂进去的变量表（本项目新增，用于「可用变量」目录）。
 *
 * 为什么单独抽出来：变量目录（`PromptVariableCatalog` 的「宏」分组）要列出
 * **真正能被替换**的 key，而唯一可信的来源就是渲染时用的这张表。手抄一份清单迟早走散，
 * 所以 `TemplateTransformer.transform` 改成调用本函数构表，目录直接从这张表派生，
 * 单测再对比两边——上游以后加减变量，编译/测试会立刻叫出来。
 *
 * 注意：这是 Pebble 的**变量**（`{{ message }}`），不是它的 filter（`{{ x | upper }}`）。
 * filter 由模板引擎自带，不需要喂数据，也不进目录。
 *
 * @param message 当前这条消息的正文
 * @param role 消息角色，小写（`user` / `assistant` / `system` / `tool`）
 * @param time 消息发送时间的本地时间字符串
 * @param date 消息发送日期的本地日期字符串
 */
internal fun templateVariables(
    message: String,
    role: String,
    time: String,
    date: String,
): Map<String, String> = mapOf(
    "message" to message,
    "role" to role,
    "time" to time,
    "date" to date,
)
