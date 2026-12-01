package com.tools123.epubreader.data.epub

import com.tools123.epubreader.core.LocalizedFailure
import com.tools123.epubreader.core.Txt

class EpubException(override val text: Txt) : Exception(text.toString()), LocalizedFailure
