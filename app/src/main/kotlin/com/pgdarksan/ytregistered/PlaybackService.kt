package com.pgdarksan.ytregistered

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlin.math.abs

/**
 * Keeps the process running while the WebView in [LockedPlayerActivity] plays with the screen off,
 * and shows play / pause and a seek bar on the lock screen. The video itself stays in the activity.
 * All calls are made on the main thread.
 */
class PlaybackService : Service() {

    interface Controls {
        fun onPlayRequested()
        fun onPauseRequested()
        fun onSeekRequested(positionSec: Int)
    }

    data class Snapshot(
        val title: String,
        val channelName: String,
        val isPlaying: Boolean,
        val positionSec: Int,
        val durationSec: Int,
        val rate: Float
    )

    private lateinit var session: MediaSession
    private lateinit var wakeLock: PowerManager.WakeLock
    private var shown: Snapshot? = null
    private var shownAtMs = 0L
    private var wakeLockRenewedAtMs = 0L

    /** イヤホンが外れたときに、スピーカーから鳴り続けないようにする。 */
    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            controls?.onPauseRequested()
        }
    }

    override fun onCreate() {
        super.onCreate()
        running = this

        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "再生中の動画", NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false)
            }
        )
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:playback")
            .apply { setReferenceCounted(false) }
        session = MediaSession(this, "DopagakiPlayback").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() {
                    controls?.onPlayRequested()
                }

                override fun onPause() {
                    controls?.onPauseRequested()
                }

                override fun onSeekTo(pos: Long) {
                    controls?.onSeekRequested((pos / 1000L).toInt())
                }
            })
            isActive = true
        }
        ContextCompat.registerReceiver(
            this,
            noisyReceiver,
            IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )

        val snapshot = latest ?: Snapshot(getString(R.string.app_name), "", false, 0, 0, 1f)
        updateSession(snapshot)
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification(snapshot),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        )
        if (latest == null) shutdown()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY -> controls?.onPlayRequested()
            ACTION_PAUSE -> controls?.onPauseRequested()
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        if (running === this) {
            running = null
            startRequested = false
        }
        unregisterReceiver(noisyReceiver)
        session.release()
        if (wakeLock.isHeld) wakeLock.release()
        super.onDestroy()
    }

    private fun render(next: Snapshot) {
        val now = SystemClock.elapsedRealtime()
        if (next.isPlaying && now - wakeLockRenewedAtMs >= WAKE_LOCK_RENEW_MS) {
            // 再生中だけ延長し続ける。止まれば自動で切れるので、電池を使い続けない。
            wakeLock.acquire(WAKE_LOCK_TIMEOUT_MS)
            wakeLockRenewedAtMs = now
        }

        val prev = shown
        val labelsChanged = prev == null || prev.isPlaying != next.isPlaying ||
            prev.title != next.title || prev.channelName != next.channelName
        val timelineChanged = prev == null || prev.durationSec != next.durationSec ||
            prev.rate != next.rate || abs(expectedPositionSec(prev, now) - next.positionSec) > 2f
        if (labelsChanged || timelineChanged) updateSession(next)
        if (labelsChanged) {
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(next))
        }
    }

    private fun expectedPositionSec(from: Snapshot, nowMs: Long): Float {
        val elapsedSec = if (from.isPlaying) (nowMs - shownAtMs) / 1000f * from.rate else 0f
        return from.positionSec + elapsedSec
    }

    private fun updateSession(s: Snapshot) {
        shown = s
        shownAtMs = SystemClock.elapsedRealtime()
        session.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, s.title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, s.channelName)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, if (s.durationSec > 0) s.durationSec * 1000L else -1L)
                .build()
        )
        session.setPlaybackState(
            PlaybackState.Builder()
                .setActions(
                    PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
                        PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SEEK_TO
                )
                .setState(
                    if (s.isPlaying) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                    s.positionSec * 1000L,
                    s.rate
                )
                .build()
        )
    }

    private fun buildNotification(s: Snapshot): Notification {
        val toggle = if (s.isPlaying) {
            notificationAction(android.R.drawable.ic_media_pause, "一時停止", ACTION_PAUSE)
        } else {
            notificationAction(android.R.drawable.ic_media_play, "再生", ACTION_PLAY)
        }
        // 動画IDなしのインテントは、再生中の画面をそのまま前面に戻すだけになる。
        val openPlayer = PendingIntent.getActivity(
            this,
            0,
            Intent(this, LockedPlayerActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_nav_feed)
            .setContentTitle(s.title)
            .setContentText(s.channelName)
            .setContentIntent(openPlayer)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(s.isPlaying)
            .setShowWhen(false)
            .addAction(toggle)
            .setStyle(
                Notification.MediaStyle()
                    .setMediaSession(session.sessionToken)
                    .setShowActionsInCompactView(0)
            )
            .build()
    }

    private fun notificationAction(iconRes: Int, label: String, action: String): Notification.Action {
        val pending = PendingIntent.getService(
            this,
            0,
            Intent(this, PlaybackService::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return Notification.Action.Builder(Icon.createWithResource(this, iconRes), label, pending).build()
    }

    private fun shutdown() {
        if (running === this) {
            running = null
            startRequested = false
        }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    companion object {
        private const val CHANNEL_ID = "playback"
        private const val NOTIFICATION_ID = 1001
        private const val ACTION_PLAY = "com.pgdarksan.ytregistered.PLAY"
        private const val ACTION_PAUSE = "com.pgdarksan.ytregistered.PAUSE"
        private const val WAKE_LOCK_RENEW_MS = 60_000L
        private const val WAKE_LOCK_TIMEOUT_MS = 180_000L

        private var running: PlaybackService? = null
        private var startRequested = false
        private var controls: Controls? = null
        private var latest: Snapshot? = null

        /**
         * Reports the player state. The service starts on the first playing report, which must come
         * while the player is on screen ([canStart]): Android refuses the start from the background.
         */
        fun update(context: Context, snapshot: Snapshot, owner: Controls, canStart: Boolean) {
            val service = running
            if (service == null && !startRequested && !(canStart && snapshot.isPlaying)) return
            controls = owner
            latest = snapshot
            if (service != null) {
                service.render(snapshot)
            } else if (!startRequested) {
                startRequested = true
                try {
                    val app = context.applicationContext
                    ContextCompat.startForegroundService(app, Intent(app, PlaybackService::class.java))
                } catch (_: IllegalStateException) {
                    startRequested = false
                }
            }
        }

        fun stop(owner: Controls) {
            if (controls !== owner) return
            controls = null
            latest = null
            running?.shutdown()
        }
    }
}
