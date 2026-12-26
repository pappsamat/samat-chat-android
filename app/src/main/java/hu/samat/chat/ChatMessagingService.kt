package hu.samat.chat

import android.Manifest
import android.app.PendingIntent
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import java.net.URL
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import org.json.JSONObject

class ChatMessagingService : FirebaseMessagingService() {
    override fun onMessageReceived(message: RemoteMessage) {
        // new data message
        // message.data is Map<string, string>
        val rawPayload = message.data["payload"] ?: return
        val json = JSONObject(rawPayload)

        val content = json.getString("content")

        val author = json.getJSONObject("author")
        val authorName = author.optString("display_name", "Unknown")
        val avatarUrl = if (author.isNull("profile_image")) null else author.getString("profile_image")

        val chat = json.getJSONObject("chat")
        val chatId = chat.getString("id")
        val isGroup = chat.getString("type") != "direct"
        val chatName = if (chat.isNull("name")) "Unknown" else chat.getString("name")

        if (AppState.isInForeground && AppState.activeChatId == chatId) return

        val avatarBitmap = avatarUrl?.let { fetchCircularBitmap(it) }
        val avatarIcon = avatarBitmap?.let { IconCompat.createWithBitmap(it) }
        
        // TODO: use stored/cached data? (only important later if I add inline replies)
        val me = Person.Builder().setName("Me").build()

        val senderBuilder = Person.Builder().setName(authorName)
        avatarIcon?.let { senderBuilder.setIcon(it) }

        val sender = senderBuilder.build()

        val notificationManager = getSystemService(NotificationManager::class.java)

        // look for an active notification for this chat
        val existingNotification = notificationManager.activeNotifications
            .firstOrNull { it.id == chatId.hashCode() }
            ?.notification

        // reuse the existing style if found, otherwise create a new one
        val style = existingNotification?.let {
            NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(it)
        } ?: NotificationCompat.MessagingStyle(me).also {
            if (isGroup) {
                it.setGroupConversation(true)
                it.setConversationTitle(chatName)
            }
        }
        
        style.addMessage(content, System.currentTimeMillis(), sender)

        val intent = Intent(this, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            putExtra("chatId", chatId)
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }

        val pendingIntent = PendingIntent.getActivity(
            this,
            chatId.hashCode(), // unique request code per chat so extras don't overwrite eachother
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val shortcutBuilder = ShortcutInfoCompat.Builder(this, chatId)
            .setShortLabel(if (isGroup) chatName else authorName)
            .setLongLived(true)
            .setIntent(intent)
            .setPerson(sender)

        avatarIcon?.let { shortcutBuilder.setIcon(it) }

        ShortcutManagerCompat.pushDynamicShortcut(this, shortcutBuilder.build())

        val notificationBuilder = NotificationCompat.Builder(this, "chat_messages")
            .setSmallIcon(R.mipmap.ic_launcher)
            .setStyle(style)
            .setShortcutId(chatId)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)

        avatarBitmap?.let { notificationBuilder.setLargeIcon(it) }

        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
            NotificationManagerCompat.from(this).notify(chatId.hashCode(), notificationBuilder.build())
        }
    }

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        // triggered if firebase issues a new FCM token in the background
    }

    private fun fetchCircularBitmap(url: String): Bitmap? {
        return try {
            val raw = URL(url).openStream().use { BitmapFactory.decodeStream(it) } ?: return null
            val size = minOf(raw.width, raw.height)
            val output = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(output)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            val radius = size / 2f

            canvas.drawCircle(radius, radius, radius, paint)
            paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
            canvas.drawBitmap(raw, (size - raw.width) / 2f, (size - raw.height) / 2f, paint)
            output
        } catch (e: Exception) {
            null
        }
    }
}
