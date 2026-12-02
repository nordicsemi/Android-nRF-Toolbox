package no.nordicsemi.android.toolbox.profile.manager

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import no.nordicsemi.android.toolbox.profile.manager.R
import no.nordicsemi.android.toolbox.profile.parser.prx.AlarmLevel
import timber.log.Timber
import kotlin.time.Duration

/** Signals the alerts requested by a connected device. */
interface Alarm {
    /**
     * Signals the alert, replacing the one that is playing, or stops it for [AlarmLevel.NONE].
     *
     * @param level The alert level.
     * @param duration How long to signal the alert, or until stopped if `null`.
     */
    fun play(level: AlarmLevel, duration: Duration? = null)

    /** Stops the alert. */
    fun stop()

    /** Stops the sound and the vibration of the alert, but not the alert itself. */
    fun stopSound()

    /**
     * Whether the alert is signalled with the sound and the vibration.
     *
     * The alert is shown on the notification either way, so that it can be muted.
     */
    var isSoundEnabled: Boolean

    /** Called when the user asks to mute the alert, for example from its notification. */
    var onMuteRequested: (() -> Unit)?
}

/**
 * Signals the alert using the sound and the vibration of the phone.
 *
 * A mild alert is a notification sound, and a high alert is the alarm sound with the vibration.
 */
internal class AlarmPlayer(context: Context) : Alarm {
    private val context = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var ringtone: Ringtone? = null
    private var timeout: Job? = null
    private var isReceiverRegistered = false

    override var onMuteRequested: (() -> Unit)? = null

    private val preferences = this.context.getSharedPreferences("proximity", Context.MODE_PRIVATE)

    override var isSoundEnabled: Boolean
        get() = preferences.getBoolean(KEY_SOUND_ENABLED, true)
        set(value) = preferences.edit { putBoolean(KEY_SOUND_ENABLED, value) }

    private val muteReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            onMuteRequested?.invoke() ?: stop()
        }
    }

    override fun play(level: AlarmLevel, duration: Duration?) {
        stop()
        if (level == AlarmLevel.NONE) return
        try {
            // Without the sound, only the notification is shown.
            if (isSoundEnabled) signal(level)
            showNotification(isLinkLoss = duration != null)
        } catch (e: Exception) {
            Timber.e(e, "Failed to signal the alert")
        }
        duration?.let {
            timeout = scope.launch {
                delay(it)
                stop()
            }
        }
    }

    private fun signal(level: AlarmLevel) {
        try {
            val type = if (level == AlarmLevel.HIGH) RingtoneManager.TYPE_ALARM else RingtoneManager.TYPE_NOTIFICATION
            ringtone = RingtoneManager.getRingtone(context, RingtoneManager.getDefaultUri(type))?.apply {
                audioAttributes = AudioAttributes.Builder()
                    .setUsage(
                        if (level == AlarmLevel.HIGH) AudioAttributes.USAGE_ALARM
                        else AudioAttributes.USAGE_NOTIFICATION_RINGTONE
                    )
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) isLooping = true
                play()
            }
            if (level == AlarmLevel.HIGH) vibrate()
        } catch (e: Exception) {
            Timber.e(e, "Failed to signal the alert")
        }
    }

    override fun stop() {
        timeout?.cancel()
        timeout = null
        stopSound()
        hideNotification()
    }

    override fun stopSound() {
        try {
            ringtone?.stop()
            vibrator().cancel()
        } catch (e: Exception) {
            Timber.e(e, "Failed to stop the alert")
        }
        ringtone = null
    }

    /** Shows a high priority notification with an action to mute the alert. */
    private fun showNotification(isLinkLoss: Boolean) {
        if (!isReceiverRegistered) {
            ContextCompat.registerReceiver(
                context,
                muteReceiver,
                IntentFilter(ACTION_MUTE),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            isReceiverRegistered = true
        }
        val manager = NotificationManagerCompat.from(context)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.prx_alarm_channel),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = context.getString(R.string.prx_alarm_channel_description)
                // The sound and the vibration are played by the player.
                setSound(null, null)
                enableVibration(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            manager.createNotificationChannel(channel)
        }
        if (ActivityCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        ) {
            return
        }
        val muteIntent = PendingIntent.getBroadcast(
            context,
            0,
            Intent(ACTION_MUTE).setPackage(context.packageName),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val openIntent = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
            PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE)
        }
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_prx_alarm)
            .setContentTitle(context.getString(R.string.prx_alarm_title))
            .setContentText(
                context.getString(
                    if (isLinkLoss) R.string.prx_alarm_link_loss_text else R.string.prx_alarm_text
                )
            )
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .addAction(0, context.getString(R.string.prx_alarm_mute), muteIntent)
            .build()
        manager.notify(NOTIFICATION_ID, notification)
    }

    private fun hideNotification() {
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
        if (isReceiverRegistered) {
            context.unregisterReceiver(muteReceiver)
            isReceiverRegistered = false
        }
    }

    /** Vibrates until stopped. */
    private fun vibrate() {
        val pattern = longArrayOf(0, 500, 500)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vibrator().vibrate(VibrationEffect.createWaveform(pattern, 0))
        } else {
            @Suppress("DEPRECATION")
            vibrator().vibrate(pattern, 0)
        }
    }

    private fun vibrator(): Vibrator =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }

    private companion object {
        const val CHANNEL_ID = "proximity_alarm"
        const val NOTIFICATION_ID = 0x5058
        const val KEY_SOUND_ENABLED = "sound_enabled"
        const val ACTION_MUTE = "no.nordicsemi.android.toolbox.profile.manager.MUTE_ALARM"
    }
}
