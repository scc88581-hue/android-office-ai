package com.tools123.epubreader

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import com.tools123.epubreader.net.ApiUsageNotice
import android.graphics.Color
import android.os.Bundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.tools123.epubreader.ui.AppNav
import com.tools123.epubreader.ui.theme.Tools123ReaderTheme

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(newBase)
        val locale = com.tools123.epubreader.core.AppUiLocale.refresh(newBase)
        if (newBase.resources.configuration.locales[0] != locale) {
            applyOverrideConfiguration(android.content.res.Configuration().apply { setLocale(locale) })
        }
    }

    internal var readerImmersive by mutableStateOf(false)
    internal var documentPaper by mutableStateOf(androidx.compose.ui.graphics.Color.Unspecified)
    internal var pdfOwnsIme by mutableStateOf(false)
    private var incoming by mutableStateOf<android.net.Uri?>(null)
    private var invalidExternal by mutableStateOf(false)
    private fun accept(intent: android.content.Intent?) {
        if (intent?.action != android.content.Intent.ACTION_VIEW) return
        val uri = intent.data ?: return
        val valid = uri.scheme == "content" &&
            (intent.flags and android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0 &&
            packageManager.resolveContentProvider(uri.authority.orEmpty(), 0)?.packageName != packageName
        incoming = uri.takeIf { valid }
        invalidExternal = !valid
    }
    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        accept(intent)
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null && intent.action == android.content.Intent.ACTION_MAIN &&
            intent.hasCategory(android.content.Intent.CATEGORY_LAUNCHER)) {
            splashScreen.setOnExitAnimationListener { splash ->
                val cover = android.widget.ImageView(this).apply {
                    setBackgroundColor(getColor(R.color.splash_background))
                    setImageResource(R.drawable.powerreadr_cover)
                    scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                    importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    isClickable = true
                }
                val root = window.decorView as android.view.ViewGroup
                root.addView(cover, android.view.ViewGroup.LayoutParams(-1, -1))
                splash.remove()
                cover.animate().alpha(0f).setStartDelay(850).setDuration(160)
                    .withEndAction { root.removeView(cover) }.start()
            }
        }
        accept(intent)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        WindowCompat.setDecorFitsSystemWindows(window, false)
        // Normal routes show system bars. The reader temporarily owns immersive
        // mode and restores this policy when its route leaves composition.
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
            show(WindowInsetsCompat.Type.systemBars())
        }
        ViewCompat.setOnApplyWindowInsetsListener(window.decorView) { view, insets ->
            view.setPadding(0, 0, 0, 0)
            insets
        }
        val container = (application as Tools123ReaderApp).container
        setContent {
            Tools123ReaderTheme {
                com.tools123.epubreader.billing.ProDialogHost(this@MainActivity)
                val lightBars = androidx.compose.material3.MaterialTheme.colorScheme.background.luminance() > 0.5f
                LaunchedEffect(lightBars, readerImmersive) {
                    if (!readerImmersive) WindowCompat.getInsetsController(window, window.decorView).apply {
                        isAppearanceLightStatusBars = lightBars
                        isAppearanceLightNavigationBars = lightBars
                    }
                }
                val statusBar = WindowInsets.statusBars
                val navigationBar = WindowInsets.navigationBars
                androidx.compose.material3.Surface(
                    modifier = androidx.compose.ui.Modifier.fillMaxSize().drawWithContent {
                            drawContent()
                            val paper = documentPaper
                            if (paper != androidx.compose.ui.graphics.Color.Unspecified) {
                                val top = statusBar.getTop(this).toFloat()
                                val bottom = navigationBar.getBottom(this).toFloat()
                                drawRect(paper, size = size.copy(height = top))
                                drawRect(paper, topLeft = androidx.compose.ui.geometry.Offset(0f, size.height - bottom), size = size.copy(height = bottom))
                            }
                        }.background(androidx.compose.material3.MaterialTheme.colorScheme.background)
                        .then(if (readerImmersive) androidx.compose.ui.Modifier else androidx.compose.ui.Modifier.safeDrawingPadding()).clipToBounds(),
                ) {
                    androidx.compose.foundation.layout.Box {
                        com.tools123.epubreader.ui.reader.CraftToolHost()
                        AppNav(container, incoming, pdfOwnsIme) { incoming = null; intent.data = null }
                        // Any reader arms it from its "more" menu; it draws over every page.
                        com.tools123.epubreader.ui.shot.FreeShotHost()
                        if (invalidExternal) {
                            val picker = androidx.activity.compose.rememberLauncherForActivityResult(
                                androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
                                invalidExternal = false
                                incoming = uri
                            }
                            com.tools123.epubreader.ui.design.Tools123Dialog(
                                title = stringResource(R.string.external_open_failed),
                                onDismiss = { invalidExternal = false; intent.data = null },
                                confirmLabel = stringResource(R.string.home_pick_file),
                                onConfirm = { intent.data = null; picker.launch(arrayOf("*/*")) },
                                dismissLabel = stringResource(R.string.action_cancel),
                                onDialogDismiss = { invalidExternal = false; intent.data = null })
                        }
                        var showUsage by remember { mutableStateOf(false) }
                        LaunchedEffect(Unit) {
                            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                                try {
                                    ApiUsageNotice.notices.collectLatest {
                                        showUsage = true
                                        delay(2200)
                                        showUsage = false
                                    }
                                } finally { showUsage = false }
                            }
                        }
                        if (showUsage) {
                            androidx.compose.material3.Surface(
                                modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 8.dp),
                                shape = androidx.compose.foundation.shape.CircleShape,
                                color = androidx.compose.material3.MaterialTheme.colorScheme.inverseSurface,
                                contentColor = androidx.compose.material3.MaterialTheme.colorScheme.inverseOnSurface,
                            ) {
                                androidx.compose.material3.Text(stringResource(R.string.api_usage_notice),
                                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                            }
                        }

                    }
                }
            }
        }
    }
}


