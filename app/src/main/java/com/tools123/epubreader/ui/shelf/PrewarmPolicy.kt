package com.tools123.epubreader.ui.shelf

import com.tools123.epubreader.data.db.documentFormat
import com.tools123.epubreader.ui.reader.CraftEngine

/** Non-WASM types must participate in the distinct check, including unknown files. */
internal fun recentEngine(rows: List<LibraryEntry>): CraftEngine? {
    val kinds = rows.map { it.book?.documentFormat?.name ?: "unknown" }.distinct()
    return if (kinds.size == 1) CraftEngine.forFormat(rows.firstOrNull()?.book?.documentFormat) else null
}
