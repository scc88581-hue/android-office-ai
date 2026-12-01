package com.tools123.epubreader.data.library

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.tools123.epubreader.core.ResourceUiText
import com.tools123.epubreader.data.document.*
import com.tools123.epubreader.data.pdf.PdfPlainText
import org.jsoup.Jsoup
import java.io.File
import java.util.UUID

data class ChatDocument(val name: String, val text: String, val blocks: List<DocumentSourceBlock> = emptyList())

suspend fun readChatDocument(context: Context, uri: Uri, forPassageSearch: Boolean = false): ChatDocument {
    val resolver = context.contentResolver
    val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    } ?: uri.lastPathSegment.orEmpty().substringAfterLast('/')
    val ext = name.substringAfterLast('.', "").lowercase()
    val format = BookFormats.fromFileName(name)
    require(ext in FileAiContent.textExtensions || ext == "pdf" ||
        format in setOf(BookFormat.DOC, BookFormat.DOCX, BookFormat.XLSX, BookFormat.PPTX, BookFormat.HTML)) {
        "请选择 PDF、Office（doc、docx、xlsx、pptx）、HTML 或文本文件"
    }
    val folder = File(context.cacheDir, "chat-documents/${UUID.randomUUID()}")
    check(folder.mkdirs()) { "无法创建文件缓存" }
    try {
        val source = File(folder, "source.$ext")
        resolver.openInputStream(uri)?.use { input ->
            source.outputStream().use { output ->
                val buffer = ByteArray(8192)
                var total = 0
                while (true) {
                    val size = input.read(buffer)
                    if (size < 0) break
                    total += size
                    require(total <= FileAiContent.MAX_BYTES) { "请选择不超过 12 MB 的文件" }
                    output.write(buffer, 0, size)
                }
            }
        } ?: error("无法打开文件")
        if (format == BookFormat.DOC) {
            val text = com.tools123.epubreader.ui.reader.CraftTools.use(context, com.tools123.epubreader.ui.reader.CraftEngine.WORD, source) {
                it.command("readerText").getString("text")
            }
            val blocks = text.lineSequence().mapIndexedNotNull { i, line ->
                line.takeIf(String::isNotBlank)?.let { DocumentSourceBlock(it, paragraph = i + 1) }
            }.toList()
            require(blocks.isNotEmpty()) { "No readable text was found." }
            return ChatDocument(name, text, blocks)
        }
        if (forPassageSearch) {
            val blocks = readSourceBlocks(context,source,name,format,File(folder,"assets"))
            require(blocks.any { it.text.isNotBlank() }) { "No readable text was found. Scanned documents require OCR first." }
            return ChatDocument(name,blocks.joinToString("\n\n") { it.text },blocks)
        }
        val text = when {
            forPassageSearch && ext in FileAiContent.textExtensions -> SourceTextCodec.decode(FileAiContent.bytes(source)).also {
                require('\u0000' !in it) { "文件包含二进制内容" }
            }
            ext in FileAiContent.textExtensions -> FileAiContent.text(source, FileAiContent.bytes(source)).text
            ext == "pdf" -> PdfPlainText.extract(context, source).also {
                require(it.isNotBlank()) { "这份 PDF 没有可提取的文字，请选择含文字层的文件" }
            }
            else -> {
                if (format != BookFormat.HTML) FileAiContent.validateOfficeArchive(source)
                DocumentConverter.convert(requireNotNull(format), source, File(folder, "assets"), ResourceUiText(context), name)
                    .chapters.joinToString("\n\n") { Jsoup.parse(it.bodyHtml).wholeText() }
            }
        }
        if (forPassageSearch) require(text.isNotBlank()) { "文件中没有可提取的文字" }
        else FileAiContent.validateLength(text)
        return ChatDocument(name, text)
    } finally { folder.deleteRecursively() }
}


/** Keep native source boundaries instead of flattening pages/headings/table rows. */
internal fun readSourceBlocks(context: Context, source: File, name: String, format: BookFormat?, assets: File): List<DocumentSourceBlock> {
    val ext=name.substringAfterLast('.').lowercase()
    if(ext in FileAiContent.textExtensions) {
        val text=SourceTextCodec.decode(FileAiContent.bytes(source))
        require('\u0000' !in text) { "File contains binary content" }
        var paragraph=0
        return text.lineSequence().mapIndexedNotNull { i,line ->
            line.takeIf(String::isNotBlank)?.let { DocumentSourceBlock(it,paragraph=++paragraph,line=i+1) }
        }.toList()
    }
    if(ext=="pdf") return PdfPlainText.pages(context,source).flatMapIndexed { page,text ->
        var paragraph=0
        text.lineSequence().mapIndexedNotNull { line,value -> value.takeIf(String::isNotBlank)?.let {
            DocumentSourceBlock(it,page=page+1,paragraph=++paragraph,line=line+1)
        } }.toList()
    }
    if(format!=BookFormat.HTML) FileAiContent.validateOfficeArchive(source)
    if (format == BookFormat.XLSX) return buildList {
        var chars = 0L
        XlsxDocumentConverter.forEachVisibleRow(source) { sheet, row, cells ->
            val block = spreadsheetRow(sheet, row, cells)
            chars += block.text.length
            require(size < 100_000 && chars <= 4_000_000L) { "Spreadsheet exceeds the document AI text limit" }
            add(block)
        }
    }
    if (format == BookFormat.PPTX) return buildList {
        var chars = 0L
        PptxDocumentConverter.visitSlideText(source) { slide, notes, text ->
            chars += text.length
            require(size < 100_000 && chars <= 4_000_000L) { "Presentation exceeds the document AI text limit" }
            add(DocumentSourceBlock(text, page = slide, section = if (notes) "Speaker notes" else "Slide", paragraph = size + 1))
        }
    }
    val parsed=when(format) {
        BookFormat.DOCX -> DocxDocumentConverter.convert(source,assets, includeImages = false)
        BookFormat.HTML -> HtmlDocumentConverter.convert(SourceTextCodec.decode(FileAiContent.bytes(source),allowDeclaration=true))
        else -> error("Unsupported document format")
    }
    val result=mutableListOf<DocumentSourceBlock>();var section="";var paragraph=0;var table=0
    for(block in parsed.blocks) {
        if(block.headingLevel!=null) section=block.headingText
        val body=Jsoup.parseBodyFragment(block.html).body()
        val rows=body.select("tr")
        if(rows.isNotEmpty()) {
            table++
            rows.forEachIndexed { i,row ->
                val text=row.children().filter { it.tagName() in setOf("td","th") }.joinToString(" | ") { it.wholeText() }
                if(text.isNotBlank()) result+=DocumentSourceBlock(text,section=section,paragraph=++paragraph,table=table,row=i+1)
            }
        } else {
            val text=body.wholeText().trim()
            if(text.isNotBlank()) result+=DocumentSourceBlock(text,section=section,paragraph=++paragraph)
        }
    }
    return result
}
