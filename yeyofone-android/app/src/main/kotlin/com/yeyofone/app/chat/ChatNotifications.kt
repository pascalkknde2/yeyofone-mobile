package com.yeyofone.app.chat

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.yeyofone.app.MainActivity
import com.yeyofone.app.R

/**
 * Tells the person about a text that arrives while YeyoFone is not on screen. Tapping the notification
 * opens that conversation. On the lock screen it shows only "New message", not the text or the sender.
 */
object ChatNotifications {
    const val ACTION_OPEN_CHAT = "com.yeyofone.app.action.OPEN_CHAT"
    private const val EXTRA_PEER = "chat_peer"
    private const val CHANNEL_ID = "messages"
    private val peerPattern = Regex("^[A-Za-z0-9._+-]{1,32}$")

    fun ensureChannel(context: Context) {
        val channel = NotificationChannel(CHANNEL_ID, context.getString(R.string.messages_channel_name), NotificationManager.IMPORTANCE_HIGH)
            .apply { description = context.getString(R.string.messages_channel_description) }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    fun show(context: Context, peer: String, name: String, body: String) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val open = PendingIntent.getActivity(
            context, peer.hashCode(), intent(context, peer),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val hidden = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_phone)
            .setContentTitle(context.getString(R.string.messages_notification_private))
            .build()
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_phone)
            .setContentTitle(name)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(hidden)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(peer, NOTIFICATION_ID, notification) }
    }

    fun cancel(context: Context, peer: String) {
        NotificationManagerCompat.from(context).cancel(peer, NOTIFICATION_ID)
    }

    fun intent(context: Context, peer: String): Intent = Intent(ACTION_OPEN_CHAT)
        .setClass(context, MainActivity::class.java)
        .putExtra(EXTRA_PEER, peer)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)

    /** The extension to open, if [intent] is a chat notification tap. */
    fun peerFrom(intent: Intent?): String? = openChatPeer(intent?.action, intent?.getStringExtra(EXTRA_PEER))

    private const val NOTIFICATION_ID = 7
}

/** Only a plain extension is accepted; anything else in the extra is ignored. */
internal fun openChatPeer(action: String?, peer: String?): String? {
    if (action != ChatNotifications.ACTION_OPEN_CHAT) return null
    return peer?.takeIf { Regex("^[A-Za-z0-9._+-]{1,32}$").matches(it) }
}
