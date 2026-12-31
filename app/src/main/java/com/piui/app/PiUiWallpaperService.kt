package com.piui.app

import android.content.BroadcastReceiver
import android.content.Context
import android.os.Build
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.media.MediaPlayer
import android.service.wallpaper.WallpaperService
import android.util.Log
import android.view.SurfaceHolder
import java.io.File

/**
 * Looping video live wallpaper with automatic dark and light theme switching.
 *
 * Reads app-private MP4 assets first, then falls back to shared DCIM folders.
 * Playback pauses whenever the wallpaper is not visible to conserve battery.
 */
class PiUiWallpaperService : WallpaperService() {

    private var activeEngine: PiEngine? = null
    private val updateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == ACTION_WALLPAPER_UPDATED) {
                activeEngine?.syncTheme(force = true)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        val receiverFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Context.RECEIVER_NOT_EXPORTED
        } else {
            0
        }
        registerReceiver(updateReceiver, IntentFilter(ACTION_WALLPAPER_UPDATED), receiverFlags)
    }

    override fun onCreateEngine(): Engine = PiEngine().also { activeEngine = it }

    override fun onDestroy() {
        try {
            unregisterReceiver(updateReceiver)
        } catch (_: IllegalArgumentException) {
        }
        activeEngine = null
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        activeEngine?.syncTheme(force = false)
    }

    private inner class PiEngine : Engine() {
        private var player: MediaPlayer? = null
        private var prepared = false
        private var visible = true
        private var activePath: String? = null
        private var holderRef: SurfaceHolder? = null

        override fun onCreate(surfaceHolder: SurfaceHolder) {
            super.onCreate(surfaceHolder)
            holderRef = surfaceHolder
            setTouchEventsEnabled(false)
        }

        override fun onSurfaceCreated(holder: SurfaceHolder) {
            super.onSurfaceCreated(holder)
            holderRef = holder
            startPlayback(holder)
        }

        override fun onVisibilityChanged(isVisible: Boolean) {
            visible = isVisible
            val target = resolveVideoFile(isDarkMode())
            if (visible && target?.path != activePath) {
                holderRef?.let { startPlayback(it) }
                return
            }
            val mp = player ?: return
            try {
                if (visible && prepared) {
                    if (!mp.isPlaying) mp.start()
                } else if (mp.isPlaying) {
                    mp.pause()
                }
            } catch (e: IllegalStateException) {
                Log.w(TAG, "Visibility transition skipped", e)
            }
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            super.onSurfaceDestroyed(holder)
            visible = false
            holderRef = null
            releasePlayer()
        }

        override fun onDestroy() {
            releasePlayer()
            super.onDestroy()
        }

        fun syncTheme(force: Boolean) {
            val dark = isDarkMode()
            val target = resolveVideoFile(dark)
            if (force || target?.path != activePath) {
                Log.i(TAG, "Theme sync: dark=$dark, target=${target?.path}")
                holderRef?.let { startPlayback(it) }
            }
        }

        private fun isDarkMode(): Boolean =
            (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES

        private fun resolveVideoFile(dark: Boolean): File? {
            val privateDir = getExternalFilesDir(null)
            val themedName = if (dark) "wallpaper-dark.mp4" else "wallpaper-light.mp4"
            val piDir = File("/sdcard/DCIM/Pi-UI-Wallpapers")
            val kuiDir = File("/sdcard/DCIM/K-UI-Wallpapers")
            val candidates = listOfNotNull(
                privateDir?.let { File(it, themedName) },
                privateDir?.let { File(it, "wallpaper.mp4") },
                File(piDir, themedName),
                File(piDir, "wallpaper.mp4"),
                File(piDir, if (dark) "pi-ui-dark.mp4" else "pi-ui-light.mp4"),
                File(kuiDir, if (dark) "kui-mobile-dark.mp4" else "kui-mobile-light.mp4"),
                File(kuiDir, themedName),
                File(kuiDir, "wallpaper.mp4")
            )
            return candidates.firstOrNull { it.isFile && it.length() > 0L }
        }

        private fun startPlayback(holder: SurfaceHolder) {
            releasePlayer()
            val dark = isDarkMode()
            val video = resolveVideoFile(dark)
            if (video == null) {
                activePath = null
                Log.w(TAG, "No wallpaper video found for dark=$dark")
                return
            }
            val surface = holder.surface
            if (surface == null || !surface.isValid) {
                Log.w(TAG, "Surface invalid, skipping playback start")
                return
            }
            activePath = video.path
            Log.i(TAG, "Loading ${video.path} (dark=$dark, ${video.length()} bytes)")
            val mp = MediaPlayer()
            player = mp
            try {
                mp.setDataSource(video.path)
                mp.setSurface(surface)
                mp.setVideoScalingMode(MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING)
                mp.isLooping = true
                mp.setVolume(0f, 0f)
                mp.setOnPreparedListener { ready ->
                    prepared = true
                    if (player === ready && visible) {
                        try {
                            ready.start()
                        } catch (e: IllegalStateException) {
                            Log.w(TAG, "Start after prepare failed", e)
                        }
                    }
                }
                mp.setOnErrorListener { _, what, extra ->
                    Log.w(TAG, "MediaPlayer error what=$what extra=$extra")
                    if (player === mp) releasePlayer()
                    true
                }
                mp.prepareAsync()
            } catch (e: Exception) {
                Log.w(TAG, "Unable to prepare ${video.path}", e)
                if (player === mp) releasePlayer()
            }
        }

        private fun releasePlayer() {
            prepared = false
            player?.let { mp ->
                try {
                    if (mp.isPlaying) mp.stop()
                } catch (_: IllegalStateException) {
                }
                try {
                    mp.release()
                } catch (_: Exception) {
                }
            }
            player = null
        }
    }

    companion object {
        private const val TAG = "PiUiWallpaper"
        const val ACTION_WALLPAPER_UPDATED = "com.piui.app.ACTION_WALLPAPER_UPDATED"
    }
}
