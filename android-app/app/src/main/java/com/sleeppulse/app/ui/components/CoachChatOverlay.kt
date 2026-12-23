package com.sleeppulse.app.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.sleeppulse.app.domain.model.AdvisorChatMessage
import com.sleeppulse.app.ui.theme.AppTheme

/**
 * Full-screen in-Activity Coach Chat Overlay (replaces the old `Dialog` that suffered from
 * double IME padding & bottom clipping on Android OEM ROMs!).
 *
 * Layout insets contract:
 * - Top: `WindowInsets.statusBars` so the header NEVER slides under the camera cutout / status bar.
 * - Bottom: `WindowInsets.navigationBars.union(WindowInsets.ime)` so the composer sits flush
 *   above the gesture bar when closed AND pixel-flush on top of the keyboard when open (zero gap!).
 */
@Composable
fun CoachChatOverlay(
    wakeDate: String,
    providerBadge: String,
    messages: List<AdvisorChatMessage>,
    streamingDraft: String?,
    isSending: Boolean,
    onSendQuestion: (String) -> Unit,
    onClose: () -> Unit
) {
    BackHandler(onBack = onClose)

    val c = AppTheme.colors
    var inputText by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()
    val quickPrompts = remember {
        listOf(
            "今晚具体几点上床最好？",
            "下午喝杯茶/咖啡会影响今晚吗？",
            "今天适合跑步还是散步拉伸？",
            "怎么把我的深睡和 HRV 练上来？"
        )
    }

    val totalItems = messages.size + (if (streamingDraft != null || isSending) 1 else 0)
    LaunchedEffect(totalItems, streamingDraft?.length) {
        if (totalItems > 0) {
            runCatching { listState.animateScrollToItem(totalItems - 1) }
        }
    }

    fun submitCurrent() {
        val q = inputText.trim()
        if (q.isNotEmpty() && !isSending) {
            onSendQuestion(q)
            inputText = ""
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.background)
            .windowInsetsPadding(WindowInsets.statusBars)
            .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
    ) {
        // 1. Clean Top Header Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(c.surface)
                .padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onClose) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回", tint = c.inkPrimary)
            }
            Column(Modifier.weight(1f)) {
                Text("向睡眠教练追问", style = MaterialTheme.typography.titleMedium, color = c.inkPrimary)
                Text(
                    text = "参考 $wakeDate 及近 30 天真实数据 · $providerBadge",
                    style = MaterialTheme.typography.bodySmall,
                    color = c.inkMuted
                )
            }
        }
        HorizontalDivider(color = c.divider)

        // 2. Scrollable Message List + Live Streaming Draft Bubble
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (messages.isEmpty() && streamingDraft == null && !isSending) {
                item(key = "welcome_hint") {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = c.surfaceElevated,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("你可以像问私教一样直接问我：", style = MaterialTheme.typography.titleSmall, color = c.inkPrimary)
                            Text(
                                "例如：「为什么我昨晚睡够了还是困？」、「明天要早起出差今晚几点睡？」或点下方快捷问题直接发。",
                                style = MaterialTheme.typography.bodySmall,
                                color = c.inkSecondary
                            )
                        }
                    }
                }
            }

            items(messages, key = { it.id }) { msg ->
                ChatBubble(isUser = msg.role == "USER", content = msg.content, isStreaming = false)
            }

            if (isSending || streamingDraft != null) {
                item(key = "streaming_draft") {
                    val liveText = streamingDraft.orEmpty()
                    if (liveText.isBlank()) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(16.dp))
                                .background(c.surfaceElevated)
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = c.accentSage)
                            Text("教练正在核对你的近 30 天睡眠基线…", style = MaterialTheme.typography.bodySmall, color = c.inkSecondary)
                        }
                    } else {
                        ChatBubble(isUser = false, content = liveText, isStreaming = true)
                    }
                }
            }
        }

        // 3. Compact Quick-Prompt Row
        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .background(c.background)
                .padding(vertical = 6.dp),
            contentPadding = PaddingValues(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(quickPrompts) { prompt ->
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = c.surface,
                    modifier = Modifier.clickable(enabled = !isSending) { onSendQuestion(prompt) }
                ) {
                    Text(
                        text = prompt,
                        style = MaterialTheme.typography.labelMedium,
                        color = c.inkPrimary,
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp)
                    )
                }
            }
        }

        HorizontalDivider(color = c.divider)

        // 4. Bottom Input Composer (always crisp, never clipped, sits flush on IME!)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(c.surfaceElevated)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = inputText,
                onValueChange = { inputText = it },
                placeholder = { Text("输入你的睡眠、作息或运动疑问…", style = MaterialTheme.typography.bodyMedium, color = c.inkMuted) },
                modifier = Modifier.weight(1f),
                maxLines = 4,
                shape = RoundedCornerShape(18.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = c.background,
                    unfocusedContainerColor = c.background,
                    focusedBorderColor = c.accentSage,
                    unfocusedBorderColor = c.divider,
                    focusedTextColor = c.inkPrimary,
                    unfocusedTextColor = c.inkPrimary
                ),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { submitCurrent() })
            )
            Surface(
                shape = CircleShape,
                color = if (inputText.isNotBlank() && !isSending) c.accentSage else c.divider,
                modifier = Modifier
                    .size(44.dp)
                    .clickable(enabled = inputText.isNotBlank() && !isSending) { submitCurrent() }
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (isSending) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = c.surfaceElevated)
                    } else {
                        Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = "发送", tint = c.surfaceElevated, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatBubble(isUser: Boolean, content: String, isStreaming: Boolean) {
    val c = AppTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
    ) {
        Surface(
            shape = RoundedCornerShape(
                topStart = 18.dp,
                topEnd = 18.dp,
                bottomStart = if (isUser) 18.dp else 6.dp,
                bottomEnd = if (isUser) 6.dp else 18.dp
            ),
            color = if (isUser) c.surfaceSage else c.surfaceElevated,
            modifier = Modifier.widthIn(max = 310.dp)
        ) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                if (isUser) {
                    Text(text = content, style = MaterialTheme.typography.bodyMedium, color = c.inkPrimary)
                } else {
                    RichMarkdownText(markdown = content, textColor = c.inkPrimary)
                    if (isStreaming) {
                        Spacer(Modifier.height(4.dp))
                        Text("正在输出…", style = MaterialTheme.typography.labelMedium, color = c.accentSageDark, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }
}
