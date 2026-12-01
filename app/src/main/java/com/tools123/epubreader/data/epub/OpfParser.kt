package com.tools123.epubreader.data.epub

import com.tools123.epubreader.R
import com.tools123.epubreader.core.text
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.parser.Parser
import java.io.File

object OpfParser {

    private val WHITESPACE = Regex("\\s+")

    fun parse(root: File, opfPath: String): OpfDocument {
        val normalizedOpfPath = EpubPaths.normalizeRelative(EpubPaths.decodePath(EpubPaths.normalize(opfPath)))
            ?: throw EpubException(text(R.string.error_opf_path, opfPath))
        val opfFile = File(root, normalizedOpfPath)
        val doc = try {
            Jsoup.parse(opfFile.readText(), "", Parser.xmlParser())
        } catch (e: Exception) {
            throw EpubException(text(R.string.error_opf_parse, e.message.orEmpty()))
        }
        val opfDir = EpubPaths.parentDir(normalizedOpfPath)

        fun resolve(href: String): String = EpubPaths.resolve(opfDir, href)

        val manifest = doc.select("manifest > item").mapNotNull { item ->
            val id = item.attr("id")
            val href = item.attr("href")
            if (id.isBlank() || href.isBlank()) null else ManifestItem(
                id = id,
                href = resolve(href),
                mediaType = item.attr("media-type"),
                properties = item.attr("properties"),
            )
        }
        if (manifest.isEmpty()) throw EpubException(text(R.string.error_opf_no_manifest))

        val byId = manifest.associateBy { it.id }
        val spine = doc.select("spine > itemref").mapNotNull { ref ->
            val idref = ref.attr("idref")
            val item = byId[idref] ?: return@mapNotNull null
            SpineItem(href = item.href, mediaType = item.mediaType)
        }
        if (spine.isEmpty()) throw EpubException(text(R.string.error_opf_no_spine))

        val metadata = readMetadata(doc, manifest)

        val navPath = manifest.firstOrNull { hasProperty(it, "nav") }?.href?.substringBefore('#')
        val ncxId = doc.select("spine")?.firstOrNull()?.attr("toc").orEmpty()
        val ncxPath = ncxId.takeIf { it.isNotBlank() }?.let { byId[it]?.href }?.substringBefore('#')

        return OpfDocument(
            metadata = metadata,
            spine = spine,
            manifest = manifest,
            opfPath = normalizedOpfPath,
            navPath = navPath,
            ncxPath = ncxPath,
            progression = if (doc.selectFirst("spine")?.attr("page-progression-direction") == "rtl") "rtl" else "ltr",
        )
    }

    private fun readMetadata(doc: Document, manifest: List<ManifestItem>): EpubMetadata {
        val title = runCatching { firstText(doc, "metadata > dc|title, metadata title") }.getOrNull()
            ?.takeIf { it.isNotBlank() }
        val author = runCatching { firstText(doc, "metadata > dc|creator, metadata creator") }.getOrNull()
            ?.takeIf { it.isNotBlank() }
        val language = runCatching { firstText(doc, "metadata > dc|language, metadata language") }.getOrNull()
            ?.takeIf { it.isNotBlank() }
        val coverHref = runCatching { readCoverHref(doc, manifest) }.getOrNull()
        return EpubMetadata(title, author, language, coverHref)
    }

    private fun readCoverHref(doc: Document, manifest: List<ManifestItem>): String? {
        manifest.firstOrNull { hasProperty(it, "cover-image") }?.let { return it.href }
        val coverId = doc.select("metadata > meta[name=cover]")?.firstOrNull()?.attr("content").orEmpty()
        return coverId.takeIf { it.isNotBlank() }?.let { id -> manifest.firstOrNull { it.id == id }?.href }
    }

    private fun firstText(doc: Document, selector: String): String? =
        doc.select(selector)?.firstOrNull()?.text()?.trim()

    private fun hasProperty(item: ManifestItem, name: String): Boolean =
        item.properties.split(WHITESPACE).any { it == name }
}
