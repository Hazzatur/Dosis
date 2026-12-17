package com.hazzatur.dosis.reminders

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationChannelGroup
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.hazzatur.dosis.MainActivity
import com.hazzatur.dosis.R
import com.hazzatur.dosis.data.ReminderStyle
import com.hazzatur.dosis.data.SettingsStore
import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.shared.repo.PersonLabel
import com.hazzatur.dosis.shared.text.DoseUnits
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.text.DateFormat
import java.util.Date
import java.util.Locale

class Notifications(private val context: Context, private val settings: SettingsStore) {

    private val nm = context.getSystemService(NotificationManager::class.java)
    private val soundCheck = Mutex()

    companion object {
        const val GROUP_REMINDERS = "reminders"
        const val DOSE_CHANNEL_PREFIX = "doses_r"
        const val CHANNEL_GENERAL = "general"
        const val TAG_SLOT = "slot"
        private const val TAG_SOUND_MISSING = "sound_missing"
        const val EXTRA_PLANNED_AT = "com.hazzatur.dosis.extra.PLANNED_AT"
        /** v0.7: the person key of a per-person slot notification (see [PersonSlots]). */
        const val EXTRA_PERSON = "com.hazzatur.dosis.extra.PERSON"
        /** The dose ids a slot notification shows (ids only, never names): lets a sync re-home them. */
        const val EXTRA_DOSE_IDS = "com.hazzatur.dosis.extra.DOSE_IDS"

        fun slotNotificationId(plannedAt: Long): Int = (plannedAt / 60_000L).toInt()

        /** "2 tablets" / "2 tabletas" in the app's language; never throws. */
        fun formatAmount(med: MedicationEntity): String =
            DoseUnits.format(med.doseAmount, med.doseUnit, Locale.getDefault().language)
    }

    suspend fun doseChannelId(): String = DOSE_CHANNEL_PREFIX + settings.current().channelRevision

    /**
     * Channels are immutable once created (sound, vibration). The dose channel id carries a revision;
     * when the user changes sound the revision is bumped, a new channel is created, and old ones deleted.
     */
    suspend fun ensureChannels() {
        val soundReset = resetMissingSound()
        val s = settings.current()
        val id = DOSE_CHANNEL_PREFIX + s.channelRevision
        nm.createNotificationChannelGroup(NotificationChannelGroup(GROUP_REMINDERS, context.getString(R.string.channel_group_reminders)))

        if (nm.getNotificationChannel(id) == null) {
            val alarm = s.reminderStyle == ReminderStyle.ALARM
            val sound: Uri = s.soundUri?.let(Uri::parse)
                ?: RingtoneManager.getDefaultUri(if (alarm) RingtoneManager.TYPE_ALARM else RingtoneManager.TYPE_NOTIFICATION)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            val attrs = AudioAttributes.Builder()
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .setUsage(if (alarm) AudioAttributes.USAGE_ALARM else AudioAttributes.USAGE_NOTIFICATION)
                .build()
            val ch = NotificationChannel(id, context.getString(R.string.channel_doses), NotificationManager.IMPORTANCE_HIGH).apply {
                description = context.getString(R.string.channel_doses_desc)
                group = GROUP_REMINDERS
                setSound(sound, attrs)
                enableVibration(s.vibrate)
                if (s.vibrate) vibrationPattern = longArrayOf(0, 400, 200, 400, 200, 400)
                lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE
                setBypassDnd(alarm)
            }
            nm.createNotificationChannel(ch)
        }
        // Remove stale revisions.
        nm.notificationChannels
            .filter { it.id.startsWith(DOSE_CHANNEL_PREFIX) && it.id != id }
            .forEach { nm.deleteNotificationChannel(it.id) }

        AlarmService.ensureChannel(context)
        if (nm.getNotificationChannel(CHANNEL_GENERAL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_GENERAL, context.getString(R.string.channel_general), NotificationManager.IMPORTANCE_DEFAULT)
                    .apply { group = GROUP_REMINDERS }
            )
        }
        if (soundReset) showSoundMissing()
    }

    /**
     * A channel whose sound file was deleted may ring silently. If the chosen sound is definitely gone, go back
     * to the default sound (setSound bumps the channel revision, so the new channel gets it). Never throws.
     */
    private suspend fun resetMissingSound(): Boolean = try {
        soundCheck.withLock {
            val s = settings.current()
            val uri = s.soundUri
            if (uri != null && CustomSound.isMissing(context, uri)) {
                settings.setSound(s.reminderStyle, null, s.vibrate)
                true
            } else false
        }
    } catch (e: Exception) {
        if (e is kotlinx.coroutines.CancellationException) throw e
        false
    }

    /** One-time notice; posted once per reset, since the sound is null afterwards. */
    private fun showSoundMissing() {
        if (!canPost()) return
        val n = NotificationCompat.Builder(context, CHANNEL_GENERAL)
            .setSmallIcon(R.drawable.ic_stat_pill)
            .setContentTitle(context.getString(R.string.sound_missing_title))
            .setContentText(context.getString(R.string.sound_missing_body))
            .setStyle(NotificationCompat.BigTextStyle().bigText(context.getString(R.string.sound_missing_body)))
            .setContentIntent(
                PendingIntent.getActivity(
                    context, 2,
                    Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
            .setAutoCancel(true)
            .build()
        try { NotificationManagerCompat.from(context).notify(TAG_SOUND_MISSING, 1, n) } catch (_: SecurityException) {}
    }

    fun canPost(): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** Localized texts for [SlotContent] (the only Android part of it). */
    private val slotTexts = object : SlotTexts {
        override fun title(count: Int, time: String, label: String): String =
            context.resources.getQuantityString(R.plurals.notif_people_title, count, count, time, label)
        override fun publicTitle(label: String): String = context.getString(R.string.notif_public_person, label)
        override fun takeAll(single: Boolean, label: String): String =
            if (single) context.getString(R.string.action_take_all) else context.getString(R.string.today_take_all_person, label)
        override fun numbered(n: Int): String = context.getString(R.string.person_numbered_fallback, n)
        override fun amount(med: MedicationEntity): String = formatAmount(med)
    }

    /**
     * One notification per (time slot, person) (plan v0.7 §5.2, DECIDED 5), listing every medicine of [group] still
     * pending in it. Its Take carries exactly the dose ids it shows; [refused] = a Take of it was refused (its subtext
     * says so). [people] = everyone (labels), [meds] = the medicines by id.
     */
    internal suspend fun showSlot(
        plannedAt: Long, group: PersonGroup, people: List<PersonEntity>, meds: Map<String, MedicationEntity>,
        isRealert: Boolean, silent: Boolean = false, refused: Boolean = false,
    ) {
        if (!canPost() || group.doses.isEmpty()) return
        ensureChannels()
        val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(plannedAt))
        val c = SlotContent.of(plannedAt, time, group, people, meds, slotTexts)

        val style = NotificationCompat.InboxStyle().setBigContentTitle(c.title)
        c.lines.forEach(style::addLine)
        val subText = when {
            refused -> context.getString(R.string.notif_take_refused)
            isRealert -> context.getString(R.string.notif_reminder_again)
            else -> null
        }
        when {
            refused -> style.setSummaryText(context.getString(R.string.notif_take_refused))
            c.hasTips -> style.setSummaryText(context.getString(R.string.notif_see_instructions))
        }

        val open = openIntent(c.id)
        val snoozeMinutes = settings.current().snoozeMinutes

        // Lock screen: the person's label only, never medicine names (DECIDED 2/6).
        val publicVersion = NotificationCompat.Builder(context, doseChannelId())
            .setSmallIcon(R.drawable.ic_stat_pill)
            .setContentTitle(c.publicTitle)
            .build()

        val n = NotificationCompat.Builder(context, doseChannelId())
            .setSmallIcon(R.drawable.ic_stat_pill)
            .setContentTitle(c.title)
            .setContentText(c.lines.joinToString(", "))
            .setStyle(style)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(open)
            .setAutoCancel(false)
            .setOnlyAlertOnce(false)
            .setWhen(plannedAt)
            .setShowWhen(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setSubText(subText)
            .setSilent(silent)
            .addExtras(android.os.Bundle().apply {
                putLong(EXTRA_PLANNED_AT, plannedAt)
                putString(EXTRA_PERSON, c.personKey)
                putStringArray(EXTRA_DOSE_IDS, c.ids.toTypedArray())
            })
            .addAction(0, c.takeLabel, DoseActionReceiver.pending(context, DoseActionReceiver.ACTION_TAKE_ALL, plannedAt, c.personKey, c.ids))
            .addAction(0, context.getString(R.string.action_snooze_n, snoozeMinutes), DoseActionReceiver.pending(context, DoseActionReceiver.ACTION_SNOOZE, plannedAt, c.personKey))
            .addAction(0, context.getString(R.string.action_open), open)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(c.tag, c.id, n)
        } catch (_: SecurityException) {
            // Permission revoked between check and notify.
        }
    }

    /**
     * Opens the app from a slot notification. Shared by every notification of that minute (per-person ones and the
     * plain fallback), so all of them carry [MainActivity.EXTRA_FROM_REMINDER] (it resets the view filter to Everyone).
     */
    private fun openIntent(id: Int): PendingIntent = PendingIntent.getActivity(
        context, id,
        Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(MainActivity.EXTRA_FROM_REMINDER, true),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /**
     * Last resort when [showSlot] failed for [plannedAt] (a broken translation, a formatting helper, …): a plain
     * notification in the same place, with fixed text (no format arguments) and the dose channel's sound. Tapping it
     * opens the app; it is replaced or cleared like the slot's own notification. Never throws.
     */
    fun showSlotFallback(plannedAt: Long) {
        try {
            if (!canPost()) return
            val (title, text) = ReminderLogic.fallbackText(Locale.getDefault().language)
            val id = slotNotificationId(plannedAt)
            val open = openIntent(id)
            val n = NotificationCompat.Builder(context, fallbackChannelId())
                .setSmallIcon(R.drawable.ic_stat_pill)
                .setContentTitle(title)
                .setContentText(text)
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setContentIntent(open)
                .setAutoCancel(false)
                .setWhen(plannedAt)
                .setShowWhen(true)
                // No medicine names in it.
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .addExtras(android.os.Bundle().apply { putLong(EXTRA_PLANNED_AT, plannedAt) })
                .build()
            try {
                NotificationManagerCompat.from(context).notify(TAG_SLOT, id, n)
            } catch (_: SecurityException) {
                // Permission revoked between check and notify.
            }
        } catch (e: Exception) {
            Log.w("Dosis", "fallback notification failed (${e.javaClass.simpleName})")
        }
    }

    /**
     * The current dose channel (it has the sound) if it exists; else the general one, created if needed. Reads no
     * settings: they may be what failed.
     */
    private fun fallbackChannelId(): String {
        nm.notificationChannels
            .firstOrNull { it.id.startsWith(DOSE_CHANNEL_PREFIX) }
            ?.let { return it.id }
        if (nm.getNotificationChannel(CHANNEL_GENERAL) == null) {
            val name = runCatching { context.getString(R.string.channel_general) }.getOrDefault("Dosis")
            nm.createNotificationChannel(NotificationChannel(CHANNEL_GENERAL, name, NotificationManager.IMPORTANCE_DEFAULT))
        }
        return CHANNEL_GENERAL
    }

    /** Cancels every notification of the minute [plannedAt]: the person-free one and each person's. */
    fun cancelSlot(plannedAt: Long) {
        val id = slotNotificationId(plannedAt)
        nm.cancel(TAG_SLOT, id)
        try {
            nm.activeNotifications.filter { it.id == id && SlotContent.keyOfTag(it.tag) != null }.forEach { nm.cancel(it.tag, id) }
        } catch (e: Exception) {
            Log.w("Dosis", "slot notifications not listed (${e.javaClass.simpleName})")
        }
    }

    /** Cancels one person's notification of [plannedAt]; [key] null = the person-free one (v0.6 / plain fallback). */
    fun cancelSlot(plannedAt: Long, key: String?) = nm.cancel(SlotContent.tagOf(key), slotNotificationId(plannedAt))

    /** planned slot times of currently visible slot notifications (each minute once). */
    fun visibleSlots(): List<Long> = visibleSlotPersons().map { it.plannedAt }.distinct()

    /** Visible slot notifications per (minute, person key); key null = the person-free one. */
    internal fun visibleSlotPersons(): List<VisibleSlot> = nm.activeNotifications.mapNotNull { sbn ->
        val tag = sbn.tag ?: return@mapNotNull null
        val key = if (tag == TAG_SLOT) null else SlotContent.keyOfTag(tag) ?: return@mapNotNull null
        val at = sbn.notification.extras.getLong(EXTRA_PLANNED_AT, 0L).takeIf { it > 0 } ?: return@mapNotNull null
        VisibleSlot(at, key, sbn.notification.extras.getStringArray(EXTRA_DOSE_IDS)?.toList())
    }

    suspend fun showTest() {
        if (!canPost()) return
        ensureChannels()
        // Alarm style: test the real alarm (sound on the alarm volume + full-screen page), behind the same gate as a
        // real dose, so the test never rings in a way the doses would not.
        val ringsWithService = ReminderLogic.ringsWithService(
            alarmStyle = settings.current().reminderStyle == ReminderStyle.ALARM,
            canPost = true,
            canExact = ReminderScheduler.canExact(context),
        )
        if (ringsWithService && AlarmService.start(context, LongArray(0))) return
        showTestNotification()
    }

    /** The test as a plain notification with the dose channel's sound (also the fallback when the test alarm can't sound). */
    suspend fun showTestNotification() {
        if (!canPost()) return
        val n = NotificationCompat.Builder(context, doseChannelId())
            .setSmallIcon(R.drawable.ic_stat_pill)
            .setContentTitle(context.getString(R.string.notif_test_title))
            .setContentText(context.getString(R.string.notif_test_body))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .build()
        try { NotificationManagerCompat.from(context).notify("test", 1, n) } catch (_: SecurityException) {}
    }
}

/** Localized texts of a slot notification (an interface so [SlotContent] stays pure and unit-tested). */
internal interface SlotTexts {
    /** `notif_people_title`: "Uno · 8:00 · 2 medicines". */
    fun title(count: Int, time: String, label: String): String
    /** `notif_public_person`: "Medicine reminder · Uno" (the lock-screen version: no medicine names). */
    fun publicTitle(label: String): String
    /** `action_take_all` while the household has one person, else `today_take_all_person` ("Take all · Uno"). */
    fun takeAll(single: Boolean, label: String): String
    /** `person_numbered_fallback`: "Person 1". */
    fun numbered(n: Int): String
    fun amount(med: MedicationEntity): String
}

/** What one (minute, person) notification says and does (plan v0.7 §5.2). Pure. */
internal data class SlotContent(
    val tag: String,
    val id: Int,
    val personKey: String,
    val label: String,
    val title: String,
    val lines: List<String>,
    val hasTips: Boolean,
    val publicTitle: String,
    val takeLabel: String,
    /** Exactly the dose ids this notification shows: its Take logs these and nothing else (RT C4). */
    val ids: List<String>,
) {
    companion object {
        private const val TAG_PREFIX = Notifications.TAG_SLOT + ":"

        /** "slot:<personKey>"; null = the person-free "slot" (v0.6 and the plain fallback). */
        fun tagOf(key: String?): String = if (key == null) Notifications.TAG_SLOT else TAG_PREFIX + key

        /** The person key of a per-person tag, else null. */
        fun keyOfTag(tag: String?): String? = tag?.takeIf { it.startsWith(TAG_PREFIX) }?.removePrefix(TAG_PREFIX)?.takeIf { it.isNotEmpty() }

        fun of(
            plannedAt: Long, time: String, group: PersonGroup, people: List<PersonEntity>,
            meds: Map<String, MedicationEntity>, texts: SlotTexts,
        ): SlotContent {
            val label = PersonLabel.display(group.person, people, texts::numbered)
            val single = people.count { !it.deleted } <= 1
            val lines = group.doses.mapNotNull { d ->
                val m = meds[d.medicationId] ?: return@mapNotNull null
                buildString {
                    append(m.name)
                    if (m.strength.isNotBlank()) append(" ").append(m.strength)
                    append(" · ").append(texts.amount(m))
                }
            }
            return SlotContent(
                tag = tagOf(group.key),
                id = Notifications.slotNotificationId(plannedAt),
                personKey = group.key,
                label = label,
                title = texts.title(lines.size, time, label),
                lines = lines,
                hasTips = group.doses.any { meds[it.medicationId]?.instructions?.isNotBlank() == true },
                publicTitle = texts.publicTitle(label),
                takeLabel = texts.takeAll(single, label),
                ids = group.doses.map { it.id },
            )
        }
    }
}
