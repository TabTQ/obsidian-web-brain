package dev.brain.feature.note

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import dev.brain.core.designsystem.MonoFamily

/** The parts of a note we draw. Enough for reading on a phone; editing is plain text. */
sealed interface Block {
    data class Heading(val level: Int, val text: String) : Block
    data class Item(val indent: Int, val text: String, val ordered: String?, val task: Boolean?) : Block
    data class Quote(val text: String) : Block
    data class Code(val lang: String, val text: String) : Block
    data class Para(val text: String) : Block
    data object Rule : Block
}

private val headingRx = Regex("^(#{1,6})\\s+(.*)$")
private val itemRx = Regex("^(\\s*)([-*+]|\\d+[.)])\\s+(\\[( |x|X)]\\s+)?(.*)$")

fun parseMarkdown(src: String): List<Block> {
    var text = src.replace("\r\n", "\n")
    // Hide YAML frontmatter; properties show elsewhere.
    if (text.startsWith("---\n")) {
        val end = text.indexOf("\n---", 4)
        if (end != -1) text = text.substring((text.indexOf('\n', end + 1).takeIf { it != -1 } ?: text.length)).trimStart('\n')
    }
    val out = mutableListOf<Block>()
    val lines = text.split('\n')
    var i = 0
    val para = StringBuilder()
    fun flush() { if (para.isNotBlank()) out += Block.Para(para.toString().trim()); para.clear() }
    while (i < lines.size) {
        val line = lines[i]
        val trimmed = line.trimStart()
        when {
            trimmed.startsWith("```") || trimmed.startsWith("~~~") -> {
                flush()
                val fence = trimmed.take(3)
                val lang = trimmed.drop(3).trim()
                val body = StringBuilder()
                i++
                while (i < lines.size && !lines[i].trimStart().startsWith(fence)) { body.appendLine(lines[i]); i++ }
                out += Block.Code(lang, body.toString().trimEnd())
            }
            line.isBlank() -> flush()
            headingRx.matches(trimmed) -> { flush(); val m = headingRx.find(trimmed)!!; out += Block.Heading(m.groupValues[1].length, m.groupValues[2].trimEnd('#', ' ')) }
            trimmed.matches(Regex("^([-*_])\\s*(\\1\\s*){2,}$")) -> { flush(); out += Block.Rule }
            itemRx.matches(line) -> {
                flush()
                val m = itemRx.find(line)!!
                val marker = m.groupValues[2]
                val task = if (m.groupValues[3].isEmpty()) null else m.groupValues[4].isNotBlank()
                out += Block.Item(m.groupValues[1].replace("\t", "    ").length / 2, m.groupValues[5], marker.takeIf { it.first().isDigit() }, task)
            }
            trimmed.startsWith(">") -> { flush(); out += Block.Quote(trimmed.removePrefix(">").trimStart().removePrefix("[!").substringAfter("]").ifBlank { trimmed.removePrefix(">").trim() }) }
            else -> { if (para.isNotEmpty()) para.append(' '); para.append(line.trim()) }
        }
        i++
    }
    flush()
    return out
}

private val inlineRx = Regex("""(!?\[\[([^\]|#^]+)(#[^\]|]*)?(\|([^\]]+))?]])|(\*\*([^*]+)\*\*)|(__([^_]+)__)|(`([^`]+)`)|(\*([^*\s][^*]*)\*)|(_([^_\s][^_]*)_)|(\[([^\]]+)]\((https?://[^)\s]+)\))|((?<=^|\s)#([\p{L}\p{N}_/-]+))|(==([^=]+)==)""")

/** Inline styles: bold, italic, code, highlights, tags, web links and [[wikilinks]]. */
@Composable
fun inline(text: String, onWikiLink: (String) -> Unit, onUrl: (String) -> Unit): AnnotatedString {
    val c = MaterialTheme.colorScheme
    val linkStyle = TextLinkStyles(SpanStyle(color = c.primary, fontWeight = FontWeight.Medium))
    val codeStyle = SpanStyle(fontFamily = MonoFamily, background = c.surfaceVariant)
    val tagStyle = SpanStyle(color = c.primary, background = c.primary.copy(alpha = 0.12f))
    val markStyle = SpanStyle(background = Color(0x66FFD000))
    return remember(text, c) {
        buildAnnotatedString {
            var pos = 0
            for (m in inlineRx.findAll(text)) {
                append(text.substring(pos, m.range.first))
                val g = m.groupValues
                when {
                    g[1].isNotEmpty() -> {
                        val target = g[2].trim()
                        val label = g[5].ifEmpty { target.substringAfterLast('/') }
                        withLink(LinkAnnotation.Clickable("wiki:$target", linkStyle) { onWikiLink(target) }) { append(label) }
                    }
                    g[6].isNotEmpty() -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(g[7]) }
                    g[8].isNotEmpty() -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(g[9]) }
                    g[10].isNotEmpty() -> withStyle(codeStyle) { append(g[11]) }
                    g[12].isNotEmpty() -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(g[13]) }
                    g[14].isNotEmpty() -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(g[15]) }
                    g[16].isNotEmpty() -> withLink(LinkAnnotation.Clickable("url:${g[18]}", linkStyle) { onUrl(g[18]) }) { append(g[17]) }
                    g[19].isNotEmpty() -> withStyle(tagStyle) { append("#" + g[20]) }
                    g[21].isNotEmpty() -> withStyle(markStyle) { append(g[22]) }
                }
                pos = m.range.last + 1
            }
            append(text.substring(pos))
        }
    }
}

@Composable
fun MarkdownView(blocks: List<Block>, onWikiLink: (String) -> Unit, onUrl: (String) -> Unit, modifier: Modifier = Modifier) {
    val t = MaterialTheme.typography
    val c = MaterialTheme.colorScheme
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for (b in blocks) when (b) {
            is Block.Heading -> Text(
                inline(b.text, onWikiLink, onUrl),
                style = when (b.level) { 1 -> t.headlineMedium; 2 -> t.headlineSmall; 3 -> t.titleLarge; else -> t.titleMedium },
                modifier = Modifier.padding(top = if (b.level <= 2) 8.dp else 4.dp),
            )
            is Block.Para -> Text(inline(b.text, onWikiLink, onUrl), style = t.bodyLarge)
            is Block.Item -> Row(Modifier.padding(start = (b.indent * 16).dp)) {
                val marker = when (b.task) { true -> "☑"; false -> "☐"; null -> b.ordered ?: "•" }
                Text(marker, style = t.bodyLarge, color = c.primary, modifier = Modifier.width(26.dp))
                Text(
                    inline(b.text, onWikiLink, onUrl),
                    style = if (b.task == true) t.bodyLarge.copy(textDecoration = TextDecoration.LineThrough, color = c.onSurfaceVariant) else t.bodyLarge,
                )
            }
            is Block.Quote -> Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).background(c.surfaceVariant)) {
                Box(Modifier.width(3.dp).height(24.dp).background(c.primary))
                Text(inline(b.text, onWikiLink, onUrl), style = t.bodyLarge, color = c.onSurfaceVariant, modifier = Modifier.padding(12.dp))
            }
            is Block.Code -> Box(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).background(c.surfaceVariant).horizontalScroll(rememberScrollState()).padding(12.dp)) {
                Text(b.text, style = t.bodySmall.copy(fontFamily = MonoFamily))
            }
            Block.Rule -> { Spacer(Modifier.height(4.dp)); HorizontalDivider(color = c.outlineVariant) }
        }
    }
}
