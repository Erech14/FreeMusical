
package com.example

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.data.MusicDatabase
import com.example.data.TrackRepository
import com.example.player.MusicViewModel
import com.example.player.MusicViewModelFactory
import com.example.player.localai.EmbeddingIndex
import com.example.player.localai.EmbeddingIndexService
import com.example.ui.MainScreen
import com.example.ui.Logger
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val database by lazy { MusicDatabase.getDatabase(applicationContext) }
    private val repository by lazy { TrackRepository(applicationContext, database.trackDao()) }
    
    private val viewModel: MusicViewModel by viewModels {
        MusicViewModelFactory(applicationContext, repository)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.Theme_MyApplication)
        super.onCreate(savedInstanceState)
        Logger.info("MainActivity.onCreate", tag = "UI")
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // Под системными кнопками продолжается фон плеера, дополнительная
            // полоса контраста делала его резко темнее у нижнего края.
            window.isNavigationBarContrastEnforced = false
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                EmbeddingIndex.foregroundRequest.filterNotNull().collect { requiresPower ->
                    EmbeddingIndexService.start(this@MainActivity, requiresPower)
                }
            }
        }

        setContent {
            val appTheme by viewModel.appTheme.collectAsStateWithLifecycle()
            val isDark = when (appTheme) {
                0 -> true
                1 -> false
                else -> isSystemInDarkTheme()
            }
            // enableEdgeToEdge() only looks at the system theme. When the user
            // overrides the app theme, status/navigation bar icons must follow
            // the app theme instead, otherwise they become invisible.
            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !isDark
                    isAppearanceLightNavigationBars = !isDark
                }
            }
            MyApplicationTheme(appTheme = appTheme) {
                MainScreen(
                    viewModel = viewModel,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }

    // Throttle foreground rescans: a full SAF crawl on every onResume caused an
    // IO/CPU spike and visible stutter right after returning to the app.
    private var lastRescanElapsed = 0L

    override fun onResume() {
        super.onResume()
        Logger.debug("MainActivity.onResume", tag = "UI")
        val currentUriStr = viewModel.selectedFolderUri.value ?: return
        if (viewModel.isScanning.value) {
            Logger.debug("onResume: сканирование уже идёт, авто-обновление пропущено", tag = "Scanner")
            return
        }

        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastRescanElapsed < RESCAN_THROTTLE_MS) {
            Logger.debug("onResume: авто-обновление пропущено (троттлинг)", tag = "Scanner")
            return
        }
        lastRescanElapsed = now
        Logger.info("onResume: авто-обновление библиотеки", tag = "Scanner")

        try {
            val uri = android.net.Uri.parse(currentUriStr)
            viewModel.scanDirectory(uri)
        } catch (e: Exception) {
            Logger.error("onResume: не удалось запустить сканирование", e, "Scanner")
        }
    }

    override fun onPause() {
        super.onPause()
        Logger.debug("MainActivity.onPause", tag = "UI")
    }

    private companion object {
        const val RESCAN_THROTTLE_MS = 10_000L
    }
}

