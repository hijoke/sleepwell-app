package com.sleeppulse.app.engine

import com.sleeppulse.app.domain.model.MicroTag
import com.sleeppulse.app.domain.model.StandardTagType
import com.sleeppulse.app.domain.model.TagSource
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID

/**
 * Local zero-latency natural language micro-tag parser.
 *
 * Example:
 *   "15:30 冰美式 21点吃撑 换低枕"
 * Parses into:
 *   1. { eventTime: "15:30", tagType: CAFFEINE, displayLabel: "咖啡因 · 冰美式" }
 *   2. { eventTime: "21:00", tagType: LATE_HEAVY_MEAL, displayLabel: "宵夜/吃撑 · 吃撑" }
 *   3. { eventTime: null,    tagType: PILLOW_CHANGE, displayLabel: "换枕头/调高度 · 换低枕" }
 */
object MicroTagParser {

    // Matches optional period prefix + hour + (:mm | 点半 | 点mm | 点 | 时mm | 时)
    private val TIME_TOKEN_REGEX = Regex(
        """(凌晨|早上|上午|中午|下午|傍晚|晚上|夜里)?\s*(\d{1,2})\s*(?:[:：](\d{1,2})|[点时](半|(\d{1,2})分?)?)"""
    )

    private val CLAUSE_SPLIT_REGEX = Regex("""[,，;；、\n]+""")

    private data class KeywordRule(
        val type: StandardTagType,
        val keywords: List<String>
    )

    private val KEYWORD_RULES = listOf(
        KeywordRule(
            StandardTagType.CAFFEINE,
            listOf(
                "咖啡", "美式", "拿铁", "澳白", "浓缩", "冷萃", "摩卡", "卡布", "生椰",
                "奶茶", "乌龙茶", "绿茶", "红茶", "抹茶", "浓茶", "茶", "红牛", "魔爪",
                "可乐", "caffeine", "coffee", "latte", "espresso", "americano", "tea"
            )
        ),
        KeywordRule(
            StandardTagType.ALCOHOL,
            listOf(
                "酒", "啤酒", "红酒", "白酒", "威士忌", "清酒", "微醺", "小酌", "精酿",
                "鸡尾酒", "醉", "alcohol", "beer", "wine", "whisky", "drink"
            )
        ),
        KeywordRule(
            StandardTagType.LATE_HEAVY_MEAL,
            listOf(
                "吃撑", "宵夜", "夜宵", "大餐", "火锅", "烧烤", "晚饭晚", "晚餐晚",
                "吃太晚", "吃太饱", "吃撑了", "胀气", "炸鸡", "甜食", "heavy meal", "late meal"
            )
        ),
        KeywordRule(
            StandardTagType.LATE_WORKOUT,
            listOf(
                "夜跑", "晚间运动", "晚练", "健身", "撸铁", "力量训练", "间歇跑", "高强度",
                "打球", "羽毛球", "篮球", "骑行", "跑步", "运动", "hiit", "workout", "run", "gym"
            )
        ),
        KeywordRule(
            StandardTagType.PILLOW_CHANGE,
            listOf(
                "枕", "低枕", "高枕", "乳胶枕", "记忆枕", "枕头", "调高度", "床垫",
                "侧睡", "仰睡", "pillow"
            )
        ),
        KeywordRule(
            StandardTagType.NASAL_CONGESTION_DRY,
            listOf(
                "鼻塞", "鼻炎", "流鼻涕", "感冒", "干燥", "加湿器", "空调干", "喉咙干",
                "花粉", "过敏", "通气鼻贴", "nasal", "dry"
            )
        ),
        KeywordRule(
            StandardTagType.MENTAL_OVERLOAD,
            listOf(
                "脑力过载", "加班", "熬夜工作", "焦虑", "压力大", "刷手机", "蓝光", "吵架",
                "开会", "写代码", "亢奋", "思绪多", "失眠", "stress", "overload", "screen"
            )
        ),
        KeywordRule(
            StandardTagType.NECK_STIFF_DRY_MOUTH,
            listOf(
                "肩颈", "落枕", "脖子酸", "颈酸", "口干", "咽干", "头痛", "头沉",
                "胸闷", "打鼾重", "stiff neck", "dry mouth"
            )
        )
    )

    fun parseLine(
        input: String,
        date: LocalDate = LocalDate.now(),
        zoneId: ZoneId = ZoneId.systemDefault(),
        nowEpochMs: Long = System.currentTimeMillis()
    ): List<MicroTag> {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return emptyList()

        // First split by punctuation, then smart-segment space-separated phrases preserving time-attached phrases
        val segments = mutableListOf<String>()
        for (clause in CLAUSE_SPLIT_REGEX.split(trimmed)) {
            val cleanClause = clause.trim()
            if (cleanClause.isEmpty()) continue
            segments.addAll(splitSpaceTokensPreservingTime(cleanClause))
        }

        return segments.mapNotNull { seg ->
            parseSingleSegment(seg, date, zoneId, nowEpochMs)
        }
    }

    /**
     * Splits `"15:30 冰美式 21点吃撑 换低枕"` into:
     *   ["15:30 冰美式", "21点吃撑", "换低枕"]
     * Keeps a standalone time token merged with the immediately following text token.
     */
    private fun splitSpaceTokensPreservingTime(clause: String): List<String> {
        val rawParts = clause.split(Regex("""\s+""")).filter { it.isNotBlank() }
        if (rawParts.size <= 1) return rawParts

        val merged = mutableListOf<String>()
        var i = 0
        while (i < rawParts.size) {
            val current = rawParts[i]
            val fullMatch = TIME_TOKEN_REGEX.matchEntire(current)
            if (fullMatch != null && i + 1 < rawParts.size) {
                // Combine standalone time token ("15:30") with the next token ("冰美式")
                merged.add("$current ${rawParts[i + 1]}")
                i += 2
            } else {
                merged.add(current)
                i += 1
            }
        }
        return merged
    }

    private fun parseSingleSegment(
        segment: String,
        date: LocalDate,
        zoneId: ZoneId,
        nowEpochMs: Long
    ): MicroTag? {
        val clean = segment.trim()
        if (clean.isEmpty()) return null

        val timeMatch = TIME_TOKEN_REGEX.find(clean)
        val parsedTime: LocalTime? = timeMatch?.let { parseLocalTime(it) }
        val eventTimeStr: String? = parsedTime?.let {
            String.format("%02d:%02d", it.hour, it.minute)
        }

        val textWithoutTime = if (timeMatch != null) {
            clean.removeRange(timeMatch.range).trim()
        } else {
            clean
        }

        val tagType = classifyTagType(textWithoutTime.ifEmpty { clean })
        val detail = textWithoutTime.ifEmpty { tagType.defaultLabelZh }
        val displayLabel = if (tagType == StandardTagType.CUSTOM) {
            detail
        } else if (detail == tagType.defaultLabelZh) {
            tagType.defaultLabelZh
        } else {
            "${tagType.defaultLabelZh} · $detail"
        }

        val eventEpochMs = if (parsedTime != null) {
            date.atTime(parsedTime).atZone(zoneId).toInstant().toEpochMilli()
        } else {
            nowEpochMs
        }

        return MicroTag(
            id = UUID.randomUUID().toString(),
            date = date.toString(),
            eventTime = eventTimeStr,
            eventEpochMs = eventEpochMs,
            tagType = tagType,
            displayLabel = displayLabel,
            rawText = clean,
            source = TagSource.NATURAL_LANGUAGE,
            createdAtEpochMs = nowEpochMs
        )
    }

    private fun parseLocalTime(match: MatchResult): LocalTime? {
        val period = match.groupValues[1]
        var hour = match.groupValues[2].toIntOrNull() ?: return null
        val colonMin = match.groupValues[3]
        val chineseMinPart = match.groupValues[4]
        val chineseDigitsMin = match.groupValues[5]

        val minute = when {
            colonMin.isNotEmpty() -> colonMin.toIntOrNull() ?: 0
            chineseMinPart == "半" -> 30
            chineseDigitsMin.isNotEmpty() -> chineseDigitsMin.toIntOrNull() ?: 0
            else -> 0
        }

        if (period in listOf("下午", "傍晚", "晚上", "夜里") && hour in 1..11) {
            hour += 12
        } else if (period == "凌晨" && hour == 12) {
            hour = 0
        }

        if (hour !in 0..23 || minute !in 0..59) return null
        return LocalTime.of(hour, minute)
    }

    fun classifyTagType(text: String): StandardTagType {
        val lower = text.lowercase()
        for (rule in KEYWORD_RULES) {
            if (rule.keywords.any { kw -> lower.contains(kw) }) {
                return rule.type
            }
        }
        return StandardTagType.CUSTOM
    }

    fun createQuickPillTag(
        label: String,
        tagType: StandardTagType? = null,
        date: LocalDate = LocalDate.now(),
        zoneId: ZoneId = ZoneId.systemDefault(),
        nowEpochMs: Long = System.currentTimeMillis(),
        source: TagSource = TagSource.QUICK_PILL
    ): MicroTag {
        val nowTime = java.time.Instant.ofEpochMilli(nowEpochMs).atZone(zoneId).toLocalTime()
        val timeStr = String.format("%02d:%02d", nowTime.hour, nowTime.minute)
        val resolvedType = tagType ?: classifyTagType(label)
        return MicroTag(
            id = UUID.randomUUID().toString(),
            date = date.toString(),
            eventTime = timeStr,
            eventEpochMs = nowEpochMs,
            tagType = resolvedType,
            displayLabel = label,
            rawText = "$timeStr $label",
            source = source,
            createdAtEpochMs = nowEpochMs
        )
    }
}
