package com.example.gothere.settled

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.example.gothere.MainActivity
import com.example.gothere.R
import com.example.gothere.notify.NotificationOpen
import com.example.gothere.util.Analytics
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * Local deadline reminders (free tier). One alarm per rule and offset, key
 * "settled_<ruleId>_<daysBefore>", fired 09:00 local. Inexact alarms: no exact alarm
 * permission needed and a few minutes' drift is fine. Rescheduled on save, app open
 * and reboot; all cancelled when the flag is off or the profile is cleared.
 */
object SettledReminders {
    const val CHANNEL_ID = "settled_deadlines"
    const val TYPE = "settled_deadline"
    private const val PREFS = "settled_prefs"
    private const val KEY_SCHEDULED = "scheduled_keys"
    const val EXTRA_RULE = "settled_rule"
    const val EXTRA_DAYS_BEFORE = "settled_days_before"
    const val EXTRA_TITLE = "settled_title"

    /** Pure: which reminders to schedule (future only), for tests and both entry points. */
    fun plan(timeline: List<Deadline>, today: LocalDate): List<Triple<String, LocalDate, Int>> =
        timeline.filter { it.date != null }.flatMap { d ->
            d.rule.remindersDaysBefore.mapNotNull { before ->
                val on = d.date!!.minusDays(before.toLong())
                if (on < today) null else Triple(d.rule.id, on, before)
            }
        }

    fun reschedule(context: Context, flagOn: Boolean = SettledFlag.isOn(context)) {
        cancelAll(context)
        if (!flagOn) return
        val profile = SettledStore.profile(context) ?: return
        val rules = SettledStore.rules(context)
        val today = LocalDate.now()
        val tl = SettledEngine.timeline(profile, rules, today, SettledStore.letters(context))
        val titles = tl.associate { it.rule.id to it.rule.title }
        val keys = mutableSetOf<String>()
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        for ((ruleId, on, before) in plan(tl, today)) {
            val key = "settled_${ruleId}_$before"
            var at = on.atTime(LocalTime.of(9, 0)).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            if (at < System.currentTimeMillis()) {
                if (on != today) continue
                at = System.currentTimeMillis() + 60_000 // today's 09:00 already passed: soon instead
            }
            val intent = Intent(context, SettledReminderReceiver::class.java)
                .putExtra(EXTRA_RULE, ruleId).putExtra(EXTRA_DAYS_BEFORE, before).putExtra(EXTRA_TITLE, titles[ruleId])
            val pi = PendingIntent.getBroadcast(context, key.hashCode(), intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            keys += key
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putStringSet(KEY_SCHEDULED, keys).apply()
    }

    fun cancelAll(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        prefs.getStringSet(KEY_SCHEDULED, emptySet())!!.forEach { key ->
            val pi = PendingIntent.getBroadcast(context, key.hashCode(), Intent(context, SettledReminderReceiver::class.java),
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)
            pi?.let { am.cancel(it); it.cancel() }
        }
        prefs.edit().remove(KEY_SCHEDULED).apply()
    }

    /** Call from MainActivity before NotificationOpen.track (which consumes the extras). */
    fun trackOpen(intent: Intent?) {
        if (intent?.getStringExtra(NotificationOpen.EXTRA_TYPE) != TYPE) return
        val rule = intent.getStringExtra(EXTRA_RULE) ?: return
        Analytics.log(Analytics.DEADLINE_REMINDER_OPENED, mapOf("rule_id" to rule, "days_before" to intent.getIntExtra(EXTRA_DAYS_BEFORE, -1)))
    }

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            mgr.createNotificationChannel(NotificationChannel(CHANNEL_ID, context.getString(R.string.settled_channel_name), NotificationManager.IMPORTANCE_DEFAULT))
        }
    }
}

class SettledReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val rule = intent.getStringExtra(SettledReminders.EXTRA_RULE) ?: return
        val before = intent.getIntExtra(SettledReminders.EXTRA_DAYS_BEFORE, 0)
        val title = intent.getStringExtra(SettledReminders.EXTRA_TITLE) ?: context.getString(R.string.settled_title)
        SettledReminders.ensureChannel(context)
        val open = Intent(Intent.ACTION_VIEW, Uri.parse(SettledEngine.deepLink(rule)), context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(NotificationOpen.EXTRA_TYPE, SettledReminders.TYPE)
            putExtra(NotificationOpen.EXTRA_ID, rule)
            putExtra(SettledReminders.EXTRA_RULE, rule)
            putExtra(SettledReminders.EXTRA_DAYS_BEFORE, before)
        }
        val pi = PendingIntent.getActivity(context, "open_$rule$before".hashCode(), open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val body = if (before == 0) context.getString(R.string.settled_notif_today)
        else context.resources.getQuantityString(R.plurals.settled_notif_in_days, before, before)
        val n = NotificationCompat.Builder(context, SettledReminders.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_name)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify("settled_$rule$before".hashCode(), n) }
    }
}

/**
 * Pending Settled deep link (gothere://settled or gothere://settled/rule/<id>) from a
 * reminder tap or Localista. MainAppContent navigates once the NavHost exists. Ignored
 * while the flag is off. Value: rule id, or "" for the Settled home.
 */
object SettledDeepLink {
    val pending = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    /** Pure (java.net.URI) so it is unit tested. */
    fun parse(link: String?): String? {
        val uri = runCatching { java.net.URI(link ?: return null) }.getOrNull() ?: return null
        if (uri.scheme != "gothere" || uri.host != "settled") return null
        val segs = (uri.path ?: "").split('/').filter { it.isNotEmpty() }
        return if (segs.size >= 2 && segs[0] == "rule" && segs[1].matches(Regex("[a-z0-9_]{1,64}"))) segs[1] else ""
    }

    fun capture(context: Context, intent: Intent?) {
        val data = intent?.data ?: return
        val rule = parse(data.toString()) ?: return
        // Debug builds: adb shell am start -d "gothere://settled?debug_flag=1" turns the flag on locally.
        if (com.example.gothere.BuildConfig.DEBUG && data.getQueryParameter("debug_flag") == "1") SettledFlag.setDebugOverride(context, true)
        if (!SettledFlag.isOn(context)) return
        pending.value = rule
    }
}
