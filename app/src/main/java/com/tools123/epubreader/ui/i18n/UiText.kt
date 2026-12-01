package com.tools123.epubreader.ui.i18n

import androidx.annotation.StringRes
import com.tools123.epubreader.Tools123ReaderApp
import com.tools123.epubreader.core.ResourceUiText

/** Resolve at use time so callbacks and status messages use the current app locale too. */
fun uiText(@StringRes id: Int, vararg arguments: Any): String =
    ResourceUiText(Tools123ReaderApp.instance).get(id, *arguments)
