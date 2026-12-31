package dev.yashgarg.qbit.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.room.Room
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.yashgarg.qbit.data.AppDatabase
import dev.yashgarg.qbit.data.MIGRATION_1_2
import dev.yashgarg.qbit.data.MIGRATION_3_4
import dev.yashgarg.qbit.data.MIGRATION_4_5
import dev.yashgarg.qbit.data.MIGRATION_5_6
import dev.yashgarg.qbit.data.MIGRATION_6_7
import dev.yashgarg.qbit.data.MIGRATION_7_8
import dev.yashgarg.qbit.data.MIGRATION_8_9
import dev.yashgarg.qbit.data.QbitRepository
import dev.yashgarg.qbit.data.RssRepository
import dev.yashgarg.qbit.data.SearchRepository
import dev.yashgarg.qbit.data.manager.ClientManager
import dev.yashgarg.qbit.data.manager.ClientManagerImpl
import dev.yashgarg.qbit.data.models.AppPreferences
import dev.yashgarg.qbit.data.preferences.AppPreferencesSerializer
import javax.inject.Qualifier
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.SupervisorJob

@Module
@InstallIn(SingletonComponent::class)
class AppModule {

    @Singleton
    @Provides
    fun provideRoomDb(@ApplicationContext context: Context) =
        Room.databaseBuilder(context, AppDatabase::class.java, AppDatabase.DB_NAME)
            .addMigrations(
                MIGRATION_1_2,
                MIGRATION_3_4,
                MIGRATION_4_5,
                MIGRATION_5_6,
                MIGRATION_6_7,
                MIGRATION_7_8,
                MIGRATION_8_9,
            )
            .build()

    @Singleton @Provides fun provideConfigDao(db: AppDatabase) = db.configDao()

    @ApplicationScope @Provides fun provideCoroutineScope() = MainScope()

    @Provides
    fun provideClientManager(clientManager: ClientManagerImpl): ClientManager = clientManager

    @Provides
    fun provideQbitRepository(clientManager: ClientManager) = QbitRepository(clientManager)

    @Provides fun provideSearchRepository(repository: QbitRepository): SearchRepository = repository

    @Provides fun provideRssRepository(repository: QbitRepository): RssRepository = repository

    @Singleton
    @Provides
    fun provideAppPreferencesDataStore(
        @ApplicationContext appContext: Context,
    ): DataStore<AppPreferences> {
        return DataStoreFactory.create(
            serializer = AppPreferencesSerializer,
            corruptionHandler = ReplaceFileCorruptionHandler(produceNewData = { AppPreferences() }),
            scope = CoroutineScope(Dispatchers.IO + SupervisorJob()),
            produceFile = {
                appContext.preferencesDataStoreFile(AppPreferencesSerializer.APP_PREFS_NAME)
            },
        )
    }
}

@Qualifier @Retention(AnnotationRetention.BINARY) annotation class ApplicationScope
