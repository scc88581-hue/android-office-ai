package com.tools123.epubreader.core

import com.tools123.epubreader.R

class StubUiText(private val tag: String = "en") : UiText {

    override fun get(txt: Txt): String {
        if (txt.res == R.string.raw_detail) return txt.args.firstOrNull()?.toString().orEmpty()
        val base = NAMES[txt.res] ?: "res#${txt.res}"
        if (txt.args.isEmpty()) return base
        return "$base(" + txt.args.joinToString(", ") { arg -> renderArg(arg) } + ")"
    }

    override fun languageTag(): String = tag

    private fun renderArg(value: Any?): String = when (value) {
        is Txt -> get(value)
        null -> ""
        else -> value.toString()
    }

    private companion object {
        val NAMES: Map<Int, String> = R.string::class.java.fields
            .filter { it.type == Int::class.javaPrimitiveType }
            .mapNotNull { field ->
                runCatching { field.getInt(null) to field.name }.getOrNull()
            }
            .associate { (res, name) -> res to name }
    }
}
