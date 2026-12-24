package com.papergomoku.v3.pages

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.papergomoku.llm.ModelCatalog
import com.papergomoku.v3.analysis.AnalysisController
import com.papergomoku.v3.chat.ChatController
import com.papergomoku.v3.chat.ChatMessage
import com.papergomoku.v3.components.PaperCard
import com.papergomoku.v3.components.PaperIcon
import com.papergomoku.v3.components.PaperIconKind
import com.papergomoku.v3.components.PaperPrimaryButton
import com.papergomoku.v3.match.MatchController
import com.papergomoku.v3.theme.PaperRadii
import com.papergomoku.v3.theme.PaperTheme

/**
 * 全屏「问棋」页：直接复用真实 ChatController + 本地模型 + 多轮上下文。
 * 输入区随键盘上移，底部导航在本页隐藏；预测性返回与顶部返回按钮共享 Shell 同一条状态机。
 */
@Composable
fun ChatPage(
    controller: ChatController,
    matchController: MatchController,
    analysisController: AnalysisController,
    onClose: () -> Unit,
    onOpenModels: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = PaperTheme.colors
    val density = LocalDensity.current
    val compact = density.fontScale > 1.15f
    val ui = controller.ui
    val matchUi = matchController.ui
    var pickerOpen by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    LaunchedEffect(Unit) { controller.refreshModels() }
    LaunchedEffect(ui.messages.size, ui.generating, ui.error) {
        if (ui.messages.isNotEmpty() || ui.generating || ui.error != null) {
            // 等新消息完成一次布局后再滚到底，避免首帧 totalItemsCount 仍是旧值。
            withFrameNanos { }
            val last = listState.layoutInfo.totalItemsCount - 1
            if (last >= 0) listState.animateScrollToItem(last)
        }
    }

    val currentState = matchController.snapshotForChat()
    val analysisSnapshot = analysisController.snapshotForChat()
    val matchingAnalysis = if (analysisSnapshot.serialize() == currentState.serialize()) {
        analysisController.resultForChat()
    } else null
    val selectedSpec = ui.selectedModelId?.let { ModelCatalog.byId(it) }
    val selectedChatName = selectedSpec?.let { spec ->
        when (spec.id) {
            ModelCatalog.QWEN_ID -> "Qwen 1.5B"
            ModelCatalog.DEEPSEEK_ID -> "DeepSeek R1 1.5B"
            ModelCatalog.MINICPM_ID -> "MiniCPM4 0.5B"
            else -> spec.displayName
        }
    }
    val noModel = ui.readyModelIds.isEmpty()
    val generationStatus = when {
        ui.generating -> ui.status.ifBlank { "正在本地推理…" }
        else -> ""
    }

    fun sendQuestion(text: String) {
        pickerOpen = false
        controller.send(
            question = text,
            state = currentState,
            tier = matchUi.proTier,
            matchRecommendation = matchUi.recommendation,
            analysisResult = matchUi.proResult ?: matchingAnalysis,
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .testTag("chat_page"),
    ) {
        // ---------------- 顶栏 ----------------
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(start = 8.dp, end = 12.dp, top = 6.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = LocalIndication.current,
                        role = Role.Button,
                        onClick = onClose,
                    )
                    .semantics { contentDescription = "返回" },
                contentAlignment = Alignment.Center,
            ) {
                PaperIcon(
                    kind = PaperIconKind.CHEVRON,
                    modifier = Modifier.size(22.dp).rotate(180f),
                    tint = colors.textPrimary,
                )
            }
            Column(modifier = Modifier.weight(1f).padding(start = 2.dp)) {
                Text(
                    text = "问棋",
                    style = PaperTheme.type.title.copy(fontSize = 20.sp, lineHeight = 25.sp, fontWeight = FontWeight.Bold),
                    color = colors.textPrimary,
                    maxLines = 1,
                )
                Text(
                    text = when {
                        noModel -> "本地模型未安装"
                        selectedSpec != null -> "本地 AI 助手"
                        else -> "本地 AI 助手"
                    },
                    style = PaperTheme.type.caption.copy(fontSize = 11.sp, lineHeight = 14.sp),
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (ui.messages.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .defaultMinSize(minWidth = 56.dp, minHeight = 40.dp)
                        .clip(PaperRadii.pill)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = LocalIndication.current,
                            role = Role.Button,
                            onClick = {
                                pickerOpen = false
                                controller.clearConversation()
                            },
                        )
                        .padding(horizontal = 10.dp)
                        .semantics { contentDescription = "新对话" },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "新对话",
                        style = PaperTheme.type.caption.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.accent,
                        maxLines = 1,
                    )
                }
            }
        }

        // ---------------- 模型与棋局上下文条 ----------------
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 36.dp)
                    .clip(PaperRadii.pill)
                    .background(colors.surface)
                    .border(1.dp, colors.hairline, PaperRadii.pill)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = LocalIndication.current,
                        role = Role.Button,
                        onClick = { pickerOpen = !pickerOpen },
                    )
                    .padding(horizontal = 10.dp, vertical = 6.dp)
                    .semantics { contentDescription = "选择本地模型" },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .background(if (noModel) colors.textTertiary else colors.accent, CircleShape),
                )
                Spacer(Modifier.width(7.dp))
                Text(
                    text = selectedSpec?.roleShort?.let { "$it · $selectedChatName" }
                        ?: "选择本地模型",
                    style = PaperTheme.type.caption.copy(fontWeight = FontWeight.Medium),
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                PaperIcon(
                    kind = if (pickerOpen) PaperIconKind.CHEVRON_DOWN else PaperIconKind.CHEVRON,
                    modifier = Modifier.size(12.dp).then(if (pickerOpen) Modifier.rotate(180f) else Modifier),
                    tint = colors.textSecondary,
                )
            }
            Row(
                modifier = Modifier.heightIn(min = 36.dp).padding(horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${currentState.cols}×${currentState.rows} · 第 ${currentState.history.size} 手",
                    style = PaperTheme.type.caption.copy(fontSize = 11.sp),
                    color = colors.textSecondary,
                    maxLines = 1,
                )
            }
        }

        AnimatedVisibility(
            visible = pickerOpen,
            enter = expandVertically(tween(180)) + fadeIn(tween(140)),
            exit = shrinkVertically(tween(160)) + fadeOut(tween(100)),
        ) {
            ModelPickerPanel(
                readyIds = ui.readyModelIds,
                selectedId = ui.selectedModelId,
                onSelect = {
                    controller.selectModel(it)
                    pickerOpen = false
                },
                onManageModels = {
                    pickerOpen = false
                    onOpenModels()
                },
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }

        // ---------------- 消息列表 ----------------
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .testTag("chat_messages"),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (ui.messages.isEmpty()) {
                item(key = "welcome") {
                    ChatWelcome(
                        compact = compact,
                        noModel = noModel,
                        onSuggestion = { sendQuestion(it) },
                        onOpenModels = onOpenModels,
                    )
                }
            }
            itemsIndexed(
                items = ui.messages,
                key = { index, message -> "msg-$index-${message.timestampMs}-${message.role}" },
            ) { _, message ->
                ChatMessageItem(message)
            }
            if (ui.generating) {
                item(key = "typing") {
                    ChatTypingIndicator(selectedChatName ?: "本地模型")
                }
            }
            ui.error?.let { error ->
                item(key = "error") {
                    ChatErrorCard(
                        message = error,
                        showModelAction = noModel || error.contains("模型"),
                        onOpenModels = onOpenModels,
                        onRetry = { if (ui.input.isNotBlank() && !ui.generating) sendQuestion(ui.input) },
                    )
                }
            }
            item(key = "bottom-anchor") { Spacer(Modifier.height(2.dp)) }
        }

        // ---------------- 实时状态 + 输入区 ----------------
        if (generationStatus.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ChatPulseDot(color = colors.accent)
                Spacer(Modifier.width(7.dp))
                Text(
                    text = generationStatus,
                    style = PaperTheme.type.caption.copy(fontSize = 11.sp),
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        ChatComposer(
            value = ui.input,
            onValueChange = controller::updateInput,
            canSend = !ui.generating && ui.input.isNotBlank() && !noModel,
            generating = ui.generating,
            noModel = noModel,
            onSend = {
                val text = ui.input
                if (text.isNotBlank()) sendQuestion(text)
            },
            onStop = { controller.stop() },
            onOpenModels = onOpenModels,
        )
    }
}

@Composable
private fun ModelPickerPanel(
    readyIds: List<String>,
    selectedId: String?,
    onSelect: (String) -> Unit,
    onManageModels: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = PaperTheme.colors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(PaperRadii.cardSmall)
            .background(colors.surface)
            .border(1.dp, colors.hairline, PaperRadii.cardSmall)
            .padding(vertical = 4.dp),
    ) {
        ModelCatalog.models.forEach { spec ->
            val ready = spec.id in readyIds
            val selected = spec.id == selectedId
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 52.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = LocalIndication.current,
                        enabled = ready,
                        role = Role.RadioButton,
                        onClick = { onSelect(spec.id) },
                    )
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = spec.displayName,
                        style = PaperTheme.type.label.copy(fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium),
                        color = if (ready) colors.textPrimary else colors.textTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (ready) "${spec.role} · 已安装并校验" else "${spec.role} · 未下载",
                        style = PaperTheme.type.caption.copy(fontSize = 11.sp),
                        color = if (ready) colors.textSecondary else colors.textTertiary,
                        maxLines = 1,
                    )
                }
                if (selected) {
                    PaperIcon(PaperIconKind.CHECK, Modifier.size(18.dp), tint = colors.accent)
                } else if (!ready) {
                    Text(
                        text = "去安装",
                        style = PaperTheme.type.caption.copy(fontWeight = FontWeight.Medium),
                        color = colors.accent,
                    )
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(colors.hairline))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 44.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = LocalIndication.current,
                    role = Role.Button,
                    onClick = onManageModels,
                )
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("模型与下载管理", style = PaperTheme.type.caption, color = colors.accent)
            PaperIcon(PaperIconKind.CHEVRON, Modifier.size(13.dp), tint = colors.accent)
        }
    }
}

@Composable
private fun ChatWelcome(
    compact: Boolean,
    noModel: Boolean,
    onSuggestion: (String) -> Unit,
    onOpenModels: () -> Unit,
) {
    val colors = PaperTheme.colors
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = if (compact) 8.dp else 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            modifier = Modifier
                .size(46.dp)
                .background(colors.recommendSoft, RoundedCornerShape(15.dp)),
            contentAlignment = Alignment.Center,
        ) {
            PaperIcon(PaperIconKind.CHAT, Modifier.size(24.dp), tint = colors.onRecommendSoft)
        }
        Text(
            text = "把棋盘上的疑问\n交给本地 AI",
            style = PaperTheme.type.display.copy(fontSize = if (compact) 24.sp else 27.sp, lineHeight = 34.sp),
            color = colors.textPrimary,
        )
        Text(
            text = "它能看到当前棋盘、最近一手和已完成的引擎结果；推理全程在本机离线完成。",
            style = PaperTheme.type.body,
            color = colors.textSecondary,
        )

        if (noModel) {
            PaperCard(
                shape = PaperRadii.cardSmall,
                containerColor = colors.recommendSoft.copy(alpha = 0.72f),
                showBorder = false,
                padding = PaddingValues(14.dp),
            ) {
                Text(
                    text = "还没有可用的本地模型",
                    style = PaperTheme.type.label.copy(fontWeight = FontWeight.Bold),
                    color = colors.onRecommendSoft,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "问棋不会用假消息代替。请先到「模型」页下载 Qwen2.5、DeepSeek 或 MiniCPM 并完成校验。",
                    style = PaperTheme.type.caption,
                    color = colors.onRecommendSoft.copy(alpha = 0.86f),
                )
                Spacer(Modifier.height(10.dp))
                PaperPrimaryButton(
                    text = "去模型页安装",
                    onClick = onOpenModels,
                    modifier = Modifier.fillMaxWidth(),
                    leadingIcon = PaperIconKind.MODELS,
                )
            }
        } else {
            Spacer(Modifier.height(2.dp))
            Text(
                text = "试着这样问",
                style = PaperTheme.type.caption.copy(fontWeight = FontWeight.SemiBold),
                color = colors.textSecondary,
            )
            val prompts = listOf(
                "解释当前局面" to "用简单的话说明现在的攻防重点。",
                "这步之后怎么下？" to "当前轮到我，下一步最该注意什么？",
                "对手可能怎么应对？" to "对手最可能的两种回应是什么？",
                "引擎为什么推荐这里？" to "结合已有引擎结果解释原因。",
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                prompts.chunked(2).forEach { rowPrompts ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        rowPrompts.forEach { (label, question) ->
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(15.dp))
                                    .background(colors.surface)
                                    .border(1.dp, colors.hairline, RoundedCornerShape(15.dp))
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = LocalIndication.current,
                                        role = Role.Button,
                                        onClick = { onSuggestion(question) },
                                    )
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                Text(
                                    text = label,
                                    style = PaperTheme.type.caption.copy(fontWeight = FontWeight.Medium, lineHeight = 17.sp),
                                    color = colors.textPrimary,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatMessageItem(message: ChatMessage) {
    val colors = PaperTheme.colors
    val isUser = message.role == "user"
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start,
    ) {
        if (isUser) {
            Box(
                modifier = Modifier
                    .widthIn(max = 284.dp)
                    .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 6.dp))
                    .background(colors.accent)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
                Text(
                    text = message.text,
                    style = PaperTheme.type.body.copy(lineHeight = 21.sp),
                    color = colors.onAccent,
                )
            }
        } else {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .background(colors.accentSoft, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        PaperIcon(PaperIconKind.CHAT, Modifier.size(13.dp), tint = colors.accent)
                    }
                    Spacer(Modifier.width(7.dp))
                    Text(
                        text = if (message.proactive) "主动点评 · ${message.modelName ?: "本地模型"}" else (message.modelName ?: "本地 AI"),
                        style = PaperTheme.type.caption.copy(fontWeight = FontWeight.SemiBold, fontSize = 11.sp),
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(6.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 20.dp))
                        .background(colors.surface)
                        .border(1.dp, colors.hairline, RoundedCornerShape(topStart = 6.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 20.dp))
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                ) {
                    Text(
                        text = message.text,
                        style = PaperTheme.type.body.copy(lineHeight = 22.sp),
                        color = colors.textPrimary,
                    )
                }
                if (!message.meta.isNullOrBlank()) {
                    Spacer(Modifier.height(5.dp))
                    Text(
                        text = message.meta,
                        style = PaperTheme.type.caption.copy(fontSize = 10.sp, lineHeight = 14.sp),
                        color = colors.textTertiary,
                    )
                }
            }
        }
    }
}

@Composable
private fun ChatTypingIndicator(modelName: String) {
    val colors = PaperTheme.colors
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ChatPulseDot(color = colors.accent)
            Spacer(Modifier.width(7.dp))
            Text(
                text = "$modelName 正在本地推理",
                style = PaperTheme.type.caption.copy(fontWeight = FontWeight.SemiBold, fontSize = 11.sp),
                color = colors.textSecondary,
            )
        }
        Spacer(Modifier.height(7.dp))
        Row(
            modifier = Modifier
                .widthIn(min = 70.dp)
                .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 20.dp))
                .background(colors.surface)
                .border(1.dp, colors.hairline, RoundedCornerShape(topStart = 6.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 20.dp))
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            repeat(3) { index ->
                val transition = rememberInfiniteTransition(label = "typing-$index")
                val alpha by transition.animateFloat(
                    initialValue = 0.25f,
                    targetValue = 1f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(durationMillis = 650, delayMillis = index * 160),
                        repeatMode = RepeatMode.Reverse,
                    ),
                    label = "typingAlpha-$index",
                )
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .background(colors.accent.copy(alpha = alpha), CircleShape),
                )
            }
        }
    }
}

@Composable
private fun ChatPulseDot(color: Color) {
    val transition = rememberInfiniteTransition(label = "pulseDot")
    val alpha by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(animation = tween(760), repeatMode = RepeatMode.Reverse),
        label = "pulseDotAlpha",
    )
    Box(Modifier.size(6.dp).background(color.copy(alpha = alpha), CircleShape))
}

@Composable
private fun ChatErrorCard(
    message: String,
    showModelAction: Boolean,
    onOpenModels: () -> Unit,
    onRetry: () -> Unit,
) {
    val colors = PaperTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(PaperRadii.input)
            .background(colors.dangerSoft)
            .padding(horizontal = 14.dp, vertical = 11.dp),
    ) {
        Text(
            text = message,
            style = PaperTheme.type.caption.copy(lineHeight = 18.sp),
            color = colors.danger,
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            if (showModelAction) {
                Text(
                    text = "去模型页",
                    style = PaperTheme.type.caption.copy(fontWeight = FontWeight.Bold),
                    color = colors.accent,
                    modifier = Modifier
                        .clip(PaperRadii.pill)
                        .clickable(onClick = onOpenModels)
                        .padding(horizontal = 4.dp, vertical = 3.dp),
                )
            }
            Text(
                text = "重试",
                style = PaperTheme.type.caption.copy(fontWeight = FontWeight.Bold),
                color = colors.accent,
                modifier = Modifier
                    .clip(PaperRadii.pill)
                    .clickable(onClick = onRetry)
                    .padding(horizontal = 4.dp, vertical = 3.dp),
            )
        }
    }
}

@Composable
private fun ChatComposer(
    value: String,
    onValueChange: (String) -> Unit,
    canSend: Boolean,
    generating: Boolean,
    noModel: Boolean,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onOpenModels: () -> Unit,
) {
    val colors = PaperTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.canvas)
            .navigationBarsPadding()
            .imePadding(),
    ) {
        if (noModel) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "未安装本地模型，暂时不能提问",
                    style = PaperTheme.type.caption.copy(fontSize = 11.sp),
                    color = colors.textSecondary,
                )
                Text(
                    text = "去模型页",
                    style = PaperTheme.type.caption.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                    color = colors.accent,
                    modifier = Modifier
                        .clip(PaperRadii.pill)
                        .clickable(onClick = onOpenModels)
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 10.dp)
                .clip(RoundedCornerShape(26.dp))
                .background(colors.surface)
                .border(1.dp, colors.hairline, RoundedCornerShape(26.dp))
                .padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 40.dp, max = 112.dp)
                    .padding(vertical = 9.dp)
                    .testTag("chat_input"),
                enabled = !noModel,
                textStyle = PaperTheme.type.body.copy(color = colors.textPrimary, lineHeight = 20.sp),
                cursorBrush = SolidColor(colors.accent),
                maxLines = 4,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { if (canSend) onSend() }),
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (value.isEmpty()) {
                            Text(
                                text = if (noModel) "请先安装本地模型" else "问当前棋局，比如：这步怎么下？",
                                style = PaperTheme.type.body.copy(fontSize = 14.sp),
                                color = colors.textTertiary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        inner()
                    }
                },
            )
            Spacer(Modifier.width(6.dp))
            val active = generating || canSend
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(if (active) colors.accent else colors.surfaceMuted)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        enabled = active,
                        role = Role.Button,
                        onClick = { if (generating) onStop() else onSend() },
                    )
                    .semantics {
                        contentDescription = if (generating) "停止生成" else "发送"
                    },
                contentAlignment = Alignment.Center,
            ) {
                PaperIcon(
                    kind = if (generating) PaperIconKind.STOP else PaperIconKind.SEND,
                    modifier = Modifier.size(18.dp),
                    tint = if (active) colors.onAccent else colors.textTertiary,
                )
            }
        }
    }
}
