package me.rerere.rikkahub.data.ai.transformers

import android.content.Context
import android.os.BatteryManager
import android.os.Build
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import me.rerere.ai.provider.Model
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.ai.macros.MacroRenderer
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.model.Assistant
import org.koin.core.component.KoinComponent
import org.koin.core.component.get
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.temporal.Temporal
import java.util.Locale
import java.util.TimeZone

// context/settingsStore 允许为 null：仅供纯 JVM 单元测试构造（真实管线始终传入非空值）
// settings 是调用方带进来的快照：settingsStore 未就绪（读盘前是 Settings.dummy()）时兜底取值
data class PlaceholderCtx(
    val context: Context? = null,
    val settingsStore: SettingsStore? = null,
    val settings: Settings = Settings(),
    val model: Model,
    val assistant: Assistant,
)

interface PlaceholderProvider {
    val placeholders: Map<String, PlaceholderInfo>
}

data class PlaceholderInfo(
    val displayName: @Composable () -> Unit,
    val resolver: (PlaceholderCtx) -> String
)

class PlaceholderBuilder {
    private val placeholders = mutableMapOf<String, PlaceholderInfo>()

    fun placeholder(
        key: String,
        displayName: @Composable () -> Unit,
        resolver: (PlaceholderCtx) -> String
    ) {
        placeholders[key] = PlaceholderInfo(displayName, resolver)
    }

    fun build(): Map<String, PlaceholderInfo> = placeholders.toMap()
}

fun buildPlaceholders(block: PlaceholderBuilder.() -> Unit): Map<String, PlaceholderInfo> {
    return PlaceholderBuilder().apply(block).build()
}

object DefaultPlaceholderProvider : PlaceholderProvider {
    override val placeholders: Map<String, PlaceholderInfo> = buildPlaceholders {
        placeholder("cur_date", { Text(stringResource(R.string.placeholder_current_date)) }) {
            LocalDate.now().toDateString()
        }

        placeholder("model_id", { Text(stringResource(R.string.placeholder_model_id)) }) {
            it.model.modelId
        }

        placeholder("model_name", { Text(stringResource(R.string.placeholder_model_name)) }) {
            it.model.displayName
        }

        placeholder("locale", { Text(stringResource(R.string.placeholder_locale)) }) {
            Locale.getDefault().displayName
        }

        placeholder("timezone", { Text(stringResource(R.string.placeholder_timezone)) }) {
            TimeZone.getDefault().displayName
        }

        placeholder("system_version", { Text(stringResource(R.string.placeholder_system_version)) }) {
            "Android SDK v${Build.VERSION.SDK_INT} (${Build.VERSION.RELEASE})"
        }

        placeholder("device_info", { Text(stringResource(R.string.placeholder_device_info)) }) {
            "${Build.BRAND} ${Build.MODEL}"
        }

        placeholder("battery_level", { Text(stringResource(R.string.placeholder_battery_level)) }) {
            (it.context?.batteryLevel() ?: 0).toString()
        }

        placeholder("nickname", { Text(stringResource(R.string.placeholder_nickname)) }) {
            it.userNickname()
        }

        placeholder("char", { Text(stringResource(R.string.placeholder_char)) }) {
            it.assistant.name.ifBlank { "assistant" }
        }

        placeholder("user", { Text(stringResource(R.string.placeholder_user)) }) {
            it.userNickname()
        }
    }

    private fun Temporal.toDateString() = DateTimeFormatter
        .ofLocalizedDate(FormatStyle.MEDIUM)
        .withLocale(Locale.getDefault())
        .format(this)

    private fun Context.batteryLevel(): Int {
        val batteryManager = getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        return batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
    }

    /**
     * `{{user}}` / `{{nickname}}` 的取值。
     *
     * 优先实时 flow（加载完成后是最新值）；读盘前 flow 里是 `Settings.dummy()`，
     * 此时让位给调用方带进来的快照，避免把兜底 "user" 写进消息文本。
     */
    private fun PlaceholderCtx.userNickname(): String =
        liveSettings().displaySetting.userNickname.ifBlank { "user" }

    private fun PlaceholderCtx.liveSettings(): Settings =
        settingsStore?.settingsFlow?.value?.takeIf { !it.init } ?: settings
}

object PlaceholderTransformer : InputMessageTransformer, KoinComponent {
    /**
     * 接线点：**宏引擎 + 上游占位符一次替换**。
     *
     * 调用顺序以源仓库为准——不是「先占位符、再宏」两段式，而是 `MacroEngine.substitute` 内部
     * 先做旧单花括号占位符（`{cur_date}`/`{char}`）的单遍预替换、再解析双花括号宏
     * （`{{char}}`/`{{user}}` 在宏表里同遍取值）。所以这里只转调一次，
     * 逻辑与目录都在 `data/ai/macros/`（上游同步时本文件只留这一行调用）。
     */
    override suspend fun transform(
        ctx: TransformerContext,
        messages: List<UIMessage>,
    ): List<UIMessage> {
        val settingsStore = get<SettingsStore>()
        return MacroRenderer.transform(ctx = ctx, messages = messages, settingsStore = settingsStore)
    }
}
