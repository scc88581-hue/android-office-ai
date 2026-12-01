package com.tools123.epubreader.net

import com.tools123.epubreader.data.offline.ChatMessage
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class IndexedFileRouteTest {
    @Test fun offersReadOnlySearchAndReturnsItsArgumentsWithoutStartingWord() = runBlocking {
        for(anthropic in listOf(false,true)) {
            var calls=0
            val api=OnlineAiClient(OkHttpClient.Builder().addInterceptor { chain ->
                calls++
                val request=chain.request();val buffer=Buffer();request.body!!.writeTo(buffer)
                val body=Json.parseToJsonElement(buffer.readUtf8()).jsonObject
                val search=body.getValue("tools").jsonArray.map { if(anthropic) it.jsonObject else it.jsonObject.getValue("function").jsonObject }.first { it["name"]?.jsonPrimitive?.content=="search_files" }
                val schema=search.getValue(if(anthropic) "input_schema" else "parameters").jsonObject.getValue("properties").jsonObject
                assertTrue(schema.keys.containsAll(listOf("query","extension","modified_after")))
                assertFalse(schema.containsKey("path"))
                val args=buildJsonObject { put("query","weekly report");put("extension","docx") }
                val response=if(anthropic) buildJsonObject { putJsonArray("content") { add(buildJsonObject { put("type","tool_use");put("id","search-1");put("name","search_files");put("input",args) }) } }
                else buildJsonObject { putJsonArray("choices") { add(buildJsonObject { putJsonObject("message") { put("role","assistant");putJsonArray("tool_calls") { add(buildJsonObject { put("id","search-1");put("type","function");putJsonObject("function") { put("name","search_files");put("arguments",args.toString()) } }) } } }) } }
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(response.toString().toResponseBody("application/json".toMediaType())).build()
            }.build())
            val config=OnlineAiConfig(enabled=true,endpoint="https://unit.test/v1",apiKey="test",model="test",provider=if(anthropic) "anthropic" else "custom")
            val result=WordChat.route(api,config,listOf(ChatMessage("user","Find my weekly report Word file, then edit it")),null)
            assertEquals("search_files",result?.name);assertEquals("weekly report",result?.query);assertEquals(1,calls)
        }
    }
}
