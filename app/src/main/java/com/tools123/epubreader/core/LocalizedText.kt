package com.tools123.epubreader.core

import android.content.Context
import androidx.annotation.StringRes
import com.tools123.epubreader.R

data class Txt @JvmOverloads constructor(@StringRes val res: Int, val args: List<Any?> = emptyList())

fun text(@StringRes res: Int, vararg args: Any?): Txt = Txt(res, args.toList())

interface LocalizedFailure {
    val text: Txt
}

class LocalizedException(override val text: Txt, cause: Throwable? = null) :
    Exception(text.toString(), cause), LocalizedFailure

fun rawText(value: String): Txt = Txt(R.string.raw_detail, listOf(value))

fun textFor(failure: Throwable, fallback: Txt): Txt =
    (failure as? LocalizedFailure)?.text
        ?: failure.message?.takeIf { it.isNotBlank() }?.let(::rawText)
        ?: fallback

fun UiText.reason(failure: Throwable, @StringRes fallbackRes: Int = R.string.unknown_error): String =
    get(textFor(failure, Txt(fallbackRes)))

interface UiText {

    fun get(txt: Txt): String

    fun get(@StringRes res: Int, vararg args: Any?): String = get(Txt(res, args.toList()))

    fun languageTag(): String
}

class ResourceUiText(private val context: Context) : UiText {

    override fun get(txt: Txt): String {
        val localized = AppUiLocale.contextForUi(context)
        return if (txt.args.isEmpty()) {
            localized.getString(txt.res)
        } else {
            val values = Array(txt.args.size) { index -> txt.args[index] ?: "" }
            localized.getString(txt.res, *values)
        }

    }

    override fun languageTag(): String = AppUiLocale.current.toLanguageTag()
}
