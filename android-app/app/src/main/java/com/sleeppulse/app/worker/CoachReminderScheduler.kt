package com.sleeppulse.app.worker

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.sleeppulse.app.MainActivity
import com.sleeppulse.app.R
import com.sleeppulse.app.data.prefs.SecurePreferencesStore
import com.sleeppulse.app.engine.CoachDailySchedule
import com.sleeppulse.app.engine.CoachTimePlanner
import java.time.ZonedDateTime

/**
 * Schedules and delivers daily proactive Sleepwell (佳眠 · 佳明睡眠教练) reminders:
 * 1. Tea / Coffee cutoff reminder (30 min before cutoff)
 * 2. Wind-down phone-down reminder (configurable 15/30/45 min before tonight's target bedtime)
 * 3. Exact-window Bedtime "该睡觉了" reminder with tonight's concrete "怎么睡" coaching action
 *
 * Uses `AlarmManager.setAndAllowWhileIdle` so it works reliably in Android Doze mode across
 * Android 8–15 WITHOUT requiring restricted `SCHEDULE_EXACT_ALARM` permission.
 */
object CoachReminderScheduler {

    const val ACTION_CAFFEINE_REMINDER = "com.sleepwell.app.action.CAFFEINE_CUTOFF_REMINDER"
    const val ACTION_WINDDOWN_REMINDER = "com.sleepwell.app.action.WINDDOWN_REMINDER"
    const val ACTION_BEDTIME_REMINDER = "com.sleepwell.app.action.BEDTIME_REMINDER"

    private const val REQ_CAFFEINE = 31001
    private const val REQ_WINDDOWN = 31002
    private const val REQ_BEDTIME = 31003

    private const val CHANNEL_ID = "sleepwell_coach_reminders"
    private const val CHANNEL_NAME = "佳眠 · 睡眠教练提醒"
    private const val NOTIF_CAFFEINE_ID = 202611
    private const val NOTIF_WINDDOWN_ID = 202612
    private const val NOTIF_BEDTIME_ID = 202613

    fun currentSchedule(prefs: SecurePreferencesStore): CoachDailySchedule {
        return CoachTimePlanner.buildSchedule(
            caffeineCutoffRaw = prefs.getLastCoachCaffeineCutoff(),
            bedtimeWindowRaw = prefs.getLastCoachBedtimeWindow(),
            windDownLeadMinutes = prefs.getBedtimeLeadMinutes(),
            tonightHowToSleepTip = prefs.getLastCoachTonightTip()
        )
    }

    fun scheduleAll(context: Context, prefs: SecurePreferencesStore) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val schedule = currentSchedule(prefs)
        val now = ZonedDateTime.now()

        if (prefs.isCaffeineReminderEnabled()) {
            val triggerMs = CoachTimePlanner.nextTriggerEpochMs(schedule.caffeineReminderTime, now)
            scheduleOne(alarmManager, triggerMs, buildAlarmPendingIntent(context, ACTION_CAFFEINE_REMINDER, REQ_CAFFEINE))
        } else {
            cancelOne(alarmManager, buildAlarmPendingIntent(context, ACTION_CAFFEINE_REMINDER, REQ_CAFFEINE))
        }

        if (prefs.isBedtimeReminderEnabled()) {
            val windTriggerMs = CoachTimePlanner.nextTriggerEpochMs(schedule.windDownTime, now)
            val bedTriggerMs = CoachTimePlanner.nextTriggerEpochMs(schedule.bedtimeTime, now)
            scheduleOne(alarmManager, windTriggerMs, buildAlarmPendingIntent(context, ACTION_WINDDOWN_REMINDER, REQ_WINDDOWN))
            scheduleOne(alarmManager, bedTriggerMs, buildAlarmPendingIntent(context, ACTION_BEDTIME_REMINDER, REQ_BEDTIME))
        } else {
            cancelOne(alarmManager, buildAlarmPendingIntent(context, ACTION_WINDDOWN_REMINDER, REQ_WINDDOWN))
            cancelOne(alarmManager, buildAlarmPendingIntent(context, ACTION_BEDTIME_REMINDER, REQ_BEDTIME))
        }
    }

    private fun scheduleOne(alarmManager: AlarmManager, triggerAtMs: Long, pi: PendingIntent) {
        runCatching {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
        }
    }

    private fun cancelOne(alarmManager: AlarmManager, pi: PendingIntent) {
        runCatching { alarmManager.cancel(pi) }
    }

    private fun buildAlarmPendingIntent(context: Context, action: String, requestCode: Int): PendingIntent {
        val intent = Intent(context, CoachReminderReceiver::class.java).apply {
            this.action = action
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun showCoachNotification(
        context: Context,
        action: String,
        prefs: SecurePreferencesStore,
        isPreview: Boolean = false
    ): Boolean {
        if (!MorningBriefNotifier.hasPermission(context)) return false
        ensureChannel(context)

        val schedule = currentSchedule(prefs)
        val prefix = if (isPreview) "【提醒预览】" else ""

        val (notifId, title, shortText, bigText) = when (action) {
            ACTION_CAFFEINE_REMINDER -> Quad(
                NOTIF_CAFFEINE_ID,
                "${prefix}☕ 佳眠教练：${schedule.caffeineCutoffHm} 起别喝茶和咖啡啦",
                "再过 30 分钟就到今日停茶/停咖啡时间，现在喝完最后一口。",
                "佳明睡眠教练提醒你：今天 ${schedule.caffeineCutoffHm} 后尽量别再喝茶、咖啡或奶茶，下午改喝温水，今晚前半夜才能顺利进入深睡回血。"
            )
            ACTION_WINDDOWN_REMINDER -> Quad(
                NOTIF_WINDDOWN_ID,
                "${prefix}🌙 佳眠教练：还有 ${prefs.getBedtimeLeadMinutes()} 分钟准备睡觉",
                "今晚建议 ${schedule.bedtimeHm} 入睡，现在把手机放一放、调暗灯光。",
                "今晚最佳上床窗：${schedule.bedtimeWindowLabel}。\n现在放下手机、调暗房间灯光准备洗漱。\n今晚怎么睡：${schedule.tonightHowToSleepTip}"
            )
            else -> Quad(
                NOTIF_BEDTIME_ID,
                "${prefix}🛏️ 该睡觉了！今晚建议 ${schedule.bedtimeHm} 上床",
                schedule.tonightHowToSleepTip,
                "佳明睡眠教练提醒：到点了，该睡觉啦！（推荐窗 ${schedule.bedtimeWindowLabel}）\n今晚怎么睡：${schedule.tonightHowToSleepTip}\n点此打开佳眠，顺手开启夜间声音监测。"
            )
        }

        val openIntent = PendingIntent.getActivity(
            context,
            notifId,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(shortText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bigText))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(openIntent)
            .build()

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(notifId, notification)
        return true
    }

    private fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            CHANNEL_NAME,
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "佳明睡眠教练每日提醒：几点别喝茶咖啡了、睡前放手机预告、准点该睡觉了"
        }
        nm.createNotificationChannel(channel)
    }

    private data class Quad(
        val id: Int,
        val title: String,
        val shortText: String,
        val bigText: String
    )
}

/**
 * Receives AlarmManager triggers for tea/coffee cutoff, wind-down, and bedtime "该睡觉了" alerts,
 * and automatically re-arms schedules after phone reboot or app update.
 */
class CoachReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val prefs = (context.applicationContext as? com.sleeppulse.app.SleepPulseApp)?.container?.prefs
            ?: SecurePreferencesStore(context.applicationContext)
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                CoachReminderScheduler.scheduleAll(context.applicationContext, prefs)
            }
            CoachReminderScheduler.ACTION_CAFFEINE_REMINDER -> {
                if (prefs.isCaffeineReminderEnabled()) {
                    CoachReminderScheduler.showCoachNotification(
                        context = context.applicationContext,
                        action = CoachReminderScheduler.ACTION_CAFFEINE_REMINDER,
                        prefs = prefs
                    )
                }
                CoachReminderScheduler.scheduleAll(context.applicationContext, prefs)
            }
            CoachReminderScheduler.ACTION_WINDDOWN_REMINDER,
            CoachReminderScheduler.ACTION_BEDTIME_REMINDER -> {
                if (prefs.isBedtimeReminderEnabled()) {
                    CoachReminderScheduler.showCoachNotification(
                        context = context.applicationContext,
                        action = intent.action ?: CoachReminderScheduler.ACTION_BEDTIME_REMINDER,
                        prefs = prefs
                    )
                }
                CoachReminderScheduler.scheduleAll(context.applicationContext, prefs)
            }
        }
    }
}
