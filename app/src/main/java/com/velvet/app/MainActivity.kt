package com.velvet.app

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import com.velvet.app.data.AppContainer
import com.velvet.app.ui.ConnectivityMonitor
import com.velvet.app.playback.PlayerConnection
import com.velvet.app.ui.VelvetApp
import com.velvet.app.ui.components.LocalNowPlayingInfo
import com.velvet.app.ui.components.NowPlayingInfo
import com.velvet.app.ui.theme.ThemeMode
import com.velvet.app.ui.theme.VelvetTheme

/**
 * Single-activity app (M3): Compose UI (Home/Search/Library) over the M2 playback service.
 * Dark-only theme (ADR-005). No emoji characters anywhere in UI text (ADR-006).
 */
class MainActivity : ComponentActivity() {

    private lateinit var playerConnection: PlayerConnection
    private lateinit var connectivity: ConnectivityMonitor

    private lateinit var container: AppContainer

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // QA-05: no cold-start permission dialog. The notification permission is
        // asked once, at first playback (when its purpose is obvious), and the
        // Settings row is the path back after a denial.
        container = AppContainer.get(applicationContext)
        connectivity = ConnectivityMonitor(applicationContext).also { it.start() }
        playerConnection = PlayerConnection().also { connection ->
            connection.onFirstPlayRequest = { requestNotificationPermissionOnce() }
            connection.connect(this)
        }
        setContent {
            // Theme mode comes from Settings (Appearance > Theme); default follows the system.
            val themeMode by container.themeMode.collectAsState(initial = ThemeMode.SYSTEM)
            val darkTheme = when (themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.DARK -> true
                ThemeMode.LIGHT -> false
            }
            val view = LocalView.current
            SideEffect {
                val window = (view.context as? Activity)?.window ?: return@SideEffect
                WindowCompat.getInsetsController(window, view).apply {
                    isAppearanceLightStatusBars = !darkTheme
                    isAppearanceLightNavigationBars = !darkTheme
                }
            }
            VelvetTheme(darkTheme = darkTheme) {
                // QA-33: one now-playing info for every SongRow (highlight + toggle).
                CompositionLocalProvider(
                    LocalNowPlayingInfo provides NowPlayingInfo(
                        songId = playerConnection.currentSongId,
                        isPlaying = playerConnection.isPlaying,
                        onTogglePlay = { playerConnection.togglePlay() },
                    )
                ) {
                    VelvetApp(container = container, connection = playerConnection, connectivity = connectivity)
                }
            }
        }
    }

    override fun onStop() {
        // Mirror the latest library/preferences before the app leaves the screen.
        if (::container.isInitialized) container.persistence.requestImmediateFlush()
        super.onStop()
    }

    override fun onDestroy() {
        if (::connectivity.isInitialized) connectivity.stop()
        if (::playerConnection.isInitialized) playerConnection.release()
        super.onDestroy()
    }

    /** Ask once ever (persisted), only from the first-play hook. */
    private fun requestNotificationPermissionOnce() {
        if (Build.VERSION.SDK_INT < 33) return
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        lifecycleScope.launch {
            if (!container.notificationPermissionAsked() && !isFinishing) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 42)
            }
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 42) {
            // Asked once: never nag on later launches; Settings row is the way back.
            lifecycleScope.launch { container.setNotificationPermissionAsked() }
        }
    }
}
