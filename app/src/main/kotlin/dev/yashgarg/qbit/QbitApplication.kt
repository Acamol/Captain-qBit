package dev.yashgarg.qbit

import android.app.Application
import android.os.Build
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import androidx.datastore.core.DataStore
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import dagger.hilt.android.HiltAndroidApp
import dev.yashgarg.qbit.data.manager.AppLockManager
import dev.yashgarg.qbit.data.models.AppPreferences
import dev.yashgarg.qbit.di.ApplicationScope
import dev.yashgarg.qbit.notifications.AppNotificationManager
import dev.yashgarg.qbit.utils.AppContextHolder
import dev.yashgarg.qbit.utils.CrashHandler
import dev.yashgarg.qbit.utils.LocalizedContext
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@HiltAndroidApp
class QbitApplication : Application(), Configuration.Provider {

    @Inject lateinit var workerFactory: HiltWorkerFactory

    @Inject lateinit var appPrefsStore: DataStore<AppPreferences>

    @Inject lateinit var appLockManager: AppLockManager

    @Inject @ApplicationScope lateinit var applicationScope: CoroutineScope

    val startup = StartupGate()

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(workerFactory).build()

    override fun onCreate() {
        super.onCreate()

        CrashHandler.install(this)
        AppContextHolder.init(this)

        appLockManager.init()
        applicationScope.launch {
            startup.initialize(load = { appPrefsStore.data.first() }) { prefs ->
                AppCompatDelegate.setDefaultNightMode(prefs.themeMode)

                // Below API 33 the chosen application locale is not persisted by the framework.
                if (
                    Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU &&
                        prefs.languageTag.isNotEmpty()
                ) {
                    AppCompatDelegate.setApplicationLocales(
                        LocaleListCompat.forLanguageTags(prefs.languageTag),
                    )
                }

                AppNotificationManager.createNotificationChannel(
                    LocalizedContext.of(applicationContext),
                )
                appLockManager.applyInitialPreferences(prefs)
            }
        }
    }
}
