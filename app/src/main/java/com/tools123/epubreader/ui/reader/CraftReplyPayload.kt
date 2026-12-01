package com.tools123.epubreader.ui.reader

import org.json.JSONObject

internal data class CraftReplyPayload(val start: Int, val end: Int, val metadata: JSONObject)

/** Parse only the envelope: success may follow a multi-megabyte base64 field. */
internal fun craftReplyPayload(data: CharSequence): CraftReplyPayload {
    val marker = "\"base64\":\""
    val from = data.indexOf(marker)
    require(from >= 0) { "Missing base64 payload" }
    val start = from + marker.length
    var end = start
    while (end < data.length && data[end] != '"') end++
    require(end > start && end < data.length) { "Invalid base64 payload" }
    require(start + data.length - end <= 64 * 1024) { "Reply metadata is too large" }
    val envelope = JSONObject(data.subSequence(0, start).toString() + data.subSequence(end, data.length))
    check(envelope.optBoolean("ok")) { envelope.optString("error", "Engine replied with an error") }
    return CraftReplyPayload(start, end, envelope.getJSONObject("data").apply { remove("base64") })
}
