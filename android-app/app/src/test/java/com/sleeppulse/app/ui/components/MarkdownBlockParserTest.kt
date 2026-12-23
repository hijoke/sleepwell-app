package com.sleeppulse.app.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownBlockParserTest {

    @Test
    fun `stitches broken mid-sentence Chinese newlines into a single fluent paragraph`() {
        val weirdLlmOutput = """
            昨晚前半夜身体电量
            回血偏慢，主要因为
            昨天下午喝了咖啡。

            第二段单独起行。
        """.trimIndent()

        val blocks = MarkdownBlockParser.parse(weirdLlmOutput)
        assertEquals(2, blocks.size)
        assertEquals(
            MarkdownBlock.Paragraph("昨晚前半夜身体电量回血偏慢，主要因为昨天下午喝了咖啡。"),
            blocks[0]
        )
        assertEquals(
            MarkdownBlock.Paragraph("第二段单独起行。"),
            blocks[1]
        )
    }

    @Test
    fun `parses headings, bullets, numbered lists, quotes, dividers, and inline bold and code`() {
        val md = """
            ### 今日总结
            昨天走了 **12000 步**，整体偏累。
            - 今天 13:00 前停咖啡
            - 晚上做 `20分钟` 轻松拉伸
            1. 提前 30 分钟关灯
            2. 卧室保持微凉
            > 小提醒：先补觉再上强度
            ---
        """.trimIndent()

        val blocks = MarkdownBlockParser.parse(md)
        assertEquals(8, blocks.size)
        assertEquals(MarkdownBlock.Heading(3, "今日总结"), blocks[0])
        assertEquals(MarkdownBlock.Paragraph("昨天走了 **12000 步**，整体偏累。"), blocks[1])
        assertEquals(MarkdownBlock.BulletItem("今天 13:00 前停咖啡"), blocks[2])
        assertEquals(MarkdownBlock.BulletItem("晚上做 `20分钟` 轻松拉伸"), blocks[3])
        assertEquals(MarkdownBlock.OrderedItem("1", "提前 30 分钟关灯"), blocks[4])
        assertEquals(MarkdownBlock.OrderedItem("2", "卧室保持微凉"), blocks[5])
        assertEquals(MarkdownBlock.Quote("小提醒：先补觉再上强度"), blocks[6])
        assertEquals(MarkdownBlock.Divider, blocks[7])

        val annotated = MarkdownBlockParser.parseInline("昨天走了 **12000 步** 和 `20分钟` 拉伸")
        assertTrue(annotated.text.contains("12000 步"))
        assertTrue(!annotated.text.contains("**"))
        assertTrue(!annotated.text.contains("`"))
        assertTrue(annotated.spanStyles.size >= 2)
    }
}
