package com.pocket.assistant.ui

import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight

/** Dependency-free chat Markdown renderer for bold spans and unordered-list lines. */
@Composable
fun MarkdownMessage(markdown: String, style: TextStyle, modifier: Modifier = Modifier) {
    BasicText(text = markdownToAnnotatedString(markdown), style = style, modifier = modifier)
}

internal fun markdownToAnnotatedString(markdown: String): AnnotatedString = buildAnnotatedString {
    val lines = markdown.replace("\r\n", "\n").split("\n")
    lines.forEachIndexed { index, original ->
        val line = original.trimStart()
        val bullet = line.startsWith("* ") || line.startsWith("- ")
        val content = if (bullet) "• " + line.drop(2) else line
        var cursor = 0
        var bold = false
        while (cursor < content.length) {
            if (content.startsWith("**", cursor)) {
                bold = !bold
                cursor += 2
            } else {
                val next = content.indexOf("**", cursor).let { if (it < 0) content.length else it }
                if (bold) pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
                append(content.substring(cursor, next))
                if (bold) pop()
                cursor = next
            }
        }
        if (index != lines.lastIndex) append("\n")
    }
}
