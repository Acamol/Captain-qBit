package dev.yashgarg.qbit.utils

import android.view.ViewTreeObserver
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import dev.yashgarg.qbit.StartupGate
import kotlinx.coroutines.launch

/** Keeps the system splash visible until the saved theme, locale and privacy settings are ready. */
fun ComponentActivity.holdStartupDraw(startup: StartupGate) {
    if (startup.ready.value) return
    val view = window.decorView
    view.viewTreeObserver.addOnPreDrawListener(
        object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (!startup.ready.value) return false
                view.viewTreeObserver.removeOnPreDrawListener(this)
                return true
            }
        },
    )
    lifecycleScope.launch {
        startup.awaitReady()
        view.invalidate()
    }
}
