package com.tools123.epubreader.ui.browser

import android.content.Context
import android.util.SparseArray
import android.view.MotionEvent
import android.view.View
import android.view.ViewStructure
import android.view.autofill.AutofillValue
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.webkit.WebView
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import androidx.webkit.WebSettingsCompat

/** A display surface for the task. Form interaction comes only from the bounded native tools. */
internal class TaskWebView(context: Context, profile: String) : WebView(context) {
    init {
        WebViewCompat.setProfile(this, profile)
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        importantForContentCapture = View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS
        isFocusable = false
        isLongClickable = false
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.setSupportMultipleWindows(true)
        settings.javaScriptCanOpenWindowsAutomatically = false
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_AUTHENTICATION))
            WebSettingsCompat.setWebAuthenticationSupport(settings, WebSettingsCompat.WEB_AUTHENTICATION_SUPPORT_NONE)
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ENTERPRISE_AUTHENTICATION_APP_LINK_POLICY))
            WebSettingsCompat.setEnterpriseAuthenticationAppLinkPolicyEnabled(settings, false)
    }

    var manual = false
        set(value) {
            field = value
            if (!value) {
                context.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                    ?.hideSoftInputFromWindow(windowToken, 0)
                clearFocus()
            }
            isFocusableInTouchMode = value
            isFocusable = value
        }

    override fun onProvideAutofillVirtualStructure(structure: ViewStructure, flags: Int) = Unit
    override fun onProvideAutofillStructure(structure: ViewStructure, flags: Int) = Unit
    override fun autofill(values: SparseArray<AutofillValue>) = Unit
    override fun autofill(value: AutofillValue) = Unit
    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? = if (manual) super.onCreateInputConnection(outAttrs) else null
    override fun onTouchEvent(event: MotionEvent): Boolean = if (manual) super.onTouchEvent(event) else true
}

internal object TaskProfiles {
    const val prefix = "reader_automation_"
    fun prepare() {
        check(WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            "当前系统 WebView 不支持隔离浏览，请更新系统 WebView 后再试。"
        }
        ProfileStore.getInstance().allProfileNames.filter { it.startsWith(prefix) }.forEach(::remove)
    }
    fun remove(name: String) {
        // WebView can defer release until its renderer exits. A fresh name is used even then.
        try { ProfileStore.getInstance().deleteProfile(name) } catch (_: IllegalStateException) { }
    }
}
