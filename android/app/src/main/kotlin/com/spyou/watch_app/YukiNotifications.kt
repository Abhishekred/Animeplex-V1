package com.spyou.watch_app

import android.app.Notification
import android.service.notification.NotificationListenerService

/** Read only currently visible notifications, on an explicit Yuki command.
 * No storage, remote upload, notification interception or automatic replies. */
internal class YukiNotifications : NotificationListenerService() {
    companion object {
        @Volatile private var active: YukiNotifications? = null
        fun latest(whatsappOnly: Boolean): String? {
            val service = active ?: return null
            val items = runCatching { service.activeNotifications.orEmpty() }.getOrDefault(emptyArray())
                .filter { !it.isOngoing && (!whatsappOnly || it.packageName in setOf("com.whatsapp","com.whatsapp.w4b")) }
                .filter { it.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0 }
                .sortedByDescending { it.postTime }.take(3)
            return items.mapNotNull {
                val extras = it.notification.extras
                val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().take(70)
                val body = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty().take(180)
                if(title.isBlank() && body.isBlank()) null else listOf(title,body).filter { v -> v.isNotBlank() }.joinToString(": ")
            }.joinToString("। ").ifBlank { "अभी कोई पढ़ने लायक notification नहीं है।" }
        }
    }
    override fun onListenerConnected() { super.onListenerConnected(); active=this }
    override fun onListenerDisconnected() { if(active===this) active=null; super.onListenerDisconnected() }
    override fun onDestroy() { if(active===this) active=null; super.onDestroy() }
}
