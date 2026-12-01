package com.tools123.epubreader.data.library

import com.tools123.epubreader.data.document.SourceTextCodec
import com.tools123.epubreader.data.document.DocxDocumentConverter
import com.tools123.epubreader.data.document.OfficeWriters
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser
import org.jsoup.safety.Safelist
import java.io.File
import java.util.zip.*

/** Bounded local document conversions. No scripts, remote fetches or source writes. */
internal object ConversionDocuments {
    fun escape(s:String)=s.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;").replace("\'","&apos;")
    fun clean(html:String):String {
        require(html.length<=8_000_000) { "Document exceeds conversion limit" }
        val doc=Jsoup.parse(html)
        doc.select("script,style,iframe,object,embed,form,input,button,textarea,select,base").remove()
        return Jsoup.clean(doc.body().html(),Safelist.relaxed().addTags("section","article","h1","h2","h3","h4","h5","h6").addProtocols("img","src","data"))
    }
    fun page(body:String,title:String)="<!doctype html><html><head><meta charset=\"utf-8\"><title>${escape(title)}</title></head><body>${clean(body)}</body></html>"
    fun markdown(text:String):String {
        val ext=listOf(org.commonmark.ext.gfm.tables.TablesExtension.create())
        val node=org.commonmark.parser.Parser.builder().extensions(ext).build().parse(text)
        return clean(org.commonmark.renderer.html.HtmlRenderer.builder().extensions(ext).sanitizeUrls(true).build().render(node))
    }
    fun text(html:String):String {
        val doc=Jsoup.parse(clean(html));doc.select("br").forEach {it.after(org.jsoup.nodes.TextNode("\n"))}
        doc.select("p,div,section,h1,h2,h3,h4,h5,h6,li,tr,pre,blockquote").forEach { it.appendText("\n") }
        return doc.body().wholeText().replace(Regex("\n{3,}"),"\n\n").trim()
    }
    fun html(source:File,scratch:File):String = when(source.extension.lowercase()) {
        "md","markdown"->markdown(SourceTextCodec.decode(source.readBytes()))
        "txt","text"->SourceTextCodec.decode(source.readBytes()).split(Regex("\r?\n")).joinToString("") {"<p>${escape(it)}</p>"}
        "html","htm","xhtml"->clean(SourceTextCodec.decode(source.readBytes()))
        "docx"->{FileAiContent.validateOfficeArchive(source);val content=DocxDocumentConverter.convert(source,scratch)
            val doc=Jsoup.parse(content.blocks.joinToString("\n") {it.html})
            doc.select("img").forEach {img->
                val image=File(scratch,img.attr("src")).canonicalFile
                if(image.toPath().startsWith(scratch.canonicalFile.toPath()) && image.isFile && image.length()<=2_000_000) {
                    val mime=when(image.extension.lowercase()) {"png"->"image/png";"jpg","jpeg"->"image/jpeg";"webp"->"image/webp";else->null}
                    if(mime!=null) img.attr("src","data:$mime;base64,"+java.util.Base64.getEncoder().encodeToString(image.readBytes())) else img.remove()
                } else img.remove()
            };clean(doc.body().html())}
        "epub"->epubHtml(source)
        else->error("Unsupported document source")
    }
    private fun entry(zip:ZipFile,name:String):String {
        val item=zip.getEntry(name) ?: error("Missing archive entry: $name")
        require(item.size in 0..8_000_000)
        return zip.getInputStream(item).use {input->val data=input.readNBytes(8_000_001);require(data.size<=8_000_000);data.toString(Charsets.UTF_8)}
    }
    private fun relative(base:String,path:String):String {
        val resolved=java.nio.file.Paths.get(base).resolve(path.substringBefore('#')).normalize().toString().replace('\\','/')
        require(!resolved.startsWith("../") && !resolved.startsWith('/') && ':' !in resolved)
        return resolved
    }
    fun epubHtml(source:File):String {
        FileAiContent.validateOfficeArchive(source)
        return ZipFile(source).use {zip->
            val container=Jsoup.parse(entry(zip,"META-INF/container.xml"),"",Parser.xmlParser())
            val opf=container.selectFirst("rootfile")?.attr("full-path") ?: error("Missing EPUB package")
            val pkg=Jsoup.parse(entry(zip,opf),"",Parser.xmlParser());val base=opf.substringBeforeLast('/',"")
            val items=pkg.select("manifest > item").associate {it.attr("id") to it.attr("href")}
            val parts=pkg.select("spine > itemref").filter {it.attr("linear")!="no"}.map {ref->
                val path=relative(base,items[ref.attr("idref")] ?: error("Missing EPUB chapter"))
                val body=Jsoup.parse(entry(zip,path)).body()
                body.select("img").forEach {img->
                    val src=img.attr("src");val image=runCatching {relative(path.substringBeforeLast('/',""),src)}.getOrNull()?.let(zip::getEntry)
                    if(image!=null && image.size in 1..2_000_000) {
                        val mime=when(image.name.substringAfterLast('.').lowercase()) {"jpg","jpeg"->"image/jpeg";"png"->"image/png";"webp"->"image/webp";else->null}
                        if(mime!=null) img.attr("src","data:$mime;base64,"+java.util.Base64.getEncoder().encodeToString(zip.getInputStream(image).use {it.readBytes()})) else img.remove()
                    } else img.remove()
                }
                "<section>${body.html()}</section>"
            }
            clean(parts.joinToString("\n"))
        }
    }
    fun writeDocx(target:File,html:String) {
        val body=Jsoup.parse(clean(html)).body()
        fun runs(e:org.jsoup.nodes.Node):String=when(e) {
            is org.jsoup.nodes.TextNode->"<w:r><w:t xml:space=\"preserve\">${escape(e.wholeText)}</w:t></w:r>"
            is Element->when(e.tagName()) {
                "br"->"<w:r><w:br/></w:r>"
                "strong","b","em","i"->{val tag=if(e.tagName() in setOf("strong","b")) "b" else "i";"<w:r><w:rPr><w:$tag/></w:rPr><w:t xml:space=\"preserve\">${escape(e.text())}</w:t></w:r>"}
                else->e.childNodes().joinToString("") {runs(it)}
            }
            else->""
        }
        fun blocks(e:Element):String=when(e.tagName()) {
            "table"->"<w:tbl>"+e.select("tr").joinToString("") {row->"<w:tr>"+row.children().joinToString("") {"<w:tc><w:p>${runs(it)}</w:p></w:tc>"}+"</w:tr>"}+"</w:tbl>"
            "p","h1","h2","h3","h4","h5","h6","li","pre","blockquote"->"<w:p>"+(if(e.tagName().startsWith('h')) "<w:pPr><w:pStyle w:val=\"Heading${e.tagName().last()}\"/></w:pPr>" else "")+runs(e)+"</w:p>"
            else->if(e.children().isEmpty()) "<w:p>${runs(e)}</w:p>" else e.children().joinToString("") {blocks(it)}
        }
        OfficeWriters.writeDocx(target,listOf(""))
        val parts=ZipFile(target).use {z->z.entries().toList().associate {it.name to z.getInputStream(it).use {it.readBytes()}}}.toMutableMap()
        parts["word/styles.xml"]=("<w:styles xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">"+(1..6).joinToString("") {level->"<w:style w:type=\"paragraph\" w:styleId=\"Heading$level\"><w:name w:val=\"heading $level\"/><w:pPr><w:outlineLvl w:val=\"${level-1}\"/></w:pPr><w:rPr><w:b/><w:sz w:val=\"${36-level*2}\"/></w:rPr></w:style>"}+"</w:styles>").toByteArray()
        parts["[Content_Types].xml"]=parts.getValue("[Content_Types].xml").toString(Charsets.UTF_8).replace("</Types>","<Override PartName=\"/word/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml\"/></Types>").toByteArray()
        parts["word/_rels/document.xml.rels"]=parts.getValue("word/_rels/document.xml.rels").toString(Charsets.UTF_8).replace("</Relationships>","<Relationship Id=\"styles\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/></Relationships>").toByteArray()
        parts["word/document.xml"]=("<?xml version=\"1.0\" encoding=\"UTF-8\"?><w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>"+blocks(body)+"<w:sectPr/></w:body></w:document>").toByteArray()
        ZipOutputStream(target.outputStream()).use {zip->parts.forEach {(name,bytes)->zip.putNextEntry(ZipEntry(name));zip.write(bytes);zip.closeEntry()}}
    }
    fun toMarkdown(html:String):String {
        fun render(node:org.jsoup.nodes.Node):String {
            if(node is org.jsoup.nodes.TextNode) return node.wholeText.replace("\\","\\\\").replace("*","\\*").replace("_","\\_").replace("[","\\[")
            if(node !is Element)return ""
            val inner=node.childNodes().joinToString("") {render(it)}
            return when(node.tagName()) {
                "h1","h2","h3","h4","h5","h6"->"\n"+"#".repeat(node.tagName().last().digitToInt())+" "+inner.trim()+"\n\n"
                "p","div","section","article"->inner.trim()+"\n\n"
                "strong","b"->"**$inner**"
                "em","i"->"*$inner*"
                "br"->"  \n"
                "li"->"- "+inner.trim()+"\n"
                "ul","ol"->"\n$inner\n"
                "blockquote"->inner.trim().lines().joinToString("\n") {"> $it"}+"\n\n"
                "pre"->"\n````\n"+node.wholeText()+"\n````\n\n"
                "code"->"`"+node.text().replace("`","\\`")+"`"
                "a"->if(node.hasAttr("href")) "[$inner]("+node.attr("href").replace(" ","%20").replace(")","%29")+")" else inner
                "table"->node.outerHtml()+"\n\n"
                "img"->if(node.attr("src").startsWith("data:")) "!["+node.attr("alt")+"]("+node.attr("src")+")" else node.attr("alt")
                else->inner
            }
        }
        return render(Jsoup.parse(clean(html)).body()).trim()+"\n"
    }
    fun writeEpub(target:File,html:String,title:String) {
        val doc=Jsoup.parse(page(html,title));doc.outputSettings().syntax(org.jsoup.nodes.Document.OutputSettings.Syntax.xml).escapeMode(org.jsoup.nodes.Entities.EscapeMode.xhtml)
        doc.selectFirst("html")!!.attr("xmlns","http://www.w3.org/1999/xhtml")
        val identifier=java.util.UUID.randomUUID().toString()
        val parts=linkedMapOf("mimetype" to "application/epub+zip","META-INF/container.xml" to "<container version=\"1.0\" xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\"><rootfiles><rootfile full-path=\"book.opf\" media-type=\"application/oebps-package+xml\"/></rootfiles></container>",
            "book.xhtml" to doc.outerHtml(),"nav.xhtml" to "<html xmlns=\"http://www.w3.org/1999/xhtml\" xmlns:epub=\"http://www.idpf.org/2007/ops\"><head><title>Contents</title></head><body><nav epub:type=\"toc\"><ol><li><a href=\"book.xhtml\">${escape(title)}</a></li></ol></nav></body></html>",
            "book.opf" to "<package xmlns=\"http://www.idpf.org/2007/opf\" version=\"3.0\" unique-identifier=\"id\"><metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><dc:identifier id=\"id\">urn:uuid:$identifier</dc:identifier><dc:title>${escape(title)}</dc:title><dc:language>und</dc:language><meta property=\"dcterms:modified\">${java.time.Instant.now().toString().substringBefore('.').removeSuffix("Z")}Z</meta></metadata><manifest><item id=\"body\" href=\"book.xhtml\" media-type=\"application/xhtml+xml\"/><item id=\"nav\" href=\"nav.xhtml\" media-type=\"application/xhtml+xml\" properties=\"nav\"/></manifest><spine><itemref idref=\"body\"/></spine></package>")
        ZipOutputStream(target.outputStream()).use {zip->parts.forEach {(name,value)->val bytes=value.toByteArray();val e=ZipEntry(name);if(name=="mimetype") {e.method=ZipEntry.STORED;e.size=bytes.size.toLong();e.crc=CRC32().apply {update(bytes)}.value};zip.putNextEntry(e);zip.write(bytes);zip.closeEntry()}}
    }
    fun parseDelimited(text:String,separator:Char,maxCells:Int = Int.MAX_VALUE):List<List<String>> {
        val rows=mutableListOf<List<String>>();var row=mutableListOf<String>();val cell=StringBuilder();var quoted=false;var i=0
        var cells = 0
        fun finishCell() {
            if (++cells > maxCells) throw CsvPreviewLimitExceeded()
            row += cell.toString()
            cell.clear()
        }
        while(i<text.length) {val c=text[i++];when {c=='"' && (quoted || cell.isEmpty())->if(quoted && i<text.length && text[i]=='"') {cell.append('"');i++} else quoted=!quoted
            c==separator && !quoted->{finishCell()}
            (c=='\n' || c=='\r') && !quoted->{if(c=='\r' && i<text.length && text[i]=='\n')i++;finishCell();rows+=row;row=mutableListOf()}
            else->cell.append(c)};require(rows.size<=100_000 && row.size<=16384 && cell.length<=1_000_000)}
        require(!quoted) {"Unclosed quoted CSV cell"};if(cell.isNotEmpty() || row.isNotEmpty()) {finishCell();rows+=row};return rows
    }
    fun delimited(rows:List<List<String>>,separator:Char)=rows.joinToString("\r\n") {row->row.joinToString(separator.toString()) {value->if(value.any {it==separator || it=='"' || it=='\r' || it=='\n'}) "\""+value.replace("\"","\"\"")+"\"" else value}}
    fun sheets(source:File):List<Pair<String,String>> = ZipFile(source).use {zip->
        val book=Jsoup.parse(entry(zip,"xl/workbook.xml"),"",Parser.xmlParser());val rels=Jsoup.parse(entry(zip,"xl/_rels/workbook.xml.rels"),"",Parser.xmlParser()).select("Relationship").associate {it.attr("Id") to it.attr("Target")}
        book.select("sheet").map {sheet->
            val path=rels[sheet.attr("r:id")] ?: error("Missing worksheet")
            sheet.attr("name") to if(path.startsWith('/')) relative("",path.removePrefix("/")) else relative("xl",path)
        }
    }
    fun sheetRows(source:File,index:Int):List<List<String>> {
        FileAiContent.validateOfficeArchive(source);val sheet=sheets(source).getOrNull(index-1) ?: error("Worksheet number does not exist")
        return ZipFile(source).use {zip->
            val shared=if(zip.getEntry("xl/sharedStrings.xml")!=null) Jsoup.parse(entry(zip,"xl/sharedStrings.xml"),"",Parser.xmlParser()).select("si").map {it.select("t").joinToString("") {it.text()}} else emptyList()
            val doc=Jsoup.parse(entry(zip,sheet.second),"",Parser.xmlParser());val rows=mutableListOf<List<String>>()
            doc.select("sheetData > row").forEach {r->val number=r.attr("r").toIntOrNull() ?: rows.size+1;require(number<=100000);while(rows.size<number-1) rows+=emptyList<String>()
                val cells=sortedMapOf<Int,String>();r.select("c").forEach {c->var column=0;c.attr("r").takeWhile(Char::isLetter).forEach {column=column*26+(it.uppercaseChar()-'A'+1)};require(column in 1..16384)
                    val value=c.selectFirst("v")?.text().orEmpty();cells[column-1]=when(c.attr("t")) {"s"->shared.getOrElse(value.toInt()) {error("Invalid shared string")};"inlineStr"->c.select("t").joinToString("") {it.text()};else->value}}
                rows+=(0..(cells.keys.maxOrNull() ?: -1)).map {cells[it].orEmpty()};require(rows.size.toLong()*(cells.keys.maxOrNull()?.plus(1) ?: 0)<=1_000_000)
            };rows
        }
    }
}
