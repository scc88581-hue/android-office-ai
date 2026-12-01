package com.tools123.epubreader.net

import com.tools123.epubreader.core.LocalizedFailure
import com.tools123.epubreader.core.Txt

enum class TranslationErrorKind { NOT_CONFIGURED, AUTH, RATE_LIMIT, SERVER, NETWORK, PARSE }

class TranslationException(
    val kind: TranslationErrorKind,
    override val text: Txt,
) : Exception(text.toString()), LocalizedFailure
