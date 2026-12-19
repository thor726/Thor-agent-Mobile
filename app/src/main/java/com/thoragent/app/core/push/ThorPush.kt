package com.thoragent.app.core.push

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import com.thoragent.app.MainActivity
import com.thoragent.app.R
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * ThorPush — sisi HP dari push tahap 2.
 *
 * Defensiv soal konfigurasi Firebase: tanpa app/google-services.json
 * (project Firebase pemilik belum dibuat) FirebaseApp tidak
 * terkonfigurasi, aplikasi tetap jalan normal, dan UI melaporkan
 * jujur "menunggu google-services.json" alih-alih pura-pura aktif.
 */
object ThorPush {
    const val CHANNEL_PUSH = "thor_push_channel"
    const val EXTRA_OPEN_ROUTE = "thor_open_route"
    const val EXTRA_SESSION_ID = "thor_session_id"
    const val ROUTE_REMOTE = "remote"

    const val WAITING_CONFIG_MESSAGE =
        "Menunggu google-services.json dari project Firebase pemilik — " +
            "push belum bisa diaktifkan di build ini."

    /** true bila FirebaseApp berhasil terkonfigurasi dari google-services.json. */
    fun isFirebaseConfigured(context: Context): Boolean = try {
        val appContext = context.applicationContext
        FirebaseApp.getApps(appContext).isNotEmpty() ||
            FirebaseApp.initializeApp(appContext) != null
    } catch (e: Exception) {
        false
    }

    /** Ambil token FCM perangkat ini; gagal jujur bila belum terkonfigurasi. */
    suspend fun fcmToken(context: Context): String {
        if (!isFirebaseConfigured(context)) {
            throw IllegalStateException(WAITING_CONFIG_MESSAGE)
        }
        return suspendCancellableCoroutine { cont ->
            try {
                FirebaseMessaging.getInstance().token
                    .addOnSuccessListener { token ->
                        if (cont.isActive) {
                            if (token.isNullOrBlank()) {
                                cont.resumeWithException(
                                    IllegalStateException("Firebase tidak memberi token FCM")
                                )
                            } else {
                                cont.resume(token)
                            }
                        }
                    }
                    .addOnFailureListener { error ->
                        if (cont.isActive) cont.resumeWithException(error)
                    }
            } catch (e: Exception) {
                if (cont.isActive) cont.resumeWithException(e)
            }
        }
    }

    fun ensureChannel(context: Context) {
        val manager =
            context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (manager.getNotificationChannel(CHANNEL_PUSH) != null) return
        val channel = NotificationChannel(
            CHANNEL_PUSH,
            "Notifikasi Thor",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Pemberitahuan generik saat Thor di komputer selesai menjawab."
        }
        manager.createNotificationChannel(channel)
    }

    /**
     * Tampilkan notifikasi generik untuk wake FCM. Isi pesan tidak ikut
     * dikirim relay; ketuk notifikasi membuka tab Komputer.
     */
    fun showNotification(context: Context, payload: PushPayload) {
        ensureChannel(context)
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_OPEN_ROUTE, ROUTE_REMOTE)
            if (payload.sessionId.isNotEmpty()) {
                putExtra(EXTRA_SESSION_ID, payload.sessionId)
            }
        }
        val pending = PendingIntent.getActivity(
            context,
            payload.sessionId.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_PUSH)
            .setSmallIcon(R.drawable.ic_stat_thor)
            .setColor(0xFFA3E635.toInt())
            .setContentTitle(payload.notificationTitle)
            .setContentText(payload.notificationText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(payload.notificationText))
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()
        val id = if (payload.sessionId.isNotEmpty()) {
            payload.sessionId.hashCode()
        } else {
            payload.kind.hashCode()
        }
        try {
            manager.notify(id, notification)
        } catch (e: SecurityException) {
            // Izin POST_NOTIFICATIONS belum diberikan; jangan crash.
        }
    }
}
