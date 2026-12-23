package com.sleeppulse.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sleeppulse.app.ui.theme.AppTheme

enum class GlossaryTopic(
    val titleZh: String,
    val analogyZh: String,
    val actionTipZh: String
) {
    READINESS_AND_HRV(
        titleZh = "什么是「恢复指数 0–100」和「HRV」？",
        analogyZh = "就像手机电池健康度：佳眠把你昨晚睡眠时长、HRV（身体抗压弹性）、静息心率、心率形态、体温偏移和打鼾合并成 0–100 分，只和你自己过去 21–30 天正常基线比，不和别人比。",
        actionTipZh = "怎么看：🟢 80+ 放心冲；🟡 65–79 稳节奏；🟠 50–64 降强度早点睡；🔴 <50 专心回血别硬扛。"
    ),
    SYMPTOM_RADAR(
        titleZh = "什么是「身体异常雷达」？",
        analogyZh = "当你还没发烧或流鼻涕前 1–2 天，体温偏移、静息心率、呼吸频率和 HRV 往往已经同时拉响警报。雷达一旦连续捕捉到 2 项以上偏移，就会提前提醒你「小心受凉或过度疲劳」。",
        actionTipZh = "怎么应对：看到轻度/明显预警时，当天取消剧烈训练、多喝温水早睡 30 分钟，常常能把小感冒压回去。"
    ),
    HR_CURVE_AND_FALSE_HIGH(
        titleZh = "什么是「夜间心率形态」和「假高分」？",
        analogyZh = "最健康的夜间心率像「吊床」：刚睡下不久就降到最低点，后半夜平缓回升。如果睡前吃撑、喝酒或晚练，心率会整夜「缓降」，前 3 小时身体电量充得像龟速——手表打 80 分人却头沉没劲，就是假高分。",
        actionTipZh = "怎么改：睡前 3 小时不吃撑、少沾酒、不剧烈运动，把前半夜黄金回血窗还给身体。"
    ),
    SLEEP_DEBT_AND_SRI(
        titleZh = "什么是「睡眠债」和「作息规律度 SRI」？",
        analogyZh = "睡眠债像信用卡欠账（昨天少睡比一周前影响大得多，好睡和午休能慢慢还）；SRI（0–100）衡量你每天入睡/起床时间稳不稳。规律度高的人，比睡得久但乱睡的人精力更稳。",
        actionTipZh = "怎么改：不要靠周末赖床 3 小时补觉，连续 2–3 晚早睡 30 分钟 + 固定起床时间最有效。"
    ),
    SNORE_AND_OSA(
        titleZh = "本地 YAMNet 鼾声与「呼吸停顿筛查」是什么？",
        analogyZh = "手机端内置了 Google 开源声学神经网络 YAMNet + 频谱算法，离线就能过滤风扇、车声、翻身，只保留真鼾声，并识别「静默 ≥10 秒后突然大口喘气」的高危呼吸停顿，再和手表血氧/惊醒时间对齐。",
        actionTipZh = "注意：本工具不做医疗诊断。如果反复检出高呼吸风险或停顿喘气，可一键导出就诊摘要带去医院睡眠科做 PSG 检查。"
    ),
    DAYTIME_LOAD(
        titleZh = "「昨日白天消耗」和「AI 多引擎」怎么用？",
        analogyZh = "不只跑步算累！走路步数、爬楼、开会压力掉电和正式运动都会算进昨日消耗（没运动绝不会乱判跑步）。AI 教练支持你自己的 Gemini（代理或直连），也支持 DeepSeek、通义千问 Qwen、MiniMax、OpenAI 等任意接口。",
        actionTipZh = "在右上角「设置」里随时切换 AI 引擎，每个平台的密钥都单独用手机硬件 Keystore 加密保存，互不覆盖。"
    )
}

@Composable
fun HealthGlossaryDialog(
    initialTopic: GlossaryTopic? = null,
    onDismiss: () -> Unit
) {
    val colors = AppTheme.colors
    val topics = GlossaryTopic.entries
    val listState = rememberLazyListState()

    LaunchedEffect(initialTopic) {
        initialTopic?.let { t ->
            val idx = topics.indexOf(t)
            if (idx >= 0) listState.scrollToItem(idx)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.background,
        icon = { Icon(Icons.AutoMirrored.Rounded.HelpOutline, null, tint = colors.accentSageDark, modifier = Modifier.size(26.dp)) },
        title = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("1 分钟看懂这些词（全大白话）", style = MaterialTheme.typography.titleMedium, color = colors.inkPrimary)
                Text("不需要懂医学或健身，看日常比喻就行", style = MaterialTheme.typography.bodySmall, color = colors.inkMuted)
            }
        },
        text = {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxWidth().heightIn(max = 430.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(topics, key = { it.name }) { topic ->
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = if (topic == initialTopic) colors.surfaceSage else colors.surfaceElevated
                    ) {
                        Column(Modifier.padding(14.dp)) {
                            Text(topic.titleZh, style = MaterialTheme.typography.titleSmall, color = colors.accentSageDark, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(6.dp))
                            Text(topic.analogyZh, style = MaterialTheme.typography.bodyMedium, color = colors.inkPrimary)
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = topic.actionTipZh,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.accentSageDark,
                                modifier = Modifier.fillMaxWidth()
                                    .background(colors.surfaceSage.copy(alpha = 0.65f), RoundedCornerShape(10.dp))
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("明白啦", color = colors.accentSageDark, fontWeight = FontWeight.SemiBold)
            }
        }
    )
}
