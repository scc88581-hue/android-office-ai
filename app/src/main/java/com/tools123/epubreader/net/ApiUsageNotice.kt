package com.tools123.epubreader.net

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import okhttp3.Interceptor
import okhttp3.Response
import java.util.concurrent.TimeUnit

internal object BrowserTranslationRequest : kotlin.coroutines.CoroutineContext.Element,
    kotlin.coroutines.CoroutineContext.Key<BrowserTranslationRequest> {
    override val key get() = this
}

internal class BrowserTranslationAccessDenied : java.io.IOException()

internal object ApiUsageNotice : Interceptor {
    @Volatile var access: com.tools123.epubreader.billing.DocumentAccess? = null
    private val events = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val notices = events.asSharedFlow()
    private var lastShown: Long? = null

    @Synchronized
    private fun notifyForeground() {
        if (events.subscriptionCount.value == 0) return
        val now = System.nanoTime()
        if (lastShown?.let { now - it < TimeUnit.MINUTES.toNanos(1) } == true) return
        if (events.tryEmit(Unit)) lastShown = now
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val req = chain.request()
        if (req.method != "POST") return chain.proceed(req)
        val base = com.tools123.epubreader.BuildConfig.MANAGED_AI
        val browser = req.tag(BrowserTranslationRequest::class.java) != null
        val service = access
        if (base.isNotEmpty() && service != null) {
            if (req.url.toString() == "$base/chat/completions") {
                if (browser && !service.hasHostedAccess()) throw BrowserTranslationAccessDenied()
                if (!browser && !service.hasHostedAccess()) throw java.io.IOException(service.context.getString(com.tools123.epubreader.R.string.ai_subscription_required))
                notifyForeground()
                return chain.proceed(service.authorizeHosted(req.newBuilder()).build()).also {
                    if (browser && it.code == 402) {
                        it.close()
                        throw BrowserTranslationAccessDenied()
                    }
                }
            }
        }
        notifyForeground()
        return chain.proceed(req)
    }
}
