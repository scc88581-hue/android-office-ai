package com.tools123.epubreader.data.offline

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** Attached to one translation attempt so concurrent books never share samples. */
class TranslationSpeed : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<TranslationSpeed>

    private val sample = MutableStateFlow<Double?>(null)
    val rate = sample.asStateFlow()

    fun reset() { sample.value = null }

    fun report(tokensPerSecond: Double) {
        if (tokensPerSecond.isFinite() && tokensPerSecond > 0) sample.value = tokensPerSecond
    }
}
