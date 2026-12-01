package com.tools123.epubreader.data.library

import com.tools123.epubreader.data.pdf.PdfProgress
import android.content.Context
import androidx.core.content.FileProvider
import com.tools123.epubreader.core.AppContainer
import com.tools123.epubreader.data.document.BookFormats
import com.tools123.epubreader.data.pdf.CraftDocumentTools
import com.tools123.epubreader.ui.reader.CraftEngine
import com.tools123.epubreader.ui.reader.CraftTools
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

internal enum class ChatFileOperation(val code:String,val label:Int,val output:String) {
    OFFICE_PDF("office_to_pdf",com.tools123.epubreader.R.string.batch_office_pdf,"pdf"),
    PDF_EPUB("pdf_to_epub",com.tools123.epubreader.R.string.tools_pdf_epub,"epub"),
    PDF_MERGE("pdf_merge",com.tools123.epubreader.R.string.tools_merge,"pdf"),
    PDF_EXTRACT("pdf_extract",com.tools123.epubreader.R.string.tools_extract,"pdf"),
    PDF_OCR("pdf_chinese_ocr",com.tools123.epubreader.R.string.tools_pdf_chinese_ocr,"pdf"),
    PDF_WORD("pdf_to_word",com.tools123.epubreader.R.string.batch_pdf_word,"docx"),
    PDF_IMAGES("pdf_to_images",com.tools123.epubreader.R.string.batch_pdf_images,"zip"),
    PDF_LONG("pdf_to_long_image",com.tools123.epubreader.R.string.batch_pdf_long,"jpg"),
    ENCRYPT("pdf_encrypt",com.tools123.epubreader.R.string.batch_encrypt,"pdf"),
    DECRYPT("pdf_decrypt",com.tools123.epubreader.R.string.batch_decrypt,"pdf"),
    IMAGE_JPG("image_to_jpg",com.tools123.epubreader.R.string.batch_image_jpg,"jpg"),
    IMAGE_PNG("image_to_png",com.tools123.epubreader.R.string.batch_image_png,"png"),
    IMAGE_WEBP("image_to_webp",com.tools123.epubreader.R.string.batch_image_webp,"webp"),
    IMAGES_PDF("images_to_pdf",com.tools123.epubreader.R.string.batch_images_pdf,"pdf"),
    DOCUMENT_TXT("document_to_txt",com.tools123.epubreader.R.string.batch_document_txt,"txt"),
    TEXT_PDF("text_to_pdf",com.tools123.epubreader.R.string.batch_text_pdf,"pdf"),
    TEXT_DOCX("text_to_docx",com.tools123.epubreader.R.string.batch_text_docx,"docx"),
    HTML_PDF("html_to_pdf",com.tools123.epubreader.R.string.batch_html_pdf,"pdf"),
    TO_EPUB("text_to_epub",com.tools123.epubreader.R.string.batch_to_epub,"epub"),
    EPUB_PDF("epub_to_pdf",com.tools123.epubreader.R.string.batch_epub_pdf,"pdf"),
    EPUB_HTML("epub_to_html",com.tools123.epubreader.R.string.batch_epub_html,"html"),
    DOCX_MD("docx_to_markdown",com.tools123.epubreader.R.string.batch_docx_md,"md"),
    DOCX_HTML("docx_to_html",com.tools123.epubreader.R.string.batch_docx_html,"html"),
    HTML_DOCX("html_to_docx",com.tools123.epubreader.R.string.batch_html_docx,"docx"),
    XLSX_CSV("xlsx_to_csv",com.tools123.epubreader.R.string.batch_xlsx_csv,"csv"),
    XLSX_TSV("xlsx_to_tsv",com.tools123.epubreader.R.string.batch_xlsx_tsv,"tsv"),
    CSV_XLSX("delimited_to_xlsx",com.tools123.epubreader.R.string.batch_csv_xlsx,"xlsx");
    companion object {
        fun resolve(code:String):ChatFileOperation? {
            val normalized=when(code) {
                "txt_to_epub","markdown_to_epub","html_to_epub"->"text_to_epub"
                "txt_to_pdf","markdown_to_pdf"->"text_to_pdf"
                "txt_to_docx","markdown_to_docx","markdown_to_word"->"text_to_docx"
                "csv_to_xlsx","tsv_to_xlsx"->"delimited_to_xlsx"
                "word_to_html"->"docx_to_html";"word_to_markdown"->"docx_to_markdown"
                else->code
            }
            return entries.firstOrNull {it.code==normalized}
        }
    }
    val needsPassword get()=this==ENCRYPT || this==DECRYPT
    fun supports(name:String)=name.substringAfterLast('.').lowercase() in when(this) {
        OFFICE_PDF->setOf("docx","xlsx","pptx")
        IMAGE_JPG,IMAGE_PNG,IMAGE_WEBP,IMAGES_PDF->setOf("jpg","jpeg","png","webp")
        DOCUMENT_TXT->setOf("docx","pdf","epub")
        TEXT_PDF,TEXT_DOCX->setOf("txt","text","md","markdown")
        HTML_PDF,HTML_DOCX->setOf("html","htm","xhtml")
        TO_EPUB->setOf("txt","text","md","markdown","html","htm","xhtml")
        EPUB_PDF,EPUB_HTML->setOf("epub")
        DOCX_MD,DOCX_HTML->setOf("docx")
        XLSX_CSV,XLSX_TSV->setOf("xlsx")
        CSV_XLSX->setOf("csv","tsv")
        else->setOf("pdf")
    }
}
internal data class BatchOptions(val sheet: Int = 1, val pages: String = "")
internal data class BatchOcrProgress(val preview: com.tools123.epubreader.data.pdf.PdfOcrPreview?, val progress: PdfProgress)
internal data class BatchFile(val id:String,val name:String,val folder:String,val bytes:Long)
internal data class BatchOutcome(val input:String,val name:String,val result:String?=null,val error:String?=null)
internal data class ChatFilePlan(val id:String,val session:String,val operation:ChatFileOperation,val files:List<BatchFile>,val outcomes:List<BatchOutcome>,val limited:Boolean,val created:Long=System.currentTimeMillis(),val sourcePath:String?=null,val pages:String="")

/** Durable plans/results contain no passwords. Each job owns new output files and never overwrites input. */
internal class ChatFileOperations(private val context:Context,private val container:AppContainer) {
    private val root=File(context.filesDir,"chat-file-operations").also { it.mkdirs() }
    private val indexed=ChatIndexedFiles(context,container)
    private val copies=File(context.filesDir,"document-copies").also {it.mkdirs()}
    fun folder(plan:ChatFilePlan):String=java.text.SimpleDateFormat("yyyy-MM-dd",java.util.Locale.ROOT).format(java.util.Date(plan.created))+"/"+java.text.SimpleDateFormat("HHmmss",java.util.Locale.ROOT).format(java.util.Date(plan.created))+"-"+plan.id.take(8)
    private fun copyTarget(plan:ChatFilePlan,id:String,name:String):File {
        val safe=name.replace(Regex("[\\\\/:*?\"<>|]"),"_").take(120)
        return File(copies,folder(plan)+"/"+safe.substringBeforeLast('.')+"-"+id.take(8)+"."+name.substringAfterLast('.')).also {it.parentFile!!.mkdirs()}
    }
    suspend fun prepareLocal(source:File,displayName:String,operation:ChatFileOperation):ChatFilePlan=withContext(Dispatchers.IO) {
        require(source.isFile && source.canRead() && source.length()<=128L*1024*1024 && operation.supports(displayName))
        val id=UUID.randomUUID().toString();val session=UUID.randomUUID().toString()
        val target=File(root,"$id.input");source.inputStream().use {input->target.outputStream().use {output->val buf=ByteArray(65536);var total=0L;while(true) {ensureActive();val n=input.read(buf);if(n<0)break;total+=n;require(total<=128L*1024*1024);output.write(buf,0,n)}}}
        ChatFilePlan(id,session,operation,listOf(BatchFile("attachment:$id",displayName,source.parent.orEmpty(),target.length())),emptyList(),false,sourcePath=source.canonicalPath).also(::store)
    }

    private fun uuid(id:String)=UUID.fromString(id).toString().also { require(it==id) }
    private fun planFile(id:String)=File(root,"${uuid(id)}.plan.json")
    private fun resultMeta(id:String)=File(root,"${uuid(id)}.result.json")
    private fun resultFile(id:String,extension:String)=File(root,"${uuid(id)}.$extension")
    private fun store(plan:ChatFilePlan) {
        val value=JSONObject().put("session",plan.session).put("operation",plan.operation.code).put("limited",plan.limited).put("created",plan.created).put("sourcePath",plan.sourcePath).put("pages",plan.pages)
            .put("files",JSONArray(plan.files.map {JSONObject().put("id",it.id).put("name",it.name).put("folder",it.folder).put("bytes",it.bytes)}))
            .put("outcomes",JSONArray(plan.outcomes.map {JSONObject().put("input",it.input).put("name",it.name).put("result",it.result).put("error",it.error)}))
        val tmp=File.createTempFile("plan-",".part",root)
        try { tmp.writeText(value.toString());java.nio.file.Files.move(tmp.toPath(),planFile(plan.id).toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING) } finally {tmp.delete()}
        if(plan.outcomes.any {it.input=="attachment:${plan.id}" && it.result!=null}) File(root,"${plan.id}.input").delete()
    }
    fun load(id:String,session:String):ChatFilePlan {
        val j=JSONObject(planFile(id).readText());require(j.getString("session")==session)
        val files=j.getJSONArray("files");val outcomes=j.getJSONArray("outcomes")
        return ChatFilePlan(id,session,ChatFileOperation.entries.first {it.code==j.getString("operation")},(0 until files.length()).map {i->val r=files.getJSONObject(i);BatchFile(r.getString("id"),r.getString("name"),r.getString("folder"),r.getLong("bytes"))},
            (0 until outcomes.length()).map {i->val r=outcomes.getJSONObject(i);BatchOutcome(r.getString("input"),r.getString("name"),r.optString("result").takeIf(String::isNotBlank),r.optString("error").takeIf(String::isNotBlank))},j.optBoolean("limited"),j.optLong("created",planFile(id).lastModified()),j.optString("sourcePath").takeIf {it.isNotEmpty()},j.optString("pages"))
    }
    suspend fun prepare(session:String,code:String,query:String,extension:String,attachment:JSONObject?=null,pages:String=""):ChatFilePlan = withContext(Dispatchers.IO) {
        uuid(session)
        val operation=ChatFileOperation.resolve(code) ?: error("Unsupported file operation")
        val id=UUID.randomUUID().toString();val items=mutableListOf<BatchFile>()
        if(attachment!=null && operation.supports(attachment.optString("name"))) {
            val encoded=attachment.getString("data");require(encoded.length<=17_000_000)
            val bytes=android.util.Base64.decode(encoded,android.util.Base64.DEFAULT)
            File(root,"$id.input").writeBytes(bytes)
            items+=BatchFile("attachment:$id",attachment.getString("name").substringAfterLast('/').substringAfterLast('\\'),context.getString(com.tools123.epubreader.R.string.batch_current_attachment),bytes.size.toLong())
        }
        val matches=indexed.search(session,query.take(160),extension.take(16),0,operation)
        items+=matches.filter {operation.supports(it.getString("name"))}.map {BatchFile("indexed:"+it.getString("id"),it.getString("name"),it.getString("folder"),it.getLong("bytes"))}
        val results=root.listFiles().orEmpty().filter {it.name.endsWith(".result.json")}.mapNotNull {runCatching {JSONObject(it.readText())}.getOrNull()}
            .filter {it.optString("session")==session && operation.supports(it.optString("name")) && indexedNameMatches(it.optString("name"),query,extension)}
        items.addAll(0,results.takeLast(20).map {BatchFile("result:"+it.getString("id"),it.getString("name"),context.getString(com.tools123.epubreader.R.string.batch_this_chat),it.getLong("bytes"))})
        ChatFilePlan(id,session,operation,items,emptyList(),matches.size>=30 || results.size>20,pages=pages.take(160)).also(::store)
    }
    suspend fun decryptPlan(id:String,session:String):ChatFilePlan = withContext(Dispatchers.IO) {
        val meta=result(id,session).second
        ChatFilePlan(UUID.randomUUID().toString(),session,ChatFileOperation.DECRYPT,listOf(BatchFile("result:$id",meta.getString("name"),context.getString(com.tools123.epubreader.R.string.batch_this_chat),meta.getLong("bytes"))),emptyList(),false).also(::store)
    }
    suspend fun localPlans(source:File):List<ChatFilePlan> = withContext(Dispatchers.IO) {
        root.listFiles().orEmpty().filter {it.name.endsWith(".plan.json")}.sortedByDescending {it.lastModified()}.take(1000).mapNotNull {file->
            runCatching {val meta=JSONObject(file.readText());if(meta.optString("sourcePath")==source.canonicalPath) load(file.name.removeSuffix(".plan.json"),meta.getString("session")) else null}.getOrNull()
        }.take(20)
    }
    fun result(id:String,session:String):Pair<File,JSONObject> {
        val meta=JSONObject(resultMeta(id).readText());require(meta.getString("session")==session)
        val ext=meta.getString("extension");require(ext in setOf("pdf","docx","zip","jpg","png","webp","txt","epub","html","md","csv","tsv","xlsx"))
        var relative=meta.optString("copyPath")
        if(relative.isEmpty()) {
            val legacy=resultFile(id,ext);require(legacy.isFile)
            val oldPlan=root.listFiles().orEmpty().filter {it.name.endsWith(".plan.json")}.take(1000).firstNotNullOfOrNull {file->
                runCatching {val candidate=load(file.name.removeSuffix(".plan.json"),session);candidate.takeIf {it.outcomes.any {outcome->outcome.result==id}}}.getOrNull()
            } ?: ChatFilePlan(id,session,ChatFileOperation.OFFICE_PDF,emptyList(),emptyList(),false,resultMeta(id).lastModified())
            val moved=copyTarget(oldPlan,id,meta.getString("name"))
            if(!moved.exists()) legacy.copyTo(moved)
            require(sha256(legacy)==sha256(moved))
            relative=moved.relativeTo(copies).path;meta.put("copyPath",relative)
            val temp=File.createTempFile("result-",".part",root)
            try {temp.writeText(meta.toString());java.nio.file.Files.move(temp.toPath(),resultMeta(id).toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING)} finally {temp.delete()}
            legacy.delete()
        }
        val file=File(copies,relative).canonicalFile
        require(file.toPath().startsWith(copies.canonicalFile.toPath()) && file.isFile)
        return file to meta
    }
    companion object {private val opening=kotlinx.coroutines.sync.Mutex()}
    suspend fun open(id:String,session:String):String=opening.withLock {
        withContext(Dispatchers.IO) {
            val (file,meta)=result(id,session)
            require(!meta.optBoolean("encrypted")) {"Decrypt this PDF before reading"}
            val saved=meta.optString("book").takeIf {it.isNotEmpty()}?.let {container.books.book(it)}
            if(saved!=null && !TrashStore.get(context).contains("book",saved.id) && File(saved.filePath).isFile) return@withContext saved.id
            val book=container.importer.importFromFile(file,meta.getString("name")).book.id
            meta.put("book",book)
            val temp=File.createTempFile("result-",".part",root)
            try {temp.writeText(meta.toString());java.nio.file.Files.move(temp.toPath(),resultMeta(id).toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING)} finally {temp.delete()}
            book
        }
    }
    suspend fun run(id:String,session:String,selected:Set<String>,password:String,options:BatchOptions=BatchOptions(),ocrProgress:(BatchOcrProgress)->Unit={},update:(ChatFilePlan)->Unit):ChatFilePlan = withContext(Dispatchers.IO) {
        var plan=load(id,session)
        require(selected.size in 1..20 && selected.all { key->plan.files.any {it.id==key} })
        require(!plan.operation.needsPassword || password.isNotEmpty())
        if (selected.all { key -> plan.outcomes.any { it.input == key && it.result != null } }) return@withContext plan
        if (plan.operation in setOf(ChatFileOperation.IMAGES_PDF, ChatFileOperation.PDF_MERGE)) {
            val done = combineFiles(plan, selected)
            plan = done
            withContext(Dispatchers.Main) { update(done) }
            return@withContext done
        }
        for(item in plan.files.filter {it.id in selected && plan.outcomes.none {out->out.input==it.id && out.result!=null}}) {
            ensureActive()
            val directory=File(context.cacheDir,"chat-operation-${UUID.randomUUID()}").also {it.mkdirs()}
            val resultId=UUID.randomUUID().toString()
            val suffix = when (plan.operation) {
                ChatFileOperation.PDF_OCR -> "-ocr"
                ChatFileOperation.PDF_EPUB, ChatFileOperation.TO_EPUB -> ""
                ChatFileOperation.ENCRYPT -> "-locked"
                ChatFileOperation.DECRYPT -> "-open"
                else -> "-converted"
            }
            val stem = item.name.substringBeforeLast('.')
            val keepSourceName = plan.operation == ChatFileOperation.PDF_OCR || plan.operation.output == "epub"
            val name = if (keepSourceName) {
                com.tools123.epubreader.ui.reader.craftExportNames(stem + "." + plan.operation.output, suffix).first()
            } else stem.take(100) + suffix + "." + plan.operation.output
            val output = if (keepSourceName) {
                File(File(copies,folder(plan)),resultId).also { it.mkdirs() }.resolve(name)
            } else copyTarget(plan,resultId,name)
            try {
                require(item.bytes<=128L*1024*1024) {"File exceeds 128 MB"}
                val input=File(directory,item.name.substringAfterLast('/').substringAfterLast('\\').take(160))
                when(item.id.substringBefore(':')) {
                    "indexed" -> indexed.stage(item.id.substringAfter(':'),session,input)
                    "result" -> result(item.id.substringAfter(':'),session).first.copyTo(input)
                    "attachment" -> {require(item.id.substringAfter(':')==id);File(root,"$id.input").copyTo(input)}
                    else -> error("Invalid input")
                }
                require(input.isFile && input.length()<=128L*1024*1024)
                val op=plan.operation
                if (op == ChatFileOperation.PDF_OCR) {
                    var preview: com.tools123.epubreader.data.pdf.PdfOcrPreview? = null
                    com.tools123.epubreader.data.pdf.ChinesePdfOcr.write(context, input, output,
                        { preview = it; ocrProgress(BatchOcrProgress(it, PdfProgress())) },
                        { ocrProgress(BatchOcrProgress(preview, it)) }) { Unit }
                } else if (op == ChatFileOperation.PDF_EPUB) {
                    com.tools123.epubreader.data.pdf.PdfToEpub.write(context,input,output,input.nameWithoutExtension) { ocrProgress(BatchOcrProgress(null, it)) }
                } else withTimeout(5*60_000L) {
                    when(op) {
                        ChatFileOperation.OFFICE_PDF -> CraftTools.officePdf(context,input,requireNotNull(CraftEngine.forFormat(BookFormats.fromFileName(item.name))),output)
                        ChatFileOperation.PDF_EXTRACT -> {
                            val count = CraftDocumentTools.count(context,input)
                            val pages = com.tools123.epubreader.data.pdf.PdfPages.parse(options.pages,count)
                            require(pages.isNotEmpty()) { context.getString(com.tools123.epubreader.R.string.tools_error_pages) }
                            CraftDocumentTools.pdf(context,listOf(input),output,"extract",JSONObject().put("pages",JSONArray(pages.map { it-1 })))
                        }
                        ChatFileOperation.PDF_WORD -> CraftDocumentTools.pdf(context,listOf(input),output,"docx")
                        ChatFileOperation.PDF_IMAGES -> CraftDocumentTools.pageImages(context,input,output,false)
                        ChatFileOperation.PDF_LONG -> CraftDocumentTools.pageImages(context,input,output,true)
                        ChatFileOperation.ENCRYPT,ChatFileOperation.DECRYPT -> CraftDocumentTools.pdf(context,listOf(input),output,if(op==ChatFileOperation.ENCRYPT) "encrypt" else "decrypt",JSONObject().put("password",password))
                        else -> ExtendedFileConversions.convert(context,op,input,output,directory,options.sheet)

                    }
                }
                ensureActive();require(output.isFile && output.length()>0)
                if(op.output=="pdf") {
                    com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(context)
                    com.tom_roush.pdfbox.pdmodel.PDDocument.load(output,if(op==ChatFileOperation.ENCRYPT) password else "",com.tom_roush.pdfbox.io.MemoryUsageSetting.setupTempFileOnly()).use {pdf->
                        require(pdf.numberOfPages>0 && pdf.isEncrypted==(op==ChatFileOperation.ENCRYPT)) {"PDF validation failed"}
                    }
                } else if(op.output=="docx") FileAiContent.validateOfficeArchive(output)
                resultMeta(resultId).writeText(JSONObject().put("id",resultId).put("session",session).put("name",name).put("extension",op.output).put("encrypted",op==ChatFileOperation.ENCRYPT).put("bytes",output.length()).put("copyPath",output.relativeTo(copies).path).toString())
                plan=plan.copy(outcomes=plan.outcomes.filterNot {it.input==item.id}+BatchOutcome(item.id,name,resultId))
            } catch(e:TimeoutCancellationException) {
                currentCoroutineContext().ensureActive();output.delete();resultMeta(resultId).delete()
                plan=plan.copy(outcomes=plan.outcomes.filterNot {it.input==item.id}+BatchOutcome(item.id,item.name,error=context.getString(com.tools123.epubreader.R.string.batch_failed)))
            } catch(e:CancellationException) {output.delete();resultMeta(resultId).delete();throw e}
            catch(e:Exception) {
                output.delete();resultMeta(resultId).delete()
                plan=plan.copy(outcomes=plan.outcomes.filterNot {it.input==item.id}+BatchOutcome(item.id,item.name,error=context.getString(com.tools123.epubreader.R.string.batch_failed)))
            } finally {directory.deleteRecursively()}
            store(plan);withContext(Dispatchers.Main) {update(plan)}
        }
        plan
    }
    private suspend fun combineFiles(plan:ChatFilePlan,selected:Set<String>):ChatFilePlan {
        val items = if (plan.operation == ChatFileOperation.PDF_MERGE) {
            require(selected.size >= 2)
            selected.map { id -> plan.files.first { it.id == id } }
        } else plan.files.filter {it.id in selected}.sortedWith(compareBy<BatchFile> {it.name.lowercase()}.thenBy {it.id})
        require(items.sumOf { it.bytes } <= 128L*1024*1024)
        val directory=File(context.cacheDir,"image-batch-${UUID.randomUUID()}").also {it.mkdirs()}
        val resultId=UUID.randomUUID().toString();val name=items.first().name.substringBeforeLast('.').take(80)+"-combined.pdf";val output=copyTarget(plan,resultId,name)
        try {
            val inputs=items.mapIndexed {index,item->
                currentCoroutineContext().ensureActive();val input=File(directory,"$index.${item.name.substringAfterLast('.')}")
                when(item.id.substringBefore(':')) {
                    "indexed"->indexed.stage(item.id.substringAfter(':'),plan.session,input)
                    "result"->result(item.id.substringAfter(':'),plan.session).first.copyTo(input)
                    "attachment"-> {require(item.id=="attachment:${plan.id}");File(root,"${plan.id}.input").copyTo(input)}
                    else->error("Invalid image input")
                };input
            }
            require(inputs.sumOf {it.length()}<=128L*1024*1024)
            if (plan.operation == ChatFileOperation.PDF_MERGE) CraftDocumentTools.pdf(context,inputs,output,"merge")
            else ExtendedFileConversions.imagesPdf(inputs,output)
            resultMeta(resultId).writeText(JSONObject().put("id",resultId).put("session",plan.session).put("name",name).put("extension","pdf").put("encrypted",false).put("bytes",output.length()).put("copyPath",output.relativeTo(copies).path).toString())
            val done=plan.copy(outcomes=plan.outcomes.filterNot {it.input in selected}+items.map {BatchOutcome(it.id,name,resultId)})
            store(done);return done
        } catch(e:Exception) {output.delete();resultMeta(resultId).delete();throw e}
        finally {directory.deleteRecursively()}
    }

}
