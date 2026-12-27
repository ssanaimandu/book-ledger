package com.bookledger.di

import android.content.Context
import com.bookledger.BuildConfig
import com.bookledger.data.backup.BackupManager
import com.bookledger.data.backup.HomeServerBackupSyncManager
import com.bookledger.data.local.db.BookLedgerDatabase
import com.bookledger.data.local.file.CoverImageManager
import com.bookledger.data.local.prefs.UserPreferencesRepository
import com.bookledger.data.notification.DueDateAlarmScheduler
import com.bookledger.data.remote.CoverEnrichingBookLookupDataSource
import com.bookledger.data.remote.HttpClientFactory
import com.bookledger.data.remote.cover.CoverResolver
import com.bookledger.data.remote.cover.IsbnCoverResolver
import com.bookledger.data.remote.homeserver.HomeServerCircuitBreaker
import com.bookledger.data.remote.homeserver.HomeServerClient
import com.bookledger.data.remote.homeserver.HomeServerFirstBookLookupDataSource
import com.bookledger.data.remote.nl.NationalLibraryBookLookupDataSource
import com.bookledger.data.remote.update.AppUpdateChecker
import com.bookledger.data.repository.BookRepository
import com.bookledger.data.repository.StatsRepository
import com.bookledger.domain.logic.LogicalDateProvider
import com.bookledger.domain.lookup.BookLookupDataSource
import com.bookledger.domain.lookup.OnDeviceCoverOcr
import com.bookledger.domain.model.BookMetadata
import com.bookledger.ui.scanner.MlKitKoreanCoverOcr
import kotlinx.coroutines.flow.MutableStateFlow

interface AppContainer {
    val database: BookLedgerDatabase
    val userPreferences: UserPreferencesRepository
    val logicalDateProvider: LogicalDateProvider
    val coverImageManager: CoverImageManager
    val coverResolver: CoverResolver
    val homeServerCircuitBreaker: HomeServerCircuitBreaker
    val homeServerClient: HomeServerClient
    val bookLookupDataSource: BookLookupDataSource
    val onDeviceCoverOcr: OnDeviceCoverOcr
    val pendingBookPrefill: MutableStateFlow<BookMetadata?>
    val bookRepository: BookRepository
    val statsRepository: StatsRepository
    val backupManager: BackupManager
    val homeServerBackupSyncManager: HomeServerBackupSyncManager
    val dueDateAlarmScheduler: DueDateAlarmScheduler
    val appUpdateChecker: AppUpdateChecker
    suspend fun syncFamilyShelfSafely()
}

class DefaultAppContainer(context: Context) : AppContainer {
    private val appContext = context.applicationContext

    override val database: BookLedgerDatabase by lazy {
        BookLedgerDatabase.build(appContext)
    }

    override val userPreferences: UserPreferencesRepository by lazy {
        UserPreferencesRepository(appContext)
    }

    override val logicalDateProvider: LogicalDateProvider by lazy {
        LogicalDateProvider()
    }

    override val coverImageManager: CoverImageManager by lazy {
        CoverImageManager(appContext)
    }

    private val httpClient by lazy {
        HttpClientFactory.create()
    }

    private val homeServerHttpClient by lazy {
        HttpClientFactory.createHomeServerClient()
    }

    private val homeServerVisionHttpClient by lazy {
        HttpClientFactory.createHomeServerVisionClient()
    }

    override val homeServerCircuitBreaker: HomeServerCircuitBreaker by lazy {
        HomeServerCircuitBreaker()
    }

    override val homeServerClient: HomeServerClient by lazy {
        HomeServerClient(
            httpClient = homeServerHttpClient,
            visionHttpClient = homeServerVisionHttpClient,
            configProvider = { userPreferences.getHomeServerConfig() }
        )
    }

    override val coverResolver: CoverResolver by lazy {
        IsbnCoverResolver(httpClient = httpClient)
    }

    override val bookLookupDataSource: BookLookupDataSource by lazy {
        val nationalLibrary = NationalLibraryBookLookupDataSource(
            httpClient = httpClient,
            apiKeyProvider = { userPreferences.getApiKeys().nlApiKey }
        )
        val directLookup = CoverEnrichingBookLookupDataSource(
            primary = nationalLibrary,
            coverResolver = coverResolver
        )
        HomeServerFirstBookLookupDataSource(
            homeServerClient = homeServerClient,
            fallback = directLookup,
            circuitBreaker = homeServerCircuitBreaker,
            configProvider = { userPreferences.getHomeServerConfig() }
        )
    }

    override val onDeviceCoverOcr: OnDeviceCoverOcr by lazy {
        MlKitKoreanCoverOcr()
    }

    override val pendingBookPrefill: MutableStateFlow<BookMetadata?> = MutableStateFlow(null)

    override val bookRepository: BookRepository by lazy {
        BookRepository(
            database = database,
            coverImageManager = coverImageManager
        )
    }

    override val statsRepository: StatsRepository by lazy {
        StatsRepository(database = database)
    }

    override val backupManager: BackupManager by lazy {
        BackupManager(
            database = database,
            appVersion = BuildConfig.VERSION_NAME,
            coverImageManager = coverImageManager
        )
    }

    override val homeServerBackupSyncManager: HomeServerBackupSyncManager by lazy {
        HomeServerBackupSyncManager(
            backupManager = backupManager,
            homeServerClient = homeServerClient,
            userPreferences = userPreferences,
            coverImageManager = coverImageManager
        )
    }

    override val dueDateAlarmScheduler: DueDateAlarmScheduler by lazy {
        DueDateAlarmScheduler(appContext)
    }

    override val appUpdateChecker: AppUpdateChecker by lazy {
        AppUpdateChecker(httpClient = httpClient)
    }

    override suspend fun syncFamilyShelfSafely() {
        runCatching {
            val cfg = userPreferences.getHomeServerConfig()
            if (!cfg.isConfigured || !homeServerCircuitBreaker.allowRequest()) return
            val isbns = bookRepository.findAllIsbn13()
            val result = homeServerClient.syncFamilyShelf(isbns)
            if (result.isSuccess) {
                homeServerCircuitBreaker.recordSuccess()
            } else {
                result.exceptionOrNull()?.let(homeServerCircuitBreaker::recordThrowable)
            }
        }
    }
}
