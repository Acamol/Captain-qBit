package dev.yashgarg.qbit.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.yashgarg.qbit.QbitApplication
import kotlinx.coroutines.launch

class EventNotificationDismissReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val application = context.applicationContext as QbitApplication
        val pending = goAsync()
        application.applicationScope.launch {
            try {
                application.startup.awaitReady()
                EventNotifications.handleInteraction(application, intent)
            } finally {
                pending.finish()
            }
        }
    }
}
