package com.tools123.epubreader.ui.shelf

import com.tools123.epubreader.data.document.BookFormat

internal data class FileTypeSvgPicture(
    val width: Float,
    val height: Float,
    val paths: List<FileTypeSvgPath>,
    val labels: List<FileTypeSvgLabel>,
)

internal data class FileTypeSvgPath(
    val data: String,
    val color: Int,
)

internal data class FileTypeSvgLabel(
    val text: String,
    val x: Float,
    val y: Float,
    val size: Float,
    val color: Int,
    val middle: Boolean,
)

internal object FileTypeSvg {
    fun asset(format: BookFormat?): String? = when {
        format?.isWordDocument == true -> "file-icons/file_type_docx.svg"
        format == BookFormat.PDF -> "file-icons/file_type_pdf.svg"
        format == BookFormat.EPUB -> "file-icons/file_type_epub.svg"
        (format == BookFormat.XLSX || format == BookFormat.CSV) -> "file-icons/file_type_xlsx.svg"
        format == BookFormat.PPTX -> "file-icons/file_type_pptx.svg"
        format == BookFormat.HTML -> "file-icons/file_type_html.svg"
        format == BookFormat.TXT -> "file-icons/file_type_txt.svg"
        format == BookFormat.MARKDOWN -> "file-icons/file_type_markdown.svg"
        else -> null
    }

    fun parse(xml: String): FileTypeSvgPicture {
        val viewBox = VIEW_BOX.find(xml)
        val width = viewBox?.groupValues?.get(3)?.toFloatOrNull() ?: 1024f
        val height = viewBox?.groupValues?.get(4)?.toFloatOrNull() ?: 1024f
        val paths = PATH.findAll(xml).mapNotNull { match ->
            val attrs = attributes(match.groupValues[1])
            val data = attrs["d"] ?: return@mapNotNull null
            val opacity = attrs["opacity"]?.toFloatOrNull() ?: 1f
            FileTypeSvgPath(data, color(attrs["fill"] ?: "#000000", opacity))
        }.toList()
        val labels = TEXT.findAll(xml).map { match ->
            val attrs = attributes(match.groupValues[1])
            FileTypeSvgLabel(
                text = match.groupValues[2].trim(),
                x = attrs["x"]?.toFloatOrNull() ?: 0f,
                y = attrs["y"]?.toFloatOrNull() ?: 0f,
                size = attrs["font-size"]?.toFloatOrNull() ?: 32f,
                color = color(attrs["fill"] ?: "#ffffff", 1f),
                middle = attrs["text-anchor"] == "middle",
            )
        }.toList()
        return FileTypeSvgPicture(width, height, paths, labels)
    }

    private fun attributes(raw: String): Map<String, String> =
        ATTR.findAll(raw).associate { it.groupValues[1] to it.groupValues[2] }

    private fun color(fill: String, opacity: Float): Int {
        val hex = fill.removePrefix("#")
        val expanded = when (hex.length) {
            3 -> hex.map { "$it$it" }.joinToString("")
            else -> hex
        }
        val value = expanded.toLongOrNull(16) ?: 0L
        val rgb = if (expanded.length == 8) (value and 0xFFFFFF) else value
        val baseAlpha = if (expanded.length == 8) ((value shr 24) and 0xFF).toInt() else 255
        val alpha = (baseAlpha * opacity).toInt().coerceIn(0, 255)
        return (alpha shl 24) or rgb.toInt()
    }

    private val VIEW_BOX = Regex("""viewBox="([0-9.]+)\s+([0-9.]+)\s+([0-9.]+)\s+([0-9.]+)"""")
    private val PATH = Regex("""<path\b([^>]*)/?>""")
    private val TEXT = Regex("""<text\b([^>]*)>([^<]*)</text>""")
    private val ATTR = Regex("""([\w:-]+)="([^"]*)"""")
}
