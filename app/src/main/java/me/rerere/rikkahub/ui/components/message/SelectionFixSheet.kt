package me.rerere.rikkahub.ui.components.message

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Edit01
import me.rerere.hugeicons.stroke.Refresh03
import me.rerere.hugeicons.stroke.Sparkles
import me.rerere.hugeicons.stroke.Tick01
import me.rerere.rikkahub.ui.components.richtext.SelectedBubbleText
import me.rerere.rikkahub.ui.components.richtext.SelectionFixMode
import me.rerere.rikkahub.ui.pages.chat.oracle.OracleVM
import kotlin.uuid.Uuid

/**
 * AI校正 / 手动校正的底部弹层：选段 → AI 改写或直接手动修改 → 写回新版（保留原文分支）。
 *
 * 两种模式：
 * 1. **AI校正**（[SelectionFixMode.AI]）：自动定位渲染选区对应的原文偏移，可填修改要求后由 AI 改写，
 *    生成后可在预览框手动微调再采纳写回新版。
 * 2. **手动校正**（[SelectionFixMode.MANUAL]）：自动定位选中原文，直接进入可编辑输入框手动修改选中内容，
 *    保存后另存为一版，不覆盖原文。
 *
 * 容器是页面内蒙版 [SheetOverlay]，**不用 ModalBottomSheet / Dialog**：
 * m3 的 ModalBottomSheet 本身就是 `ModalBottomSheetDialogWrapper : ComponentDialog`
 * （额外窗口 + scrim 手势层），和 Dialog 同一类容器，都会在打断后重放指针流。
 */
@Composable
fun SelectionFixSheet(
    vm: OracleVM,
    messageId: Uuid,
    rawText: String,
    initialSelection: SelectedBubbleText? = null,
    mode: SelectionFixMode = SelectionFixMode.AI,
    sessionId: Long = 0L,
    onDismiss: () -> Unit,
) {
    val isManualMode = mode == SelectionFixMode.MANUAL
    val fixState by vm.fix.collectAsStateWithLifecycle()

    // 只在当前校正会话刚打开时定位一次：采纳写回新版后 messageId 与 rawText 都会更新，
    // 不能拿旧的 initialSelection 去重新定位已经替换掉的正文。
    val locatedSpan = remember(sessionId) {
        initialSelection?.let { sel ->
            SelectionRangeLocator.locate(
                rawText = rawText,
                selectedText = sel.selectedText,
                prefixContext = sel.prefixContext,
                suffixContext = sel.suffixContext,
                verticalRatio = sel.verticalRatio,
            )
        }
    }
    val locateFailedOnOpen = remember(sessionId) {
        initialSelection != null && locatedSpan == null
    }

    val initialRange = remember(sessionId) {
        locatedSpan?.let { TextRange(it.start, it.end) } ?: TextRange(0)
    }

    var fieldValue by remember(sessionId) {
        mutableStateOf(TextFieldValue(text = rawText, selection = initialRange))
    }
    // 选区单独存一份：只读文本框一旦失焦（点要求输入框、点空白），
    // 它自己的 selection 会塌成光标，选区就"消失"了。以这份为准。
    var selectedRange by remember(sessionId) {
        mutableStateOf(initialRange)
    }
    var showRawPicker by remember(sessionId) {
        mutableStateOf(locatedSpan == null)
    }
    var instruction by remember(sessionId) { mutableStateOf("") }

    // 只在打开新会话时清空旧预览；采纳写回新版（messageId 切换为新版本 id）时不重置状态
    LaunchedEffect(sessionId) {
        if (initialSelection != null) {
            vm.resetFix(messageId)
        } else {
            vm.ensureFixTarget(messageId)
        }
    }
    val fix = fixState.takeIf { it.messageId == messageId }
        ?: OracleVM.FixState(messageId = messageId)
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val bodyScrollState = rememberScrollState()

    // 生成完成出现改后预览时，收起焦点与软键盘并滚动到预览区；
    // key 用 `fix.preview != null` 而不是 `fix.preview` 字符串本身，避免用户手动编辑时每打一个字就被清焦点。
    val hasPreview = fix.preview != null
    LaunchedEffect(fix.running, hasPreview) {
        if (!fix.running && hasPreview) {
            focusManager.clearFocus(force = true)
            keyboardController?.hide()
            bodyScrollState.animateScrollTo(bodyScrollState.maxValue)
        }
    }

    // 采纳写回新版成功后直接关闭弹窗，回到原阅读位置
    LaunchedEffect(fix.applied) {
        if (fix.applied) {
            focusManager.clearFocus(force = true)
            keyboardController?.hide()
            onDismiss()
        }
    }

    // 采纳写回新版后，把原文框和选区同步到新版本里刚替换好的区间，方便继续微调或二次采纳
    LaunchedEffect(messageId, rawText, fix.appliedSpan) {
        val span = fix.appliedSpan
        val nextRange = if (fix.messageId == messageId && span != null) {
            TextRange(
                span.start.coerceIn(0, rawText.length),
                span.end.coerceIn(0, rawText.length),
            )
        } else {
            TextRange(
                selectedRange.min.coerceIn(0, rawText.length),
                selectedRange.max.coerceIn(0, rawText.length),
            )
        }
        selectedRange = nextRange
        fieldValue = TextFieldValue(text = rawText, selection = nextRange)
    }

    // 不管从哪条路关掉（点蒙版 / 点关闭 / 聊天页自己收），都把请求里的目标清掉
    DisposableEffect(Unit) {
        onDispose { SelectionFixRequest.close() }
    }

    val safeStart = selectedRange.min.coerceIn(0, rawText.length)
    val safeEnd = selectedRange.max.coerceIn(safeStart, rawText.length)
    val selectedLength = (safeEnd - safeStart).coerceAtLeast(0)
    val selectedExcerpt = remember(rawText, safeStart, safeEnd) {
        if (safeEnd > safeStart) rawText.substring(safeStart, safeEnd) else ""
    }
    // 手动校正模式下的可编辑文本；选区边界变化时同步刷新为新选中的原文
    var manualText by remember(sessionId, safeStart, safeEnd) {
        mutableStateOf(selectedExcerpt)
    }

    SheetOverlay(onDismiss = onDismiss) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            // 内容少就贴着底部收起来；内容多才顶到上限，中间那段自己滚
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = maxHeight * 0.92f)
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OracleSheetHeader(
                    icon = if (isManualMode) HugeIcons.Edit01 else HugeIcons.Sparkles,
                    title = if (isManualMode) "手动校正" else "AI校正",
                    subtitle = when {
                        isManualMode && selectedLength > 0 -> "已选 $selectedLength 字 · 手动修改后另存为一版，不覆盖原文"
                        isManualMode -> "长按下方正文划选需要修改的片段"
                        selectedLength > 0 -> "已选 $selectedLength 字 · 只替换这一段，原文另存一版"
                        else -> "长按下方正文划选片段，输入修改要求"
                    },
                    onDismiss = onDismiss,
                    trailing = if (selectedLength > 0) {
                        {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                            ) {
                                Text(
                                    text = "$selectedLength 字",
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                )
                            }
                        }
                    } else null,
                )

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .fillMaxWidth()
                        .verticalScroll(bodyScrollState),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (locateFailedOnOpen) {
                        Surface(
                            color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.55f),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = "未能自动定位到原文偏移（可能受显示正则影响），请在下方原文中手动划选。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            )
                        }
                    }

                    if (isManualMode) {
                        // 手动校正：直接呈现可编辑输入框，方便修改选中内容
                        if (selectedLength > 0) {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = "修改选中内容 · 原 $selectedLength 字 → 现 ${manualText.length} 字",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                        TextButton(
                                            onClick = { showRawPicker = !showRawPicker },
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                        ) {
                                            Text(
                                                text = if (showRawPicker) "收起原文" else "调整选区",
                                                style = MaterialTheme.typography.labelMedium,
                                            )
                                        }
                                    }
                                    OutlinedTextField(
                                        value = manualText,
                                        onValueChange = { manualText = it },
                                        placeholder = { Text("直接修改选中的正文内容（留空可删除此段）") },
                                        shape = RoundedCornerShape(12.dp),
                                        colors = OutlinedTextFieldDefaults.colors(
                                            unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                                            focusedContainerColor = MaterialTheme.colorScheme.surface,
                                            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                                        ),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 120.dp, max = 320.dp),
                                        textStyle = MaterialTheme.typography.bodySmall,
                                        minLines = 4,
                                    )
                                }
                            }
                        }
                    } else if (selectedLength > 0) {
                        // AI校正：已选片段摘要卡片，从气泡直接选字进来时一眼可见
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = "已选原文 · $selectedLength 字",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                    TextButton(
                                        onClick = { showRawPicker = !showRawPicker },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                    ) {
                                        Text(
                                            text = if (showRawPicker) "收起原文" else "调整选区",
                                            style = MaterialTheme.typography.labelMedium,
                                        )
                                    }
                                }
                                Text(
                                    text = selectedExcerpt,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = 120.dp)
                                        .verticalScroll(rememberScrollState()),
                                )
                            }
                        }
                    }

                    if (showRawPicker) {
                        OutlinedTextField(
                            value = fieldValue,
                            onValueChange = { value ->
                                // 只采纳"有实际选区"的变更；塌成光标时不覆盖已选范围
                                if (value.selection.max > value.selection.min) {
                                    fieldValue = value
                                    selectedRange = value.selection
                                } else {
                                    fieldValue = value.copy(selection = selectedRange)
                                }
                            },
                            readOnly = true,
                            label = { Text("正文原文（长按划选）") },
                            shape = RoundedCornerShape(16.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                                unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 120.dp, max = 200.dp),
                            textStyle = MaterialTheme.typography.bodySmall,
                        )
                    }

                    if (!isManualMode) {
                        OutlinedTextField(
                            value = instruction,
                            onValueChange = { instruction = it },
                            enabled = !fix.running,
                            label = { Text("想怎么改？") },
                            placeholder = { Text("留空则按三道工序润色；也可写：动作写细一点、台词别太书面、按前文人设改…") },
                            shape = RoundedCornerShape(16.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                                unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                            ),
                            modifier = Modifier.fillMaxWidth(),
                            minLines = 2,
                        )
                    }

                    fix.error?.let {
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = it,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            )
                        }
                    }

                    if (!isManualMode) {
                        fix.preview?.let { fixed ->
                            Surface(
                                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f),
                                shape = RoundedCornerShape(16.dp),
                                border = BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.35f),
                                ),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = "改后内容（可点击手动修改）· ${fixed.length} 字（原 $selectedLength 字）",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        )
                                    }
                                    OutlinedTextField(
                                        value = fixed,
                                        onValueChange = { vm.updateFixPreview(it) },
                                        readOnly = fix.running,
                                        placeholder = { Text("可直接手动编辑校正后的内容") },
                                        shape = RoundedCornerShape(12.dp),
                                        colors = OutlinedTextFieldDefaults.colors(
                                            unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                                            focusedContainerColor = MaterialTheme.colorScheme.surface,
                                            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                                        ),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 100.dp, max = 240.dp),
                                        textStyle = MaterialTheme.typography.bodySmall,
                                        minLines = 3,
                                    )
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

                // ── 底部：固定 ──
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (isManualMode) {
                        if (manualText != selectedExcerpt) {
                            FilledTonalButton(onClick = { manualText = selectedExcerpt }) {
                                Icon(
                                    imageVector = HugeIcons.Refresh03,
                                    contentDescription = null,
                                    modifier = Modifier.size(ButtonDefaults.IconSize),
                                )
                                Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                                Text("恢复原文")
                            }
                        } else {
                            TextButton(onClick = onDismiss) { Text("关闭") }
                        }
                        Spacer(Modifier.weight(1f))
                        Button(
                            onClick = {
                                focusManager.clearFocus(force = true)
                                keyboardController?.hide()
                                vm.applyManualFix(messageId, safeStart, safeEnd, manualText)
                            },
                            enabled = selectedLength >= 1 && manualText != selectedExcerpt && !fix.applied,
                        ) {
                            Icon(
                                imageVector = HugeIcons.Tick01,
                                contentDescription = null,
                                modifier = Modifier.size(ButtonDefaults.IconSize),
                            )
                            Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                            Text("保存修改")
                        }
                    } else if (fix.running) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                Text("校正中…", style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    } else if (fix.preview == null) {
                        TextButton(onClick = onDismiss) { Text("关闭") }
                        Spacer(Modifier.weight(1f))
                        Button(
                            onClick = {
                                focusManager.clearFocus(force = true)
                                keyboardController?.hide()
                                vm.runFix(
                                    messageId = messageId,
                                    fullText = rawText,
                                    start = safeStart,
                                    end = safeEnd,
                                    instruction = instruction,
                                )
                            },
                            enabled = selectedLength >= 2,
                        ) {
                            Icon(
                                imageVector = HugeIcons.Sparkles,
                                contentDescription = null,
                                modifier = Modifier.size(ButtonDefaults.IconSize),
                            )
                            Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                            Text("开始校正")
                        }
                    } else {
                        FilledTonalButton(onClick = { vm.resetFix(messageId) }) {
                            Icon(
                                imageVector = HugeIcons.Refresh03,
                                contentDescription = null,
                                modifier = Modifier.size(ButtonDefaults.IconSize),
                            )
                            Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                            Text("退回重改")
                        }
                        Spacer(Modifier.weight(1f))
                        Button(
                            onClick = {
                                focusManager.clearFocus(force = true)
                                keyboardController?.hide()
                                vm.applyFix(messageId, safeStart, safeEnd)
                            },
                            enabled = fix.preview.isNotBlank() && selectedLength >= 1 && !fix.applied,
                        ) {
                            Icon(
                                imageVector = HugeIcons.Tick01,
                                contentDescription = null,
                                modifier = Modifier.size(ButtonDefaults.IconSize),
                            )
                            Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                            Text("采纳")
                        }
                    }
                }
            }
        }
    }
}
