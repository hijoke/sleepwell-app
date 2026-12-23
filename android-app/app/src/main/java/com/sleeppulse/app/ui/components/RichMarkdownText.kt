package com.sleeppulse.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sleeppulse.app.ui.theme.AppTheme

sealed class MarkdownBlock {
    data class Heading(val level: Int, val text: String) : MarkdownBlock()
    data class Paragraph(val text: String) : MarkdownBlock()
    data class BulletItem(val text: String) : MarkdownBlock()
    data class OrderedItem(val number: String, val text: String) : MarkdownBlock()
    data class Quote(val text: String) : MarkdownBlock()
    data object Divider : MarkdownBlock()
}

/**
 * Lightweight, zero-dependency Markdown parser + stray-newline normalizer.
 * Fixes mid-sentence hard line breaks from LLM outputs while preserving real headings,
 * bullet/numbered lists, bold/italic/code spans, and paragraph separation.
 */
object MarkdownBlockParser {
    private val HEADING_REGEX = Regex("^(#{1,4})\\s+(.+)$")
    private val BULLET_REGEX = Regex("^(?:[-*•]|·)\\s+(.+)$")
    private val ORDERED_REGEX = Regex("^(\\d{1,2})[\\.、\\)]\\s*(.+)$")
    private val DIVIDER_REGEX = Regex("^([-*_])\\1{2,}$")
    private val QUOTE_REGEX = Regex("^>\\s?(.*)$")

    fun parse(raw: String): List<MarkdownBlock> {
        val cleaned = raw.replace("\r\n", "\n").replace("\r", "\n").trim()
        if (cleaned.isEmpty()) return emptyList()

        val blocks = mutableListOf<MarkdownBlock>()
        val paraBuf = StringBuilder()

        fun flushParagraph() {
            val content = paraBuf.toString().trim()
            if (content.isNotEmpty()) blocks.add(MarkdownBlock.Paragraph(content))
            paraBuf.clear()
        }

        for (rawLine in cleaned.split("\n")) {
            val line = rawLine.trim()
            if (line.isEmpty()) { flushParagraph(); continue }
            if (DIVIDER_REGEX.matches(line)) { flushParagraph(); blocks.add(MarkdownBlock.Divider); continue }
            val h = HEADING_REGEX.matchEntire(line)
            if (h != null) { flushParagraph(); blocks.add(MarkdownBlock.Heading(h.groupValues[1].length, h.groupValues[2].trim())); continue }
            val q = QUOTE_REGEX.matchEntire(line)
            if (q != null) { flushParagraph(); blocks.add(MarkdownBlock.Quote(q.groupValues[1].trim())); continue }
            val b = BULLET_REGEX.matchEntire(line)
            if (b != null) { flushParagraph(); blocks.add(MarkdownBlock.BulletItem(b.groupValues[1].trim())); continue }
            val o = ORDERED_REGEX.matchEntire(line)
            if (o != null) { flushParagraph(); blocks.add(MarkdownBlock.OrderedItem(o.groupValues[1], o.groupValues[2].trim())); continue }

            if (paraBuf.isNotEmpty() && paraBuf.last().code in 0x21..0x7E && line.first().code in 0x21..0x7E) {
                paraBuf.append(' ')
            }
            paraBuf.append(line)
        }
        flushParagraph()
        return blocks
    }

    fun parseInline(
        text: String,
        codeBgColor: Color = Color(0xFFE7E2D8),
        accentColor: Color = Color(0xFF3E634C)
    ): AnnotatedString = buildAnnotatedString {
        var i = 0
        val n = text.length
        while (i < n) {
            if (text.startsWith("**", i) || text.startsWith("__", i)) {
                val marker = text.substring(i, i + 2)
                val end = text.indexOf(marker, i + 2)
                if (end > i + 2) {
                    pushStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = accentColor))
                    append(text.substring(i + 2, end))
                    pop()
                    i = end + 2
                    continue
                }
            }
            if (text[i] == '`') {
                val end = text.indexOf('`', i + 1)
                if (end > i + 1) {
                    pushStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBgColor, fontSize = 13.sp))
                    append(" ${text.substring(i + 1, end)} ")
                    pop()
                    i = end + 1
                    continue
                }
            }
            if (text[i] == '*' && i + 1 < n && text[i + 1] != ' ' && text[i + 1] != '*') {
                val end = text.indexOf('*', i + 1)
                if (end > i + 1 && text[end - 1] != ' ') {
                    pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                    append(text.substring(i + 1, end))
                    pop()
                    i = end + 1
                    continue
                }
            }
            append(text[i])
            i++
        }
    }
}

@Composable
fun RichMarkdownText(
    markdown: String,
    modifier: Modifier = Modifier,
    textColor: Color = AppTheme.colors.inkPrimary,
    baseStyle: TextStyle = MaterialTheme.typography.bodyMedium
) {
    val colors = AppTheme.colors
    val blocks = remember(markdown) { MarkdownBlockParser.parse(markdown) }

    @Composable
    fun styled(raw: String) = remember(raw, colors.surface, textColor) {
        MarkdownBlockParser.parseInline(raw, codeBgColor = colors.surface, accentColor = textColor)
    }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        blocks.forEach { block ->
            when (block) {
                is MarkdownBlock.Heading -> {
                    val hStyle = when (block.level) {
                        1 -> MaterialTheme.typography.titleMedium
                        2 -> MaterialTheme.typography.titleSmall
                        else -> MaterialTheme.typography.labelLarge
                    }
                    Text(styled(block.text), style = hStyle.copy(fontWeight = FontWeight.SemiBold), color = textColor, modifier = Modifier.padding(top = 2.dp))
                }
                is MarkdownBlock.Paragraph -> Text(styled(block.text), style = baseStyle, color = textColor)
                is MarkdownBlock.BulletItem -> Row(Modifier.fillMaxWidth()) {
                    Text("•", style = baseStyle.copy(fontWeight = FontWeight.Bold), color = colors.accentSageDark, modifier = Modifier.padding(end = 8.dp))
                    Text(styled(block.text), style = baseStyle, color = textColor, modifier = Modifier.weight(1f))
                }
                is MarkdownBlock.OrderedItem -> Row(Modifier.fillMaxWidth()) {
                    Text("${block.number}.", style = baseStyle.copy(fontWeight = FontWeight.SemiBold), color = colors.accentSageDark, modifier = Modifier.padding(end = 6.dp))
                    Text(styled(block.text), style = baseStyle, color = textColor, modifier = Modifier.weight(1f))
                }
                is MarkdownBlock.Quote -> Row(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                        .background(colors.surface.copy(alpha = 0.7f)).padding(horizontal = 10.dp, vertical = 8.dp)
                ) {
                    Box(Modifier.width(3.dp).height(18.dp).clip(RoundedCornerShape(2.dp)).background(colors.accentLavender))
                    Spacer(Modifier.width(8.dp))
                    Text(styled(block.text), style = baseStyle, color = colors.inkSecondary, modifier = Modifier.weight(1f))
                }
                MarkdownBlock.Divider -> HorizontalDivider(color = colors.divider, modifier = Modifier.padding(vertical = 2.dp))
            }
        }
    }
}
