package com.tools123.epubreader.data.library

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

internal data class CitationExcerpt(val id: Int, val text: String, val section: String, val page: Int?,
    val paragraph: Int, val line: Int?, val table: Int?, val row: Int?, val start: Int, val end: Int)
internal data class CitationView(val source: String, val name: String, val selected: Int,
    val total: Int, val excerpts: List<CitationExcerpt>)

/** Immutable source snapshots keep old answers tied to the file version actually searched. */
internal class DocumentCitationStore(context: Context) {
    private val root = File(context.filesDir,"chat-document-sources")
    fun save(session: String, fingerprint: String, name: String, doc: DocumentPassages): String {
        UUID.fromString(session)
        val id=UUID.nameUUIDFromBytes("office-locations-v2:$session:$fingerprint".toByteArray()).toString()
        val target=File(root,"$id.json")
        if(target.isFile) return id
        root.mkdirs()
        val entries=JSONArray()
        doc.entries.forEach { p -> entries.put(JSONObject().put("id",p.id).put("text",p.text)
            .put("section",p.source.section).put("page",p.source.page).put("paragraph",p.source.paragraph)
            .put("line",p.source.line).put("table",p.source.table).put("row",p.source.row)
            .put("start",p.start).put("end",p.end)) }
        val temp=File.createTempFile("snapshot-",".part",root)
        try {
            temp.writeText(JSONObject().put("name",name).put("session",session).put("entries",entries).toString())
            java.nio.file.Files.move(temp.toPath(),target.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        } finally { temp.delete() }
        return id
    }
    fun read(source: String, passage: Int): CitationView {
        require(UUID.fromString(source).toString()==source)
        val file=File(root,"$source.json")
        require(file.isFile && file.length()<=32L*1024*1024) { "Source snapshot is unavailable" }
        val snapshot=JSONObject(file.readText())
        val rows=snapshot.getJSONArray("entries")
        require(passage in 1..rows.length()) { "Citation location is invalid" }
        val excerpts=(maxOf(1,passage-1)..minOf(rows.length(),passage+1)).map { id ->
            val row=rows.getJSONObject(id-1)
            fun optional(key:String)=if(row.has(key) && !row.isNull(key)) row.getInt(key) else null
            CitationExcerpt(id,row.getString("text"),row.optString("section"),optional("page"),row.optInt("paragraph"),
                optional("line"),optional("table"),optional("row"),row.getInt("start"),row.getInt("end"))
        }
        return CitationView(source,snapshot.getString("name"),passage,rows.length(),excerpts)
    }
}

/** Only passages actually supplied to this answer may become clickable references. */
internal fun renderDocumentCitations(text: String, source: String?, allowed: Set<Int>, final: Boolean): String {
    if(source==null) return text
    val complete=if(final) text else text.replace(Regex("\\[(?:S\\d*)?$"),"")
    val used=linkedSetOf<Int>()
    val result=Regex("\\[S(\\d+)\\]").replace(complete) { match ->
        val id=match.groupValues[1].toIntOrNull()
        if(id!=null && id in allowed) { used+=id; "[$id](reader-source:$source:$id)" } else ""
    }
    return if(final && used.isEmpty() && allowed.isNotEmpty()) result+"\n\n"+
        allowed.sorted().take(8).joinToString(" ") { "[$it](reader-source:$source:$it)" } else result
}
