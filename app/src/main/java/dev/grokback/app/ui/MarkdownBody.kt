package dev.grokback.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.commonmark.ext.gfm.strikethrough.Strikethrough
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension
import org.commonmark.ext.gfm.tables.TableBlock
import org.commonmark.ext.gfm.tables.TableBody
import org.commonmark.ext.gfm.tables.TableCell
import org.commonmark.ext.gfm.tables.TableHead
import org.commonmark.ext.gfm.tables.TableRow
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.node.BlockQuote
import org.commonmark.node.BulletList
import org.commonmark.node.Code
import org.commonmark.node.Emphasis
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.HardLineBreak
import org.commonmark.node.Heading
import org.commonmark.node.Image
import org.commonmark.node.IndentedCodeBlock
import org.commonmark.node.Link
import org.commonmark.node.ListItem
import org.commonmark.node.Node
import org.commonmark.node.OrderedList
import org.commonmark.node.Paragraph
import org.commonmark.node.SoftLineBreak
import org.commonmark.node.StrongEmphasis
import org.commonmark.node.Text
import org.commonmark.node.ThematicBreak
import org.commonmark.parser.Parser

private val Prose = FontFamily.Monospace
private val Mono = FontFamily.Monospace

private val MdParser: Parser = Parser.builder()
    .extensions(listOf(TablesExtension.create(), StrikethroughExtension.create()))
    .build()

private sealed class MdSeg {
    data class Run(val text: AnnotatedString, val kind: RunKind, val heading: Int = 0) : MdSeg()
    data class Code(val info: String, val body: String) : MdSeg()
    data class Img(val src: String, val alt: String) : MdSeg()
    data class Table(val headers: List<String>, val rows: List<List<String>>) : MdSeg()
    data object Rule : MdSeg()
}

private enum class RunKind { Body, Heading, Quote }

@Composable
fun MarkdownBody(
    source: String,
    fontSp: Int,
    color: Color = Fg,
    bridgeUrl: String = "",
    bridgeToken: String = "",
) {
    val segs = remember(source) { flattenMarkdown(source) }
    SelectionContainer {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            for (seg in segs) {
                when (seg) {
                    is MdSeg.Run -> {
                        val fg = when {
                            seg.kind == RunKind.Quote -> MdQuote
                            seg.kind != RunKind.Heading -> color
                            seg.heading <= 1 -> MdH1
                            seg.heading == 2 -> MdH2
                            seg.heading == 3 -> MdH3
                            else -> FgDim
                        }
                        Text(
                            seg.text,
                            color = fg,
                            fontFamily = Prose,
                            fontWeight = if (seg.kind == RunKind.Heading) FontWeight.Bold else FontWeight.Normal,
                            fontSize = fontSp.sp,
                            lineHeight = (fontSp * 1.25f).sp,
                        )
                    }
                    is MdSeg.Code -> CodeFence(seg.info, seg.body, fontSp)
                    is MdSeg.Img -> DisableSelection {
                        HostImage(seg.src, seg.alt, bridgeUrl, bridgeToken)
                    }
                    is MdSeg.Table -> NativeTable(seg.headers, seg.rows, fontSp)
                    MdSeg.Rule -> Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp)
                            .background(Line)
                            .padding(top = 1.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun CodeFence(info: String, literal: String, fontSp: Int) {
    val body = remember(literal) { literal.trimEnd('\n') }
    Column(
        Modifier
            .fillMaxWidth()
            .background(MdCodeBg)
            .padding(10.dp),
    ) {
        if (info.isNotBlank()) {
            Text(info, color = FgDim, fontFamily = Mono, fontSize = (fontSp - 3).sp)
        }
        Text(
            body,
            color = MdCodeFg,
            fontFamily = Mono,
            fontSize = (fontSp - 1).sp,
            lineHeight = (fontSp + 5).sp,
        )
    }
}

private fun flattenMarkdown(source: String): List<MdSeg> {
    val out = mutableListOf<MdSeg>()
    flatten(MdParser.parse(source), out, quote = false, indent = "")
    return mergeRuns(out)
}

private fun mergeRuns(segs: List<MdSeg>): List<MdSeg> {
    if (segs.size < 2) return segs
    val out = mutableListOf<MdSeg>()
    for (seg in segs) {
        val last = out.lastOrNull()
        if (seg is MdSeg.Run && last is MdSeg.Run && last.kind == seg.kind && last.kind == RunKind.Body) {
            val gap = if (looksLikeList(last.text) || looksLikeList(seg.text)) "\n" else "\n\n"
            out[out.lastIndex] = MdSeg.Run(
                text = buildAnnotatedString {
                    append(last.text)
                    append(gap)
                    append(seg.text)
                },
                kind = RunKind.Body,
            )
        } else {
            out += seg
        }
    }
    return out
}

private fun flatten(parent: Node, out: MutableList<MdSeg>, quote: Boolean, indent: String) {
    var child = parent.firstChild
    while (child != null) {
        when (child) {
            is Heading -> {
                val text = inlines(child)
                if (text.isNotBlank()) {
                    out += MdSeg.Run(text, RunKind.Heading, heading = child.level)
                }
            }
            is Paragraph -> {
                for (part in paragraphParts(child)) {
                    when (part) {
                        is ParaPart.Rich -> if (part.text.isNotBlank()) {
                            val body = if (indent.isEmpty()) part.text else buildAnnotatedString {
                                append(indent)
                                append(part.text)
                            }
                            out += MdSeg.Run(body, if (quote) RunKind.Quote else RunKind.Body)
                        }
                        is ParaPart.Img -> out += MdSeg.Img(part.src, part.alt)
                    }
                }
            }
            is FencedCodeBlock -> out += MdSeg.Code(child.info.orEmpty(), child.literal.orEmpty())
            is IndentedCodeBlock -> out += MdSeg.Code("", child.literal.orEmpty())
            is BulletList -> flattenList(child, out, ordered = false, start = 1, quote, indent)
            is OrderedList -> flattenList(child, out, ordered = true, start = child.markerStartNumber, quote, indent)
            is BlockQuote -> flatten(child, out, quote = true, indent = indent)
            is ThematicBreak -> out += MdSeg.Rule
            is TableBlock -> {
                val t = tableData(child)
                if (t.headers.isNotEmpty() || t.rows.isNotEmpty()) out += t
            }
            is ListItem -> flatten(child, out, quote, indent)
            else -> if (child.firstChild != null) flatten(child, out, quote, indent)
        }
        child = child.next
    }
}

private fun looksLikeList(text: AnnotatedString): Boolean {
    val s = text.text.trimStart()
    return s.startsWith("• ") || s.firstOrNull()?.isDigit() == true && s.contains(". ")
}

private fun flattenList(
    node: Node,
    out: MutableList<MdSeg>,
    ordered: Boolean,
    start: Int,
    quote: Boolean,
    indent: String,
) {
    val text = buildAnnotatedString {
        var i = start
        var child = node.firstChild
        var first = true
        while (child != null) {
            val mark = if (ordered) "$i. " else "• "
            i++
            val nested = mutableListOf<MdSeg>()
            flatten(child, nested, quote, "")
            val lines = nested.mapNotNull { seg ->
                (seg as? MdSeg.Run)?.text?.takeIf { it.isNotBlank() }
            }
            if (lines.isNotEmpty()) {
                if (!first) append('\n')
                first = false
                append(indent)
                append(mark)
                append(lines.first())
                for (extra in lines.drop(1)) {
                    append('\n')
                    append(indent)
                    append("  ")
                    append(extra)
                }
            }
            nested.filter { it !is MdSeg.Run }.forEach { out += it }
            child = child.next
        }
    }
    if (text.isNotBlank()) {
        out += MdSeg.Run(text, if (quote) RunKind.Quote else RunKind.Body)
    }
}

private sealed class ParaPart {
    data class Rich(val text: AnnotatedString) : ParaPart()
    data class Img(val src: String, val alt: String) : ParaPart()
}

private fun paragraphParts(p: Paragraph): List<ParaPart> {
    val parts = mutableListOf<ParaPart>()
    val run = mutableListOf<Node>()
    fun flush() {
        if (run.isEmpty()) return
        val text = inlinesFrom(run)
        if (text.isNotBlank()) parts += ParaPart.Rich(text)
        run.clear()
    }
    var child = p.firstChild
    while (child != null) {
        if (child is Image) {
            flush()
            val src = child.destination.orEmpty()
            if (src.isNotBlank()) parts += ParaPart.Img(src, inlines(child).text)
        } else {
            run += child
        }
        child = child.next
    }
    flush()
    return parts.ifEmpty { listOf(ParaPart.Rich(inlines(p))) }
}

private fun tableData(node: TableBlock): MdSeg.Table {
    val headers = mutableListOf<String>()
    val rows = mutableListOf<List<String>>()
    var child = node.firstChild
    while (child != null) {
        when (child) {
            is TableHead -> collectRows(child).firstOrNull()?.let { headers += it }
            is TableBody -> rows += collectRows(child)
        }
        child = child.next
    }
    return MdSeg.Table(headers, rows)
}

private fun collectRows(section: Node): List<List<String>> {
    val rows = mutableListOf<List<String>>()
    var row = section.firstChild
    while (row != null) {
        if (row is TableRow) {
            val cells = mutableListOf<String>()
            var cell = row.firstChild
            while (cell != null) {
                if (cell is TableCell) cells += inlines(cell).text.trim()
                cell = cell.next
            }
            if (cells.isNotEmpty()) rows += cells
        }
        row = row.next
    }
    return rows
}

@Composable
private fun NativeTable(headers: List<String>, rows: List<List<String>>, fontSp: Int) {
    val cols = maxOf(headers.size, rows.maxOfOrNull { it.size } ?: 0)
    if (cols == 0) return
    val widths = remember(headers, rows, fontSp) {
        (0 until cols).map { c ->
            val longest = sequenceOf(headers.getOrElse(c) { "" }) +
                rows.asSequence().map { it.getOrElse(c) { "" } }
            val chars = longest.maxOf { it.length }.coerceIn(4, 22)
            (chars * fontSp * 0.62f).dp.coerceIn(72.dp, 196.dp)
        }
    }
    Column(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .background(BgRaised),
    ) {
        if (headers.isNotEmpty()) {
            TableRowLine(headers, widths, fontSp, header = true)
            HorizontalDivider(color = Line, thickness = 1.dp)
        }
        rows.forEachIndexed { i, row ->
            TableRowLine(row, widths, fontSp, header = false)
            if (i != rows.lastIndex) HorizontalDivider(color = Line.copy(alpha = 0.55f), thickness = 1.dp)
        }
    }
}

@Composable
private fun TableRowLine(
    cells: List<String>,
    widths: List<Dp>,
    fontSp: Int,
    header: Boolean,
) {
    Row(Modifier.background(if (header) Line.copy(alpha = 0.22f) else Color.Transparent)) {
        cells.forEachIndexed { i, cell ->
            Text(
                cell,
                color = if (header) FgDim else Fg,
                fontFamily = FontFamily.Monospace,
                fontWeight = if (header) FontWeight.Medium else FontWeight.Normal,
                fontSize = (fontSp - 1).sp,
                lineHeight = (fontSp * 1.3f).sp,
                maxLines = 4,
                modifier = Modifier
                    .width(widths.getOrElse(i) { 88.dp })
                    .widthIn(min = 72.dp)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            )
        }
        if (cells.size < widths.size) {
            Box(Modifier.width(widths.drop(cells.size).fold(0.dp) { a, b -> a + b }))
        }
    }
}

private fun inlines(parent: Node): AnnotatedString {
    val nodes = mutableListOf<Node>()
    var c = parent.firstChild
    while (c != null) {
        nodes += c
        c = c.next
    }
    return inlinesFrom(nodes)
}

private fun inlinesFrom(nodes: List<Node>): AnnotatedString = buildAnnotatedString {
    for (child in nodes) appendInline(child)
}

private fun AnnotatedString.Builder.appendInline(child: Node) {
    when (child) {
        is Text -> append(child.literal ?: "")
        is Code -> withStyle(
            SpanStyle(
                color = MdCodeFg,
                background = MdCodeBg,
                fontFamily = Mono,
            ),
        ) { append(child.literal ?: "") }
        is StrongEmphasis -> withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = Fg)) {
            append(inlines(child))
        }
        is Emphasis -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
            append(inlines(child))
        }
        is Strikethrough -> withStyle(
            SpanStyle(textDecoration = TextDecoration.LineThrough, color = FgDim),
        ) { append(inlines(child)) }
        is Link -> withStyle(
            SpanStyle(color = MdLink, textDecoration = TextDecoration.Underline),
        ) { append(inlines(child)) }
        is Image -> append(inlines(child).ifBlank { child.destination.orEmpty() })
        is SoftLineBreak, is HardLineBreak -> append("\n")
        else -> append(inlines(child))
    }
}
