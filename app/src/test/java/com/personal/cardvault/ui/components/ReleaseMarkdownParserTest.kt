package com.personal.cardvault.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseMarkdownParserTest {

    @Test
    fun parsesReleaseNotesBlocksAndStripsRedundantVersionTitlePrefix() {
        val sample = """
            # CHRONO v1.1.4-beta.5（测试版）— 支持更新说明 Markdown 富文本排版

            > **测试版本说明（Pre-release）**：`versionCode = 10`，可直接覆盖升级。

            ## 修复内容
            - **Markdown 渲染**：支持标题、引用卡片与 `code` 行内代码。
              - 嵌套子项说明
        """.trimIndent()

        val blocks = parseReleaseMarkdownBlocks(sample)
        assertEquals(5, blocks.size)
        assertEquals(MarkdownBlock.Heading(1, "支持更新说明 Markdown 富文本排版"), blocks[0])
        assertTrue(blocks[1] is MarkdownBlock.Quote)
        assertEquals(MarkdownBlock.Heading(2, "修复内容"), blocks[2])
        assertEquals(
            MarkdownBlock.ListItem(0, "•", "**Markdown 渲染**：支持标题、引用卡片与 `code` 行内代码。"),
            blocks[3],
        )
        assertEquals(MarkdownBlock.ListItem(1, "•", "嵌套子项说明"), blocks[4])
    }

    @Test
    fun parsesInlineBoldCodeItalicAndLinks() {
        val tokens = parseInlineMarkdownTokens("修复 **三层 `GPU` 底影** 与 *柔和过渡*，详见 [GitHub](https://github.com/example)")
        assertEquals(6, tokens.size)
        assertEquals(MarkdownInlineToken.Plain("修复 "), tokens[0])
        assertTrue(tokens[1] is MarkdownInlineToken.Bold)
        val boldChildren = (tokens[1] as MarkdownInlineToken.Bold).children
        assertEquals(
            listOf(
                MarkdownInlineToken.Plain("三层 "),
                MarkdownInlineToken.Code("GPU"),
                MarkdownInlineToken.Plain(" 底影"),
            ),
            boldChildren,
        )
        assertEquals(MarkdownInlineToken.Plain(" 与 "), tokens[2])
        assertEquals(MarkdownInlineToken.Italic(listOf(MarkdownInlineToken.Plain("柔和过渡"))), tokens[3])
        assertEquals(MarkdownInlineToken.Plain("，详见 "), tokens[4])
        assertEquals(MarkdownInlineToken.Link("GitHub", "https://github.com/example"), tokens[5])
    }
}
