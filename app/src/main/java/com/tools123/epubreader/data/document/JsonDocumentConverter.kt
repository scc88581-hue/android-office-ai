package com.tools123.epubreader.data.document

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

object JsonDocumentConverter {

    private val json = Json { isLenient = true; ignoreUnknownKeys = true }

    private const val MAX_NESTING = 2

    fun convert(source: String): ParsedContent {
        val root = runCatching { json.parseToJsonElement(source) }.getOrNull()
            ?: return ParsedContent(null, null, null, listOf(DocumentBlocks.text(source.trim())))
        val blocks = mutableListOf<SourceBlock>()
        when (root) {
            is JsonObject -> root.forEach { (key, value) -> writeField(key, value, 1, blocks) }
            is JsonArray -> writeItems(root, blocks)
            else -> blocks += valueBlock(null, root)
        }
        return ParsedContent(null, null, null, blocks)
    }

    private fun writeItems(items: JsonArray, blocks: MutableList<SourceBlock>) {
        for (item in items) {
            when (item) {
                is JsonObject -> item.forEach { (key, value) -> writeField(key, value, 1, blocks) }
                is JsonArray -> blocks += printed(item)
                else -> {
                    val text = textOf(item)
                    if (text.isNotBlank()) blocks += DocumentBlocks.text(text)
                }
            }
        }
    }

    private fun writeField(key: String, value: JsonElement, depth: Int, blocks: MutableList<SourceBlock>) {
        when {
            value is JsonObject && depth <= MAX_NESTING -> {
                val level = depth.coerceIn(2, 4)
                blocks += SourceBlock(
                    headingLevel = level,
                    html = "<h$level>${DocumentBlocks.escape(key)}</h$level>",
                    headingText = key,
                )
                value.forEach { (inner, innerValue) -> writeField(inner, innerValue, depth + 1, blocks) }
            }
            value is JsonArray && value.any { it is JsonObject || it is JsonArray } -> {
                blocks += DocumentBlocks.paragraph("<p><strong>${DocumentBlocks.escape(key)}</strong></p>")
                writeItems(value, blocks)
            }
            value is JsonArray -> {
                blocks += DocumentBlocks.paragraph("<p><strong>${DocumentBlocks.escape(key)}</strong></p>")
                for (item in value) {
                    val text = textOf(item)
                    if (text.isNotBlank()) blocks += DocumentBlocks.text(text)
                }
            }
            value is JsonObject -> blocks += labelled(key, printedText(value))
            else -> blocks += labelled(key, textOf(value))
        }
    }

    private fun labelled(key: String, value: String): SourceBlock = DocumentBlocks.paragraph(
        "<p><strong>${DocumentBlocks.escape(key)}</strong>: ${DocumentBlocks.escape(value)}</p>"
    )

    private fun valueBlock(key: String?, value: JsonElement): SourceBlock {
        val text = textOf(value)
        return if (key == null) DocumentBlocks.text(text) else labelled(key, text)
    }

    private fun printed(element: JsonElement): SourceBlock = DocumentBlocks.paragraph(
        "<pre>${DocumentBlocks.escape(printedText(element))}</pre>"
    )

    private fun printedText(element: JsonElement): String = element.toString()

    private fun textOf(element: JsonElement): String = when (element) {
        is JsonNull -> ""
        is JsonPrimitive -> element.content
        else -> element.toString()
    }
}
