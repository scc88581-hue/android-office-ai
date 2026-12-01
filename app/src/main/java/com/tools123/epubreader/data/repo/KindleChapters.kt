package com.tools123.epubreader.data.repo

import com.tools123.epubreader.data.epub.ChapterPrep
import com.tools123.epubreader.data.epub.ContainerParser
import com.tools123.epubreader.data.epub.EpubPaths
import com.tools123.epubreader.data.epub.OpfParser
import com.tools123.epubreader.data.epub.TocParser
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import java.io.File
import java.util.IdentityHashMap

/** Older MOBI stores the whole novel in one HTML file with a fragment-based NCX. */
internal object KindleChapters {
    fun split(root: File, imported: ImportedBook): ImportedBook {
        val opf = OpfParser.parse(root, ContainerParser.findOpfPath(root))
        val toc = TocParser.parse(root, opf).groupBy { it.href.substringBefore('#') }
        val redirects = mutableMapOf<String, String>()
        val chapters = imported.chapters.flatMap { chapter ->
            val entries = toc[chapter.href].orEmpty()
            if (entries.size < 2) return@flatMap listOf(chapter)
            val source = File(root, chapter.href)
            val doc = Jsoup.parse(ChapterTextReader.read(source))
            val ranges = IdentityHashMap<Node, IntRange>()
            var next = 0
            fun index(node: Node) {
                val start = next++
                node.childNodes().forEach(::index)
                ranges[node] = start until next
            }
            index(doc.body())
            val starts = entries.mapNotNull { entry ->
                val fragment = entry.href.substringAfter('#', "")
                val element = if (fragment.isEmpty()) null else doc.getElementById(fragment)
                    ?: doc.getElementsByAttributeValue("name", fragment).firstOrNull()
                val position = element?.let { ranges[it]?.first } ?: return@mapNotNull null
                position to entry
            }.distinctBy { it.first }.sortedBy { it.first }
            if (starts.size < 2) return@flatMap listOf(chapter)
            // Include front matter rather than silently dropping everything before the first anchor.
            val cuts = listOf(0) + starts.map { it.first }.filter { it > 0 }
            val names = cuts.indices.map { source.nameWithoutExtension + "-kindle-" + it + ".html" }
            val hrefs = names.map { File(source.parentFile, it).relativeTo(root).invariantSeparatorsPath }
            fun partAt(position: Int): Int = cuts.binarySearch(position).let { if (it >= 0) it else -it - 2 }.coerceAtLeast(0)
            doc.body().getAllElements().forEach { element ->
                val part = partAt(ranges[element]!!.first)
                for (id in listOf(element.id(), element.attr("name")).filter { it.isNotEmpty() }) {
                    redirects[chapter.href + "#" + id] = hrefs[part] + "#" + id
                }
            }
            redirects[chapter.href] = hrefs.first()
            fun slice(node: Node, start: Int, end: Int): Node? {
                val range = ranges[node]!!
                if (range.last < start || range.first >= end) return null
                if (range.first >= start && range.last < end) return node.clone()
                if (node !is Element) return null
                return node.shallowClone().apply {
                    // An ancestor spans chapters; its id belongs only to its first part.
                    if (range.first < start) { removeAttr("id"); removeAttr("name") }
                    node.childNodes().forEach { child -> slice(child, start, end)?.let { appendChild(it) } }
                }
            }
            cuts.mapIndexed { i, start ->
                val end = cuts.getOrNull(i + 1) ?: next
                val output = doc.clone()
                output.body().replaceWith(slice(doc.body(), start, end)!!)
                val html = output.outerHtml()
                File(root, hrefs[i]).writeText(html)
                val title = starts.firstOrNull { it.first == start }?.second?.title
                    ?: imported.title
                chapter.copy(href = hrefs[i], title = title, plainText = ChapterPrep.prepare(html).plainText,
                    tocLevel = starts.firstOrNull { it.first == start }?.second?.level ?: 0)
            }
        }
        if (redirects.isNotEmpty()) {
            // Keep footnotes and internal links attached to the new chapter files.
            chapters.forEach { chapter ->
                val file = File(root, chapter.href)
                if (!file.isFile) return@forEach
                val doc = Jsoup.parse(ChapterTextReader.read(file))
                var changed = false
                doc.select("a[href]").forEach link@ { anchor ->
                    val raw = anchor.attr("href")
                    if (EpubPaths.isExternal(raw)) return@link
                    val oldPath = if (raw.startsWith("#")) {
                        // A fragment-only reference may target another slice of the original file.
                        val original = imported.chapters.firstOrNull {
                            chapter.href.startsWith(it.href.substringBeforeLast('.') + "-kindle-")
                        }?.href ?: chapter.href
                        original + raw
                    } else runCatching { EpubPaths.resolve(EpubPaths.parentDir(chapter.href), raw) }.getOrNull()
                    val target = redirects[oldPath] ?: return@link
                    val relative = File(root, target.substringBefore('#')).relativeTo(file.parentFile).invariantSeparatorsPath
                    anchor.attr("href", relative + target.substringAfter('#', "").let { if (it.isEmpty()) "" else "#" + it })
                    changed = true
                }
                if (changed) file.writeText(doc.outerHtml())
            }
        }
        return imported.copy(chapters = chapters.mapIndexed { i, chapter -> chapter.copy(spineIndex = i) })
    }
}
