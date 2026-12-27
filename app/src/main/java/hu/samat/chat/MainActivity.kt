package hu.samat.chat

import android.Manifest
import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import com.google.firebase.messaging.FirebaseMessaging
import org.json.JSONObject

fun Context.getFriendlyDeviceName(): String {
    val customName = try {
        Settings.Global.getString(contentResolver, Settings.Global.DEVICE_NAME)
    } catch (e: Exception) {
        null
    }

    if (!customName.isNullOrBlank()) {
        return customName
    }

    // Fallback to manufacturer + model
    val manufacturer = Build.MANUFACTURER
    val model = Build.MODEL
    return if (model.startsWith(manufacturer, ignoreCase = true)) {
        model.replaceFirstChar { it.uppercase() }
    } else {
        "${manufacturer.replaceFirstChar { it.uppercase() }} $model"
    }
}

class MainActivity : Activity() {
    private var fcmToken: String? = null
    private lateinit var webView: WebView

    private var BASE_URL: String = "https://chat.samat.hu"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Match the strip behind the status/nav bars to web app's background
        window.decorView.setBackgroundColor(Color.parseColor("#21212C"))

        // false = light (white) icons for dark backgrounds; true = dark (black) icons for light backgrounds
        val insetsController = WindowCompat.getInsetsController(window, window.decorView)
        insetsController.isAppearanceLightStatusBars = false
        insetsController.isAppearanceLightNavigationBars = false

        createNotificationChannel()

        // 1. Request notification permission on android 13+
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 101)
            }
        }

        // 2. fetch the FCM token
        FirebaseMessaging.getInstance().token.addOnCompleteListener { task ->
            if (task.isSuccessful) {
                fcmToken = task.result
            }
        }

        // 3. set up webview with js bridge
        webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.userAgentString = "${settings.userAgentString} SamatChatAndroid/1.0"
            
            webViewClient = object : WebViewClient() {
                override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                    super.doUpdateVisitedHistory(view, url, isReload)

                    val segments = url?.let { Uri.parse(it).pathSegments }
                    val chatId = if (segments?.getOrNull(0) == "chat") segments.getOrNull(1) else null
                    AppState.activeChatId = chatId
                    if (chatId != null) {
                        NotificationManagerCompat.from(this@MainActivity).cancel(chatId.hashCode())
                    }
                }
            }
            
            addJavascriptInterface(WebAppInterface(), "AndroidBridge")

            val chatId = this@MainActivity.intent.getStringExtra("chatId")
            val startUrl = if (chatId != null) "$BASE_URL/chat/$chatId" else BASE_URL
            loadUrl(startUrl)
        }

        setContentView(webView)
        ViewCompat.setOnApplyWindowInsetsListener(webView) { view, windowInsets ->
            val insets = windowInsets.getInsets(
                WindowInsetsCompat.Type.systemBars() or
                WindowInsetsCompat.Type.ime() or
                WindowInsetsCompat.Type.displayCutout()
            )
            view.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                topMargin = insets.top
                bottomMargin = insets.bottom
                leftMargin = insets.left
                rightMargin = insets.right
            }
            WindowInsetsCompat.CONSUMED
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent) // updates the activity's stored intent

        val chatId = intent.getStringExtra("chatId") ?: return
        // webView.loadUrl("$BASE_URL/chat/$chatId")

        // TODO: webView.evaluateJavascript ... to avoid full reload
        val location = "/chat/$chatId"
        val js = "window.navigate && window.navigate(${JSONObject.quote(location)})"
        webView.evaluateJavascript(js, null)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                "chat_messages", // must match the ID in CHatMessagingService
                "Chat Messages", // visible to the user in android settings
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Incoming chat notifications"
            }

            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (webView.canGoBack()) {
            webView.goBack()
            return
        }
        
        val url = webView.getUrl()
        val segments = url?.let { Uri.parse(it).pathSegments }
        val isHome = segments?.isEmpty() == true

        if (isHome) {
            super.onBackPressed()
        } else {
            val js = "window.navigate && window.navigate('/')"
            webView.evaluateJavascript(js, null)
        }
    }

    override fun onResume() {
        super.onResume()
        AppState.isInForeground = true
    }

    override fun onPause() {
        super.onPause()
        AppState.isInForeground = false
    }

    inner class WebAppInterface {
        @JavascriptInterface
        fun getFcmToken(): String? {
            return fcmToken
        }

        @JavascriptInterface
        fun getFriendlyDeviceName(): String {
            return this@MainActivity.getFriendlyDeviceName()
        }
    }
}
