package com.tools123.epubreader.net

import com.tools123.epubreader.data.library.DocumentPassages
import com.tools123.epubreader.data.offline.ChatMessage
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import com.tools123.epubreader.data.document.SheetCell
import org.junit.Test

class DocumentChatTest {
    private val doc=DocumentPassages((1..55).joinToString("\n") { index ->
        "Section $index "+"background material ".repeat(55)+when(index) {
            25 -> " Orchid owner is Finch."
            50 -> " Finch verification code is ALPHA749."
            55 -> " Final-marker."
            else -> ""
        }
    })
    private fun tool(name:String,args:JsonObject=JsonObject(emptyMap()),anthropic:Boolean=false):String = if(anthropic)
        buildJsonObject { putJsonArray("content") { add(buildJsonObject { put("type","tool_use");put("id","call-$name");put("name",name);put("input",args) }) } }.toString()
        else buildJsonObject { putJsonArray("choices") { add(buildJsonObject { putJsonObject("message") {
            put("role","assistant");put("content",JsonNull);putJsonArray("tool_calls") { add(buildJsonObject {
                put("id","call-$name");put("type","function");putJsonObject("function") { put("name",name);put("arguments",args.toString()) }
            }) }
        } }) } }.toString()
    private fun answer(text:String) = buildJsonObject { putJsonArray("choices") { add(buildJsonObject { putJsonObject("message") { put("content",text) } }) } }.toString()

    @Test fun multiHopRetrievalCollectsDistantEvidenceAndNotTheWholeDocument() = runBlocking {
        val seen=mutableListOf<String>()
        val api=client { request ->
            seen+=request
            when(seen.size) {
                1 -> tool("search_document",buildJsonObject { put("query","Orchid") })
                2 -> { assertTrue(request.contains("owner is Finch"));tool("search_document",buildJsonObject { put("query","Finch verification") }) }
                3 -> { assertTrue(request.contains("ALPHA749"));tool("answer_document") }
                else -> answer("ALPHA749 [S50]")
            }
        }
        val result=api.documentChat(config,"qa.txt",doc,listOf(ChatMessage("user","What is the verification code for Orchid's owner?")),{}, {},false,false,emptySet(),"00000000-0000-0000-0000-000000000001")
        assertTrue(result.contains("reader-source:00000000-0000-0000-0000-000000000001:50"))
        assertEquals(4,seen.size)
        assertFalse(seen.first().contains("ALPHA749"))
        assertTrue(seen.last().contains("owner is Finch"))
        assertFalse(seen.last().contains("Final-marker"))
    }
    @Test fun duplicateSearchStopsWithoutLooping() = runBlocking {
        var calls=0
        val api=client { request -> calls++;if(request.contains("\"tool_choice\"")) tool("search_document",buildJsonObject { put("query","Orchid") }) else answer("Owner Finch [S25]") }
        val result=api.documentChat(config,"qa.txt",doc,listOf(ChatMessage("user","Who owns Orchid?")),{}, {},false,false,emptySet())
        assertTrue(result.contains("Finch"));assertEquals(3,calls)
    }
    @Test fun noMatchDoesNotCreateClickableFabricatedCitation() = runBlocking {
        var calls=0
        val api=client { request -> calls++;if(request.contains("\"tool_choice\"")) tool("search_document",buildJsonObject { put("query","nonexistent$calls") }) else answer("Not found [S999]") }
        val result=api.documentChat(config,"qa.txt",doc,listOf(ChatMessage("user","Find an absent fact")),{}, {},false,false,emptySet(),"00000000-0000-0000-0000-000000000001")
        assertEquals(4,calls);assertFalse(result.contains("reader-source:"));assertFalse(result.contains("999"))
    }
    @Test fun wholeDocumentSummaryIncludesEveryPassageWithBoundedInputs() = runBlocking {
        val mapped=mutableListOf<String>();var first=true
        val api=client { request ->
            val obj=Json.parseToJsonElement(request).jsonObject
            if(first) { first=false;tool("summarize_document") }
            else { if(obj["stream"]?.jsonPrimitive?.booleanOrNull==false) mapped+=request;answer("summary [S25]") }
        }
        api.documentChat(config,"qa.txt",doc,listOf(ChatMessage("user","总结整份文档")),{}, {},false,false,emptySet())
        assertTrue(mapped.size>1)
        doc.entries.forEach { p -> assertTrue("Missing ${p.id}",mapped.any { "[S${p.id}]" in it }) }
        assertTrue(mapped.all { it.length<14000 })
    }
    @Test fun anthropicToolResultsUseTheProviderProtocol() = runBlocking {
        var count=0
        val api=client { request ->
            count++
            when(count) {
                1 -> tool("search_document",buildJsonObject { put("query","Orchid") },true)
                2 -> { assertTrue(request.contains("tool_result"));assertTrue(request.contains("tool_use_id"));tool("answer_document",anthropic=true) }
                else -> """{"content":[{"type":"text","text":"Finch [S25]"}],"stop_reason":"end_turn"}"""
            }
        }
        val result=api.documentChat(config.copy(provider="anthropic"),"qa.txt",doc,listOf(ChatMessage("user","Who owns Orchid?")),{}, {},false,false,emptySet())
        assertTrue(result.contains("Finch"));assertEquals(3,count)
    }
    @Test fun exactRangeRemainsScopedInFinalEvidence() = runBlocking {
        val sheet = DocumentPassages(listOf(com.tools123.epubreader.data.library.spreadsheetRow("Budget", 2,
            listOf(SheetCell(0,"unrelated-private-cell"), SheetCell(1,"150",150.0)))))
        var calls = 0
        val api = client { request ->
            when (++calls) {
                1 -> { assertTrue(request.contains("read_sheet_range")); tool("read_sheet_range", buildJsonObject { put("sheet","Budget"); put("range","B2") }) }
                2 -> { assertFalse(request.contains("unrelated-private-cell")); tool("answer_document") }
                else -> { assertTrue(request.contains("B2: 150")); assertFalse(request.contains("unrelated-private-cell")); answer("150 [S1]") }
            }
        }
        assertTrue(api.documentChat(config,"budget.xlsx",sheet,listOf(ChatMessage("user","B2?")),{}, {},false,false,emptySet()).contains("150"))
    }

    @Test fun sourceReportUsesOriginalEvidenceAndReturnsFileResult() = runBlocking {
        val source = DocumentPassages("Revenue is 350.")
        val api = client { tool("create_word_report",buildJsonObject { put("cover_title","Annual report") }) }
        val result = api.documentChat(config,"brief.docx",source,listOf(ChatMessage("user","Create a new Word report with a cover.")),
            {}, {},false,false,emptySet(),createWordReport = { evidence, call ->
                assertTrue(evidence.contains("350")); assertEquals("Annual report",call.arguments["cover_title"]?.jsonPrimitive?.content)
                "file-card"
            })
        assertEquals("file-card", result)
    }
    private val config=OnlineAiConfig("https://model.example/v1","chat",enabled=true)
    private fun client(reply:(String)->String)=OnlineAiClient(OkHttpClient.Builder().addInterceptor { chain ->
        val buffer=Buffer();chain.request().body!!.writeTo(buffer)
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .header("Content-Type","application/json").body(reply(buffer.readUtf8()).toResponseBody("application/json".toMediaType())).build()
    }.build())
}
