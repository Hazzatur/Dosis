package com.hazzatur.dosis.reminders

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.hazzatur.dosis.R
import com.hazzatur.dosis.graph
import com.hazzatur.dosis.ui.common.formatTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Rings like a clock alarm: plays the sound itself on the ALARM stream (alarm volume, not the
 * notification or call volume), vibrates, and shows a full-screen [AlarmActivity].
 *
 * Why not just the notification channel's sound: some Android skins (Xiaomi MIUI/HyperOS especially)
 * ignore the channel's audio attributes or mute notification sounds of sideloaded apps, so an
 * "alarm" reminder arrived silently. Playing the sound from a foreground service avoids that.
 *
 * Rings until the user acts (Take all / Snooze / Silence / Open) or [MAX_RING_MS] passes; the regular
 * re-alerts then ring again later.
 */
class AlarmService : Service() {

    companion object {
        private const val TAG = "Dosis"
        const val ACTION_RING = "com.hazzatur.dosis.action.RING"
        const val ACTION_SILENCE = "com.hazzatur.dosis.action.SILENCE"
        private const val EXTRA_SLOTS = "slots"
        const val CHANNEL_RINGING = "ringing_v1"
        private const val NOTIFICATION_ID = 0x0D05
        const val MAX_RING_MS = 3 * 60_000L

        private val _ringing = MutableStateFlow<LongArray?>(null)

        /** Slots currently ringing (planned times); an empty array is the test alarm; null = silent. */
        val ringing: StateFlow<LongArray?> = _ringing

        /**
         * Starts ringing for [slots] (empty = test alarm). Returns false when the system refuses to start
         * the service (e.g. a background-start restriction); the caller then falls back to a notification
         * with sound.
         */
        fun start(context: Context, slots: LongArray): Boolean = try {
            ContextCompat.startForegroundService(
                context,
                Intent(context, AlarmService::class.java).setAction(ACTION_RING).putExtra(EXTRA_SLOTS, slots),
            )
            true
        } catch (e: Exception) {
            Log.w(TAG, "alarm service not started", e)
            false
        }

        /** Stops the sound and the alarm screen; the slot notifications stay. */
        fun silence(context: Context) {
            if (_ringing.value == null) return
            // stopService is allowed from anywhere (unlike starting one from the background); onDestroy
            // stops the sound, the vibration and the ringing notification.
            context.stopService(Intent(context, AlarmService::class.java))
        }

        fun ensureChannel(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL_RINGING) != null) return
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_RINGING, context.getString(R.string.alarm_channel), NotificationManager.IMPORTANCE_HIGH).apply {
                    description = context.getString(R.string.alarm_channel_desc)
                    group = Notifications.GROUP_REMINDERS
                    // The service plays the sound and vibration itself.
                    setSound(null, null)
                    enableVibration(false)
                    setBypassDnd(true)
                    lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
                },
            )
        }

        private val alarmAttrs: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
    }

    // Nothing may escape a coroutine here (it would crash the app while it rings): treat it as "the sound failed".
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main + CoroutineExceptionHandler { _, e ->
            Log.w(TAG, "alarm coroutine failed (${e.javaClass.simpleName})")
            soundFailed(stop = true)
        },
    )
    private val handler = Handler(Looper.getMainLooper())
    private val timeout = Runnable { stopRinging() }
    private var player: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private var focus: AudioFocusRequest? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_SILENCE) {
            stopRinging()
            return START_NOT_STICKY
        }
        val slots = intent?.getLongArrayExtra(EXTRA_SLOTS) ?: LongArray(0)
        val merged = ((_ringing.value ?: LongArray(0)) + slots).distinct().sorted().toLongArray()
        ensureChannel(this)
        try {
            val n = buildNotification(merged)
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            } else {
                startForeground(NOTIFICATION_ID, n)
            }
        } catch (e: Exception) {
            Log.w(TAG, "startForeground refused", e)
            // The slot notifications were posted silently because we expected to ring: make them loud.
            val app = applicationContext
            app.graph.scope.launch { runCatching { app.graph.scheduler.repostWithSound(slots) } }
            stopRinging()
            return START_NOT_STICKY
        }
        _ringing.value = merged
        scope.launch { ring() }
        // Show the alarm screen directly as well: the full-screen intent only opens it when the
        // screen is off or locked; while the phone is in use it would otherwise be just a banner.
        // Android 17 blocks this background activity start (BAL_BLOCK), as expected: the full-screen intent of the
        // notification above shows the alarm page there.
        runCatching { startActivity(AlarmActivity.intent(this)) }
        handler.removeCallbacks(timeout)
        handler.postDelayed(timeout, MAX_RING_MS)
        return START_NOT_STICKY
    }

    private fun buildNotification(slots: LongArray): android.app.Notification {
        val screen = PendingIntent.getActivity(
            this, 7, AlarmActivity.intent(this),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val silence = PendingIntent.getService(
            this, 8, Intent(this, AlarmService::class.java).setAction(ACTION_SILENCE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        // No medicine names here: this notification is public on the lock screen.
        val title = if (slots.isEmpty()) getString(R.string.alarm_test_title)
        else getString(R.string.alarm_notif_title, formatTime(this, slots.last()))
        return NotificationCompat.Builder(this, CHANNEL_RINGING)
            .setSmallIcon(R.drawable.ic_stat_pill)
            .setContentTitle(title)
            .setContentText(getString(R.string.alarm_notif_text))
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setFullScreenIntent(screen, true)
            .setContentIntent(screen)
            .setOngoing(true)
            .addAction(0, getString(R.string.alarm_silence), silence)
            .build()
    }

    /** Reads the settings and starts the sound; on any failure the slots are posted again with their channel sound. */
    private suspend fun ring() {
        try {
            val s = graph.settings.current()
            startSound(s.soundUri, s.vibrate)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "alarm sound failed (${e.javaClass.simpleName})")
            soundFailed(stop = true)
        }
    }

    private fun startSound(soundUri: String?, vibrate: Boolean) {
        if (_ringing.value == null) return
        val am = getSystemService(AudioManager::class.java)
        val inCall = am.mode == AudioManager.MODE_IN_CALL || am.mode == AudioManager.MODE_IN_COMMUNICATION
        if (player == null && !inCall) {
            // Focus first, then play: on Android 17 a refused request means the player may be muted silently.
            focus?.let { runCatching { am.abandonAudioFocusRequest(it) } }
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(alarmAttrs)
                .build()
            focus = request
            val focusResult = am.requestAudioFocus(request)
            val candidates = listOfNotNull(
                soundUri?.let(Uri::parse),
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE),
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
            )
            for (uri in candidates) {
                val mp = MediaPlayer()
                try {
                    mp.setAudioAttributes(alarmAttrs)
                    mp.setDataSource(this, uri)
                    mp.isLooping = true
                    mp.prepare()
                    mp.start()
                    player = mp
                    break
                } catch (e: Exception) {
                    Log.w(TAG, "alarm sound failed, trying the next one", e)
                    mp.release()
                }
            }
            when (ReminderLogic.ringOutcome(Build.VERSION.SDK_INT, focusResult, playerStarted = player != null)) {
                ReminderLogic.RingOutcome.RING -> Unit
                ReminderLogic.RingOutcome.RING_AND_REPOST -> {
                    Log.w(TAG, "audio focus refused: also posting with the channel sound")
                    soundFailed(stop = false)
                }
                ReminderLogic.RingOutcome.REPOST -> {
                    Log.w(TAG, "no alarm sound could start: posting with the channel sound")
                    soundFailed(stop = false)
                }
            }
        }
        if (vibrate && vibrator == null) {
            val v = if (Build.VERSION.SDK_INT >= 31) {
                getSystemService(VibratorManager::class.java).defaultVibrator
            } else {
                @Suppress("DEPRECATION") getSystemService(Vibrator::class.java)
            }
            if (v != null && v.hasVibrator()) {
                @Suppress("DEPRECATION")
                v.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 700, 500, 700, 1500), 0), alarmAttrs)
                vibrator = v
            }
        }
    }

    /**
     * The alarm may not be heard: post the ringing slots again with their channel sound (the test alarm: the plain
     * test notification), fire-and-forget. With [stop], also stop ringing cleanly. Never throws.
     */
    private fun soundFailed(stop: Boolean) {
        val slots = _ringing.value
        if (slots != null) {
            runCatching {
                val g = applicationContext.graph
                g.scope.launch {
                    runCatching {
                        if (slots.isEmpty()) g.notifications.showTestNotification() else g.scheduler.repostWithSound(slots)
                    }
                }
            }
        }
        if (stop) runCatching { stopRinging() }
    }

    private fun stopRinging() {
        handler.removeCallbacks(timeout)
        player?.let { runCatching { it.stop() }; it.release() }
        player = null
        vibrator?.cancel()
        vibrator = null
        focus?.let { runCatching { getSystemService(AudioManager::class.java).abandonAudioFocusRequest(it) } }
        focus = null
        _ringing.value = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        handler.removeCallbacks(timeout)
        player?.let { runCatching { it.stop() }; it.release() }
        player = null
        vibrator?.cancel()
        focus?.let { runCatching { getSystemService(AudioManager::class.java).abandonAudioFocusRequest(it) } }
        _ringing.value = null
        scope.cancel()
        super.onDestroy()
    }
}
