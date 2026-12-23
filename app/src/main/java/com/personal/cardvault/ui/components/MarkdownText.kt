package com.personal.cardvault.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Immutable
internal sealed interface MarkdownBlock {
    data class Heading(val level: Int, val text: String) : MarkdownBlock
    data class Quote(val text: String) : MarkdownBlock
    data class ListItem(val indentLevel: Int, val marker: String, val text: String) : MarkdownBlock
    data class CodeBlock(val code: String) : MarkdownBlock
    data class Paragraph(val text: String) : MarkdownBlock
    data object Divider : MarkdownBlock
}

@Immutable
internal sealed interface MarkdownInlineToken {
    data class Plain(val text: String) : MarkdownInlineToken
    data class Bold(val children: List<MarkdownInlineToken>) : MarkdownInlineToken
    data class Italic(val children: List<MarkdownInlineToken>) : MarkdownInlineToken
    data class Code(val code: String) : MarkdownInlineToken
    data class Link(val label: String, val url: String) : MarkdownInlineToken
}

private val headingRegex = Regex("""^(#{1,4})\s+(.+?)\s*$""")
private val listItemRegex = Regex("""^(\s*)([-*+]|(\d+)\.)\s+(.+)$""")
private val hrRegex = Regex("""^\s*([-*_])\s*\1\s*\1[\s\-*_]*$""")
private val redundantReleaseTitleRegex =
    Regex(
        """^(?:CHRONO\s+)?v?\d+\.\d+(?:\.\d+)?(?:-[A-Za-z0-9._-]+)?(?:\s*[（(][^）)]*[）)])?\s*(?:(?:—|--|\s-\s|:|：)\s*(.*))?$""",
        RegexOption.IGNORE_CASE
    )

/**
 * 解析 GitHub Release Notes 常用 Markdown 块级结构（标题、引用提示块、多级无序/有序列表、代码块、分隔线与段落）。
 */
internal fun parseReleaseMarkdownBlocks(raw: String): List<MarkdownBlock> {
    val lines = raw.replace("\r\n", "\n").replace('\r', '\n').lines()
    val blocks = mutableListOf<MarkdownBlock>()
    var i = 0
    var seenContentBlock = false

    while (i < lines.size) {
        val line = lines[i]
        val trimmed = line.trim()

        if (trimmed.isEmpty()) {
            i++
            continue
        }

        // 1. 围栏代码块 ```
        if (trimmed.startsWith("```")) {
            val codeLines = mutableListOf<String>()
            i++
            while (i < lines.size && !lines[i].trim().startsWith("```")) {
                codeLines += lines[i]
                i++
            }
            if (i < lines.size) i++ // 跳过闭合 ```
            blocks += MarkdownBlock.CodeBlock(codeLines.joinToString("\n").trimEnd())
            seenContentBlock = true
            continue
        }

        // 2. 水平分隔线 --- / ***
        if (hrRegex.matches(trimmed)) {
            blocks += MarkdownBlock.Divider
            seenContentBlock = true
            i++
            continue
        }

        // 3. 标题 # .. ####（智能去除与弹窗标题重复的首行版本号前缀）
        val headingMatch = headingRegex.matchEntire(trimmed)
        if (headingMatch != null) {
            val level = headingMatch.groupValues[1].length
            val titleText = headingMatch.groupValues[2].trim()
            if (!seenContentBlock && level == 1) {
                val redundantMatch = redundantReleaseTitleRegex.matchEntire(titleText)
                if (redundantMatch != null) {
                    val subtitle = redundantMatch.groupValues[1].trim()
                    if (subtitle.isNotEmpty()) {
                        blocks += MarkdownBlock.Heading(level = 1, text = subtitle)
                    }
                    seenContentBlock = true
                    i++
                    continue
                }
            }
            blocks += MarkdownBlock.Heading(level = level, text = titleText)
            seenContentBlock = true
            i++
            continue
        }

        // 4. 引用说明块 > ...
        if (trimmed.startsWith(">")) {
            val quoteLines = mutableListOf<String>()
            while (i < lines.size && lines[i].trim().startsWith(">")) {
                val q = lines[i].trim().removePrefix(">").trimStart()
                if (q.isNotEmpty()) quoteLines += q
                i++
            }
            if (quoteLines.isNotEmpty()) {
                blocks += MarkdownBlock.Quote(quoteLines.joinToString("\n"))
                seenContentBlock = true
            }
            continue
        }

        // 5. 无序 / 有序列表（支持多级缩进）
        val listMatch = listItemRegex.matchEntire(line)
        if (listMatch != null) {
            val indentSpaces = listMatch.groupValues[1].replace("\t", "  ").length
            val indentLevel = (indentSpaces / 2).coerceIn(0, 3)
            val orderedNum = listMatch.groupValues[3]
            val marker = if (orderedNum.isNotEmpty()) "$orderedNum." else "•"
            val itemContent = mutableListOf(listMatch.groupValues[4].trim())
            i++
            // 合并同一列表项下的折行续写（缩进且非新块起始行）
            while (i < lines.size) {
                val nextRaw = lines[i]
                val nextTrim = nextRaw.trim()
                if (nextTrim.isEmpty() ||
                    nextTrim.startsWith("```") ||
                    nextTrim.startsWith(">") ||
                    headingRegex.matches(nextTrim) ||
                    hrRegex.matches(nextTrim) ||
                    listItemRegex.matches(nextRaw)
                ) {
                    break
                }
                if (nextRaw.startsWith("  ") || nextRaw.startsWith("\t")) {
                    itemContent += nextTrim
                    i++
                } else {
                    break
                }
            }
            blocks += MarkdownBlock.ListItem(
                indentLevel = indentLevel,
                marker = marker,
                text = itemContent.joinToString(" ")
            )
            seenContentBlock = true
            continue
        }

        // 6. 普通段落
        val paraLines = mutableListOf(trimmed)
        i++
        while (i < lines.size) {
            val nextRaw = lines[i]
            val nextTrim = nextRaw.trim()
            if (nextTrim.isEmpty() ||
                nextTrim.startsWith("```") ||
                nextTrim.startsWith(">") ||
                headingRegex.matches(nextTrim) ||
                hrRegex.matches(nextTrim) ||
                listItemRegex.matches(nextRaw)
            ) {
                break
            }
            paraLines += nextTrim
            i++
        }
        blocks += MarkdownBlock.Paragraph(paraLines.joinToString(" "))
        seenContentBlock = true
    }

    return blocks
}

/**
 * 解析行内 Markdown 标记（`**加粗**`、`*斜体*`、`` `行内代码` ``、`[链接](url)`）。
 */
internal fun parseInlineMarkdownTokens(text: String): List<MarkdownInlineToken> {
    if (text.isEmpty()) return emptyList()
    val result = mutableListOf<MarkdownInlineToken>()
    val plainBuf = StringBuilder()
    var i = 0

    fun flushPlain() {
        if (plainBuf.isNotEmpty()) {
            result += MarkdownInlineToken.Plain(plainBuf.toString())
            plainBuf.clear()
        }
    }

    while (i < text.length) {
        // 1. 行内代码 `...`
        if (text[i] == '`') {
            val end = text.indexOf('`', i + 1)
            if (end > i + 1) {
                flushPlain()
                result += MarkdownInlineToken.Code(text.substring(i + 1, end))
                i = end + 1
                continue
            }
        }

        // 2. 加粗 **...** 或 __...__
        if (i + 1 < text.length &&
            ((text[i] == '*' && text[i + 1] == '*') || (text[i] == '_' && text[i + 1] == '_'))
        ) {
            val delim = text.substring(i, i + 2)
            val end = text.indexOf(delim, i + 2)
            if (end > i + 2) {
                flushPlain()
                val inner = text.substring(i + 2, end)
                result += MarkdownInlineToken.Bold(parseInlineMarkdownTokens(inner))
                i = end + 2
                continue
            }
        }

        // 3. 链接 [label](url)
        if (text[i] == '[') {
            val closeBracket = text.indexOf(']', i + 1)
            if (closeBracket > i + 1 && closeBracket + 1 < text.length && text[closeBracket + 1] == '(') {
                val closeParen = text.indexOf(')', closeBracket + 2)
                if (closeParen > closeBracket + 2) {
                    val label = text.substring(i + 1, closeBracket)
                    val url = text.substring(closeBracket + 2, closeParen).trim()
                    if (url.startsWith("http://") || url.startsWith("https://")) {
                        flushPlain()
                        result += MarkdownInlineToken.Link(label = label, url = url)
                        i = closeParen + 1
                        continue
                    }
                }
            }
        }

        // 4. 斜体 *...*（排除数学乘号或空星号）
        if (text[i] == '*' && (i + 1 < text.length && text[i + 1] != ' ' && text[i + 1] != '*')) {
            val end = text.indexOf('*', i + 1)
            if (end > i + 1 && text[end - 1] != ' ') {
                flushPlain()
                val inner = text.substring(i + 1, end)
                result += MarkdownInlineToken.Italic(parseInlineMarkdownTokens(inner))
                i = end + 1
                continue
            }
        }

        plainBuf.append(text[i])
        i++
    }
    flushPlain()
    return result
}

@Composable
private fun rememberMarkdownAnnotatedString(
    text: String,
    boldColor: Color,
    codeColor: Color,
    codeBackground: Color,
    linkColor: Color
): AnnotatedString {
    return remember(text, boldColor, codeColor, codeBackground, linkColor) {
        val tokens = parseInlineMarkdownTokens(text)
        buildAnnotatedString {
            fun appendTokens(list: List<MarkdownInlineToken>) {
                for (token in list) {
                    when (token) {
                        is MarkdownInlineToken.Plain -> append(token.text)
                        is MarkdownInlineToken.Bold -> withStyle(
                            SpanStyle(fontWeight = FontWeight.SemiBold, color = boldColor)
                        ) {
                            appendTokens(token.children)
                        }
                        is MarkdownInlineToken.Italic -> withStyle(
                            SpanStyle(fontStyle = FontStyle.Italic)
                        ) {
                            appendTokens(token.children)
                        }
                        is MarkdownInlineToken.Code -> withStyle(
                            SpanStyle(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = codeColor,
                                background = codeBackground
                            )
                        ) {
                            append("\u00A0${token.code}\u00A0")
                        }
                        is MarkdownInlineToken.Link -> withLink(
                            LinkAnnotation.Url(
                                url = token.url,
                                styles = TextLinkStyles(
                                    style = SpanStyle(
                                        color = linkColor,
                                        textDecoration = TextDecoration.Underline,
                                        fontWeight = FontWeight.Medium
                                    )
                                )
                            )
                        ) {
                            append(token.label)
                        }
                    }
                }
            }
            appendTokens(tokens)
        }
    }
}

/**
 * 原生 Material 3 风格的轻量级 Release Notes Markdown 渲染器（零外部依赖，自适应莫奈浅色/深色/AMOLED 主题）。
 */
@Composable
fun ReleaseNotesMarkdownText(
    markdown: String,
    modifier: Modifier = Modifier
) {
    val blocks = remember(markdown) { parseReleaseMarkdownBlocks(markdown) }
    val onSurface = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val primary = MaterialTheme.colorScheme.primary
    val codeBg = MaterialTheme.colorScheme.surfaceContainerHighest
    val quoteBg = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.42f)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        blocks.forEachIndexed { index, block ->
            when (block) {
                is MarkdownBlock.Heading -> {
                    if (index > 0) {
                        Spacer(modifier = Modifier.height(2.dp))
                    }
                    val style = when (block.level) {
                        1 -> MaterialTheme.typography.titleSmall.copy(lineHeight = 20.sp)
                        2 -> MaterialTheme.typography.titleSmall.copy(fontSize = 13.5.sp, lineHeight = 19.sp)
                        else -> MaterialTheme.typography.labelLarge
                    }
                    val color = if (block.level == 1) onSurface else primary
                    val annotated = rememberMarkdownAnnotatedString(
                        text = block.text,
                        boldColor = color,
                        codeColor = primary,
                        codeBackground = codeBg,
                        linkColor = primary
                    )
                    Text(
                        text = annotated,
                        style = style,
                        fontWeight = FontWeight.SemiBold,
                        color = color
                    )
                }

                is MarkdownBlock.Quote -> {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = quoteBg,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(IntrinsicSize.Min)
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(3.dp)
                                    .fillMaxHeight()
                                    .background(primary.copy(alpha = 0.78f))
                            )
                            val annotated = rememberMarkdownAnnotatedString(
                                text = block.text,
                                boldColor = onSurface,
                                codeColor = primary,
                                codeBackground = codeBg,
                                linkColor = primary
                            )
                            Text(
                                text = annotated,
                                style = MaterialTheme.typography.bodySmall.copy(lineHeight = 18.5.sp),
                                color = onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 8.dp)
                            )
                        }
                    }
                }

                is MarkdownBlock.ListItem -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = (block.indentLevel * 12).dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Text(
                            text = block.marker,
                            style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 20.sp),
                            fontWeight = FontWeight.Bold,
                            color = primary,
                            modifier = Modifier.padding(end = 7.dp)
                        )
                        val annotated = rememberMarkdownAnnotatedString(
                            text = block.text,
                            boldColor = onSurface,
                            codeColor = primary,
                            codeBackground = codeBg,
                            linkColor = primary
                        )
                        Text(
                            text = annotated,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontSize = 13.5.sp,
                                lineHeight = 20.sp
                            ),
                            color = onSurface.copy(alpha = 0.90f),
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                is MarkdownBlock.CodeBlock -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(codeBg)
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 12.dp, vertical = 9.dp)
                    ) {
                        Text(
                            text = block.code,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                lineHeight = 17.sp
                            ),
                            color = onSurface
                        )
                    }
                }

                is MarkdownBlock.Paragraph -> {
                    val annotated = rememberMarkdownAnnotatedString(
                        text = block.text,
                        boldColor = onSurface,
                        codeColor = primary,
                        codeBackground = codeBg,
                        linkColor = primary
                    )
                    Text(
                        text = annotated,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontSize = 13.5.sp,
                            lineHeight = 20.sp
                        ),
                        color = onSurface.copy(alpha = 0.90f)
                    )
                }

                MarkdownBlock.Divider -> {
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                        modifier = Modifier.padding(vertical = 2.dp)
                    )
                }
            }
        }
    }
}
