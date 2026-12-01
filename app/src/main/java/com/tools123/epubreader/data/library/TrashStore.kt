package com.tools123.epubreader.data.library

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Library visibility markers; DocumentTrash owns the physical, recoverable file move. */
class TrashStore private constructor(context: Context) {
    private val prefs = context.getSharedPreferences("library_trash", Context.MODE_PRIVATE)
    private val changed = MutableStateFlow(0L)
    val changes = changed.asStateFlow()
    @Synchronized fun changed() { changed.value++ }
    fun contains(kind: String, id: String) = prefs.contains("$kind:$id")
    fun time(kind: String, id: String) = prefs.getLong("$kind:$id", 0L)
    @Synchronized fun mark(kind: String, id: String) {
        check(prefs.edit().putLong("$kind:$id", System.currentTimeMillis()).commit())
        changed.value++
    }
    @Synchronized fun restore(kind: String, id: String) {
        check(prefs.edit().remove("$kind:$id").commit())
        changed.value++
    }
    companion object {
        @Volatile private var instance: TrashStore? = null
        fun get(context: Context): TrashStore = instance ?: synchronized(this) {
            instance ?: TrashStore(context.applicationContext).also { instance = it }
        }
    }
}
