package com.tools123.epubreader.data.library

import android.content.Context
import android.graphics.*
import android.graphics.pdf.PdfDocument
import android.text.*
import com.tools123.epubreader.data.document.OfficeWriters
import com.tools123.epubreader.data.document.SourceTextCodec
import com.tools123.epubreader.data.pdf.CraftDocumentTools
import kotlinx.coroutines.*
import java.io.File

internal object ExtendedFileConversions {
    suspend fun convert(context:Context,op:ChatFileOperation,input:File,output:File,scratch:File,sheet:Int) {
        currentCoroutineContext().ensureActive()
        when(op) {
            ChatFileOperation.IMAGE_JPG,ChatFileOperation.IMAGE_PNG,ChatFileOperation.IMAGE_WEBP->image(input,output,op.output)
            ChatFileOperation.XLSX_CSV,ChatFileOperation.XLSX_TSV->output.writeText(ConversionDocuments.delimited(ConversionDocuments.sheetRows(input,sheet),if(op==ChatFileOperation.XLSX_CSV) ',' else '\t'))
            ChatFileOperation.CSV_XLSX->{require(input.length()<=8_000_000);OfficeWriters.writeXlsx(output,ConversionDocuments.parseDelimited(SourceTextCodec.decode(input.readBytes()).removePrefix("\uFEFF"),if(input.extension=="tsv") '\t' else ','))}
            ChatFileOperation.DOCUMENT_TXT-> {
                val text=if(input.extension=="pdf") CraftDocumentTools.text(context,input) else ConversionDocuments.text(ConversionDocuments.html(input,scratch))
                require(text.isNotBlank()) {"No extractable text; use OCR for scanned documents"};output.writeText(text)
            }
            else->{
                require(input.length()<=128L*1024*1024)
                val html=ConversionDocuments.html(input,scratch)
                when(op) {
                    ChatFileOperation.TEXT_PDF,ChatFileOperation.HTML_PDF,ChatFileOperation.EPUB_PDF->htmlPdf(html,output)
                    ChatFileOperation.TEXT_DOCX,ChatFileOperation.HTML_DOCX->ConversionDocuments.writeDocx(output,html)
                    ChatFileOperation.TO_EPUB->ConversionDocuments.writeEpub(output,html,input.nameWithoutExtension)
                    ChatFileOperation.EPUB_HTML,ChatFileOperation.DOCX_HTML->output.writeText(ConversionDocuments.page(html,input.nameWithoutExtension))
                    ChatFileOperation.DOCX_MD->output.writeText(ConversionDocuments.toMarkdown(html))
                    else->error("Unsupported conversion")
                }
            }
        }
    }
    private fun decode(file:File,forPdf:Boolean=false):Bitmap {
        val bounds=BitmapFactory.Options().apply {inJustDecodeBounds=true};BitmapFactory.decodeFile(file.path,bounds)
        require(bounds.outWidth>0 && bounds.outHeight>0 && bounds.outWidth.toLong()*bounds.outHeight<=24_000_000) {"Image exceeds 24 megapixels"}
        val options=BitmapFactory.Options().apply {inSampleSize=1}
        if(forPdf) options.inSampleSize=conversionImageSample(bounds.outWidth,bounds.outHeight)
        val bitmap=BitmapFactory.decodeFile(file.path,options) ?: error("Unreadable image")
        val orientation=runCatching {android.media.ExifInterface(file.path).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION,1)}.getOrDefault(1)
        return try {com.tools123.epubreader.data.image.ImagePreparer.applyOrientation(bitmap,orientation).also {if(it!==bitmap)bitmap.recycle()}}
        catch(e:Exception) {bitmap.recycle();throw e}
    }
    private fun image(input:File,output:File,extension:String) {
        val bitmap=decode(input)
        try {
            val opaque=if(extension=="jpg" && bitmap.hasAlpha()) Bitmap.createBitmap(bitmap.width,bitmap.height,Bitmap.Config.ARGB_8888).also {Canvas(it).apply {drawColor(Color.WHITE);drawBitmap(bitmap,0f,0f,null)}} else bitmap
            try {output.outputStream().use {check(opaque.compress(when(extension) {"jpg"->Bitmap.CompressFormat.JPEG;"png"->Bitmap.CompressFormat.PNG;else->Bitmap.CompressFormat.WEBP_LOSSLESS},92,it))}}
            finally {if(opaque!==bitmap) opaque.recycle()}
        } finally {bitmap.recycle()}
    }
    suspend fun imagesPdf(inputs:List<File>,output:File) {
        val pdf=PdfDocument()
        try {inputs.forEachIndexed {index,file->currentCoroutineContext().ensureActive();val bitmap=decode(file,true)
            try {val page=pdf.startPage(PdfDocument.PageInfo.Builder(595,842,index+1).create());page.canvas.drawColor(Color.WHITE)
                val scale=minOf(523f/bitmap.width,770f/bitmap.height);val w=bitmap.width*scale;val h=bitmap.height*scale
                page.canvas.drawBitmap(bitmap,null,RectF((595-w)/2,(842-h)/2,(595+w)/2,(842+h)/2),Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG));pdf.finishPage(page)
            } finally {bitmap.recycle()}}
            output.outputStream().use(pdf::writeTo)
        } finally {pdf.close()}
    }
    private suspend fun htmlPdf(html:String,output:File) {
        val bitmaps=mutableListOf<Bitmap>()
        val content=Html.fromHtml(ConversionDocuments.clean(html),Html.FROM_HTML_MODE_LEGACY,Html.ImageGetter {source->
            if(!source.startsWith("data:image/") || source.length>3_000_000) null else runCatching {
                val bytes=android.util.Base64.decode(source.substringAfter(','),android.util.Base64.DEFAULT)
                val bounds=BitmapFactory.Options().apply {inJustDecodeBounds=true};BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
                require(bounds.outWidth.toLong()*bounds.outHeight in 1..24_000_000)
                val bitmap=BitmapFactory.decodeByteArray(bytes,0,bytes.size) ?: error("Image decoding failed");bitmaps+=bitmap
                android.graphics.drawable.BitmapDrawable(android.content.res.Resources.getSystem(),bitmap).apply {val scale=minOf(523f/bitmap.width,700f/bitmap.height,1f);setBounds(0,0,(bitmap.width*scale).toInt(),(bitmap.height*scale).toInt())}
            }.getOrNull()
        },null)
        require(content.isNotBlank()) {"No document text"}
        val paint=TextPaint(Paint.ANTI_ALIAS_FLAG).apply {color=Color.BLACK;textSize=12f}
        val layout=StaticLayout.Builder.obtain(content,0,content.length,paint,523).setIncludePad(false).setLineSpacing(3f,1f).setBreakStrategy(Layout.BREAK_STRATEGY_HIGH_QUALITY).build()
        val pdf=PdfDocument()
        try {
            var line=0;var pageNumber=0
            while(line<layout.lineCount) {
                currentCoroutineContext().ensureActive();require(++pageNumber<=2000)
                val top=layout.getLineTop(line);var end=line+1
                while(end<layout.lineCount && layout.getLineBottom(end)-top<=770)end++
                val bottom=layout.getLineBottom(end-1)
                val page=pdf.startPage(PdfDocument.PageInfo.Builder(595,842,pageNumber).create())
                page.canvas.drawColor(Color.WHITE);page.canvas.save();page.canvas.clipRect(36f,36f,559f,36f+bottom-top);page.canvas.translate(36f,36f-top);layout.draw(page.canvas);page.canvas.restore();pdf.finishPage(page);line=end
            }
            output.outputStream().use(pdf::writeTo)
        } finally {pdf.close();bitmaps.forEach {it.recycle()}}
    }
}

internal fun conversionImageSample(width:Int,height:Int):Int {
    require(width>0 && height>0)
    var sample=1
    while(maxOf(width,height)/sample>1600) sample*=2
    return sample
}
