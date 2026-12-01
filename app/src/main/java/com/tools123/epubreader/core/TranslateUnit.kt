package com.tools123.epubreader.core

data class TranslateUnit(
    val pid: String,
    val text: String,
    val imageRef: String? = null,
    val kind: BlockKind = BlockKind.PROSE,
    val markup: String? = null,
    val context: String? = null,
    val language: String? = null,
) {
    val promptText: String
        get() = markup ?: text
}
