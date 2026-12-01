package com.tools123.epubreader.data.epub

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser
import java.io.File

object TocParser {

    private val WHITESPACE = Regex("\\s+")

    fun parse(root: File, opf: OpfDocument): List<TocEntry> {
        opf.navPath?.let { navPath ->
            val nav = File(root, navPath)
            if (nav.isFile) {
                val entries = parseNav(nav, baseDir(navPath))
                if (entries.isNotEmpty()) return entries
            }
        }
        opf.ncxPath?.let { ncxPath ->
            val ncx = File(root, ncxPath)
            if (ncx.isFile) {
                val entries = parseNcx(ncx, baseDir(ncxPath))
                if (entries.isNotEmpty()) return entries
            }
        }
        return opf.spine.mapIndexed { index, item ->
            TocEntry(null, item.href, 0)
        }
    }

    private fun baseDir(filePath: String): String = EpubPaths.parentDir(filePath)

    private fun join(baseDir: String, href: String): String = EpubPaths.resolve(baseDir, href)

    private fun parseNav(navFile: File, baseDir: String): List<TocEntry> {
        val doc = runCatching { Jsoup.parse(navFile.readText(), "", Parser.xmlParser()) }.getOrNull()
            ?: return emptyList()
        val nav = doc.allElements.firstOrNull { localName(it) == "nav" && isTocNav(it) } ?: return emptyList()
        val rootList = nav.childrenNamed("ol").firstOrNull() ?: return emptyList()
        return walkNavList(rootList, baseDir, 0)
    }

    private fun isTocNav(nav: Element): Boolean {
        val types = nav.attr("epub:type").ifBlank { nav.attr("type") }
        return types.split(WHITESPACE).any { it == "toc" }
    }

    private fun walkNavList(list: Element, baseDir: String, level: Int): List<TocEntry> {
        val out = mutableListOf<TocEntry>()
        for (li in list.childrenNamed("li")) {
            val anchor = li.childrenNamed("a").firstOrNull() ?: li.childrenNamed("span").firstOrNull()
            val title = anchor?.text()?.trim().orEmpty()
            val href = anchor?.attr("href").orEmpty()
            if (title.isNotEmpty() && href.isNotBlank()) {
                out += TocEntry(title, join(baseDir, href), level)
            }
            val childList = li.childrenNamed("ol").firstOrNull()
            if (childList != null) out += walkNavList(childList, baseDir, level + 1)
        }
        return out
    }

    private fun parseNcx(ncxFile: File, baseDir: String): List<TocEntry> {
        val doc = runCatching { Jsoup.parse(ncxFile.readText(), "", Parser.xmlParser()) }.getOrNull()
            ?: return emptyList()
        val navMap = doc.allElements.firstOrNull { localName(it) == "navMap" } ?: return emptyList()
        val out = mutableListOf<TocEntry>()
        fun walk(element: Element, level: Int) {
            for (child in element.childrenNamed("navPoint")) {
                val title = child.childrenNamed("navLabel").firstOrNull()
                    ?.allElements?.firstOrNull { localName(it) == "text" }?.text()?.trim()
                val src = child.childrenNamed("content").firstOrNull()?.attr("src").orEmpty()
                if (!title.isNullOrEmpty() && src.isNotBlank()) {
                    out += TocEntry(title, join(baseDir, src), level)
                }
                walk(child, level + 1)
            }
        }
        walk(navMap, 0)
        return out
    }

    private fun localName(element: Element): String {
        val name = element.tagName()
        return name.substringAfterLast(':').substringAfterLast('|')
    }

    private fun Element.childrenNamed(name: String): List<Element> =
        children().filter { localName(it) == name }
}
