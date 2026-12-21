package com.doze.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import com.doze.app.data.AppContainer
import com.doze.app.ui.ConnectivityMonitor
import com.doze.app.playback.PlayerConnection
import com.doze.app.ui.DozeApp
import com.doze.app.ui.components.LocalNowPlayingInfo
import com.doze.app.ui.components.NowPlayingInfo
import com.doze.app.ui.theme.DozeTheme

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
            DozeTheme {
                // QA-33: one now-playing info for every SongRow (highlight + toggle).
                CompositionLocalProvider(
                    LocalNowPlayingInfo provides NowPlayingInfo(
                        songId = playerConnection.currentSongId,
                        isPlaying = playerConnection.isPlaying,
                        onTogglePlay = { playerConnection.togglePlay() },
                    )
                ) {
                    DozeApp(container = container, connection = playerConnection, connectivity = connectivity)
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
