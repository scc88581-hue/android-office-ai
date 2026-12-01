package com.tools123.epubreader

import android.app.Application
import com.tools123.epubreader.core.AppContainer
import kotlinx.coroutines.*

class Tools123ReaderApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        com.tools123.epubreader.core.AppUiLocale.refresh(this)
        instance = this
        if (getProcessName() == packageName) com.tools123.epubreader.ui.reader.CraftSessionCache.initialize(this)
        com.tools123.epubreader.data.offline.AiPolicy.initialize(this)
        if (!getProcessName().endsWith(":modelcheck")) container = AppContainer(this)
        if (getProcessName() == packageName) {
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                com.tools123.epubreader.data.library.CsvWorkbookPreview.cleanOrphans(cacheDir)
                try {
                    com.tools123.epubreader.data.pdf.PdfReceiptService.resume(this@Tools123ReaderApp)
                    com.tools123.epubreader.data.document.ZipCleanupService.schedule(this@Tools123ReaderApp)
                } catch (e: RuntimeException) {
                    android.util.Log.w("ZipCleanup", "Periodic cleanup could not be scheduled", e)
                }
                runCatching { com.tools123.epubreader.data.document.ZipCleanupService.cleanup(this@Tools123ReaderApp) }
            }
        }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        com.tools123.epubreader.core.AppUiLocale.refresh(this)
    }

    companion object {
        lateinit var instance: Tools123ReaderApp
            private set
    }
}
