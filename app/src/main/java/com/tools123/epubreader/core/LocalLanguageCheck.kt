package com.tools123.epubreader.core

import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.languageid.LanguageIdentificationOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** Bundled on-device language identification; uncertain input is translated, never silently skipped. */
class LocalLanguageCheck {
    private val client by lazy {
        LanguageIdentification.getClient(
            LanguageIdentificationOptions.Builder().setConfidenceThreshold(0.9f).build())
    }
    private val readingClient by lazy {
        LanguageIdentification.getClient(
            LanguageIdentificationOptions.Builder().setConfidenceThreshold(0.55f).build())
    }
    private val readingCache = android.util.LruCache<String, String>(128)
    suspend fun readingLanguage(text: String): String {
        val sample = text.take(1000)
        val known = identify(sample)
        if (known != "und") return ContentLanguage.tag(known) ?: "und"
        readingCache.get(sample)?.let { return it }
        val detected = try {
            suspendCancellableCoroutine<String> { continuation ->
                readingClient.identifyPossibleLanguages(sample).addOnSuccessListener { candidates ->
                    val ranked = candidates.sortedByDescending { it.confidence }
                    val best = ranked.firstOrNull()
                    val tag = best?.takeIf { it.confidence - (ranked.getOrNull(1)?.confidence ?: 0f) >= 0.25f }
                        ?.languageTag
                    if (continuation.isActive) continuation.resume(ContentLanguage.tag(tag) ?: "und")
                }.addOnFailureListener { if (continuation.isActive) continuation.resume("und") }
            }
        } catch (e: CancellationException) { throw e }
          catch (_: Exception) { "und" }
        readingCache.put(sample, detected)
        return detected
    }

    private val cache = object : LinkedHashMap<String, String>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean = size > 512
    }

    suspend fun identify(text: String): String {
        val sample = text.take(1000)
        return synchronized(cache) { cache[sample] } ?: try {
            suspendCancellableCoroutine<String> { continuation ->
                client.identifyLanguage(sample)
                    .addOnSuccessListener { if (continuation.isActive) continuation.resume(it) }
                    .addOnFailureListener { if (continuation.isActive) continuation.resume("und") }
            }.also { synchronized(cache) { cache[sample] = it } }
        } catch (e: CancellationException) { throw e }
          catch (_: Exception) { "und" }
    }

    suspend fun keepsOriginal(text: String, target: String): Boolean {
        if (text.none { it.isLetter() }) return text.isNotBlank()
        val detected = identify(text)
        if (detected == "und") return false
        return SameLanguage.keepsOriginal(text, target, detected)
    }
}
