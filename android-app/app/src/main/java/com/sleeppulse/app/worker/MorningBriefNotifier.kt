package com.sleeppulse.app.worker

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.sleeppulse.app.MainActivity
import com.sleeppulse.app.R
import com.sleeppulse.app.domain.model.AdvisorDailyReport
import com.sleeppulse.app.domain.model.DailyAnalysisResult
import com.sleeppulse.app.domain.model.RecoveryStatus

/**
 * Posts a clean, plain-Chinese morning sleep brief notification after morning Garmin sync
 * and AI diagnosis complete. Respects Android 13+ POST_NOTIFICATIONS runtime permission.
 */
object MorningBriefNotifier {

    private const val CHANNEL_ID = "sleepwell_morning_brief"
    private const val CHANNEL_NAME = "佳眠 · 佳明睡眠教练早报"
    private const val NOTIFICATION_ID = 202602

    fun hasPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            NotificationManagerCompat.from(context).areNotificationsEnabled()
        }
    }

    fun show(
        context: Context,
        analysis: DailyAnalysisResult,
        report: AdvisorDailyReport?,
        isPreview: Boolean = false
    ): Boolean {
        if (!hasPermission(context)) return false
        ensureChannel(context)

        val lightIcon = when (analysis.recoveryStatus) {
            RecoveryStatus.GREEN -> "🟢"
            RecoveryStatus.YELLOW_MAINTAIN -> "🟡"
            RecoveryStatus.YELLOW_RECOVER -> "🟠"
            RecoveryStatus.RED -> "🔴"
        }

        val prefix = if (isPreview) "【早报预览】" else ""
        val title = "$prefix$lightIcon 佳眠睡眠教练 · ${analysis.recoveryStatus.displayZh}"
        val headline = report?.headline?.takeIf { it.isNotBlank() } ?: analysis.recoveryStatus.actionTagZh
        val bodySummary = buildString {
            append(headline)
            append("\n☕ 停茶/咖啡：")
            append(analysis.recommendedCaffeineCutoff)
            append(" · 🛏️ 今晚建议睡：")
            append(analysis.recommendedBedtimeWindow)
            analysis.daytimeLoad?.let { load ->
                if (load.daytimeStrainScore >= 50) {
                    append("\n昨日白天消耗：")
                    append(load.strainLevelZh)
                    append("（")
                    append(load.daytimeStrainScore)
                    append("/100）")
                }
            }
        }

        val openIntent = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(headline)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bodySummary))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(openIntent)
            .build()

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, notification)
        return true
    }

    private fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            CHANNEL_NAME,
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "每天晨起同步佳明数据后，佳明睡眠教练推送今日状态、停茶咖啡点与今晚入睡计划"
        }
        nm.createNotificationChannel(channel)
    }
}
