package com.malisah.vpn

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build

/** Bağlıyken bildirim çubuğunda duran "Kalkan VPN · Bağlı" bildirimi. */
object Notif {
    const val ID = 61
    private const val CHANNEL = "baglanti"

    fun ensureChannel(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "VPN bağlantısı", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Bağlantı durumu ve hızlı kesme düğmesi"
                    setShowBadge(false)
                }
            )
        }
    }

    fun build(ctx: Context, text: String): Notification {
        ensureChannel(ctx)
        val open = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getBroadcast(
            ctx, 1, Intent(ctx, StopReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_shield)
            .setContentTitle("Kalkan VPN")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null, "Bağlantıyı kes", stop).build())
            .build()
    }

    fun update(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        when (Engine.status) {
            Engine.Status.ON -> {
                val p = Engine.profile?.name ?: ""
                nm.notify(ID, build(ctx, "🔒 Bağlı · ${Engine.activeMode?.label} mod · $p"))
            }
            Engine.Status.CONNECTING -> nm.notify(ID, build(ctx, Engine.message.ifBlank { "Bağlanıyor…" }))
            else -> nm.cancel(ID)
        }
    }
}

class StopReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (Engine.isOn || Engine.isBusy) Engine.disconnect()
    }
}
