package com.noop.ringalerts

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.noop.R
import com.noop.notif.StaleBatteryAlertPolicy
import com.noop.ui.appLaunchIntent

/**
 * Posts the four ring alerts as local system notifications. Nothing leaves the device. Each call is
 * defensive: a revoked notification permission or an OEM quirk must never throw into a worker or collector.
 * One channel, so the wearer can mute all four from system settings in one place.
 */
internal object RingAlertNotifier {
    private const val CHANNEL_ID = "noop_ring_alerts"

    // 4201-4213 and 43xx are taken elsewhere in the app.
    private const val ID_LOW_BATTERY = 4261
    private const val ID_NO_SYNC = 4262
    private const val ID_NOT_WORN = 4263
    private const val ID_OUT_OF_RANGE = 4264

    /** [ageSeconds] is how old the reading is; it is shown only once it is old enough to matter. */
    fun lowBattery(context: Context, pct: Int, ageSeconds: Long) {
        val body = if (ageSeconds >= RingAlertConfig.SHOW_AGE_AFTER_SEC) {
            context.getString(
                R.string.ring_alert_low_battery_stale_body,
                pct,
                StaleBatteryAlertPolicy.ageLabel(ageSeconds),
            )
        } else {
            context.getString(R.string.ring_alert_low_battery_body, pct)
        }
        post(context, ID_LOW_BATTERY, R.string.ring_alert_low_battery_title, body)
    }

    fun noSync(context: Context, ageSeconds: Long) {
        post(
            context, ID_NO_SYNC, R.string.ring_alert_no_sync_title,
            context.getString(R.string.ring_alert_no_sync_body, StaleBatteryAlertPolicy.ageLabel(ageSeconds)),
        )
    }

    fun notWorn(context: Context) {
        post(
            context, ID_NOT_WORN, R.string.ring_alert_not_worn_title,
            context.getString(R.string.ring_alert_not_worn_body),
        )
    }

    fun outOfRange(context: Context, minutes: Long) {
        post(
            context, ID_OUT_OF_RANGE, R.string.ring_alert_out_of_range_title,
            context.getString(R.string.ring_alert_out_of_range_body, minutes.toInt()),
        )
    }

    @SuppressLint("MissingPermission") // guarded by areNotificationsEnabled() + runCatching
    private fun post(context: Context, id: Int, titleRes: Int, body: String) {
        runCatching {
            if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return
            ensureChannel(context)
            val openApp = PendingIntent.getActivity(
                context, id,
                appLaunchIntent(context),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val n = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_heart)
                .setContentTitle(context.getString(titleRes))
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setContentIntent(openApp)
                .setAutoCancel(true)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .build()
            NotificationManagerCompat.from(context).notify(id, n)
        }
    }

    private fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        runCatching {
            val mgr = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (mgr.getNotificationChannel(CHANNEL_ID) != null) return
            mgr.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.ring_alert_channel_name),
                    NotificationManager.IMPORTANCE_DEFAULT,
                ).apply { description = context.getString(R.string.ring_alert_channel_desc) },
            )
        }
    }
}
