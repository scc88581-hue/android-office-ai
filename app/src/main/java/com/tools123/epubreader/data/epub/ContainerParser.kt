package com.tools123.epubreader.data.epub

import com.tools123.epubreader.R
import com.tools123.epubreader.core.text
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import java.io.File

object ContainerParser {

    fun findOpfPath(root: File): String {
        val container = File(root, "META-INF/container.xml")
        if (!container.isFile) throw EpubException(text(R.string.error_not_epub))
        val doc = try {
            Jsoup.parse(container.readText(), "", Parser.xmlParser())
        } catch (e: Exception) {
            throw EpubException(text(R.string.error_container_parse))
        }
        val rootfile = doc.select("rootfile").firstOrNull()
            ?: throw EpubException(text(R.string.error_container_no_rootfile))
        val rawPath = EpubPaths.normalize(rootfile.attr("full-path"))
        if (rawPath.isBlank()) throw EpubException(text(R.string.error_rootfile_no_path))
        val path = EpubPaths.normalizeRelative(EpubPaths.decodePath(rawPath))
            ?: throw EpubException(text(R.string.error_rootfile_bad_path, rawPath))
        if (!File(root, path).isFile) throw EpubException(text(R.string.error_opf_missing, path))
        return path
    }
}
