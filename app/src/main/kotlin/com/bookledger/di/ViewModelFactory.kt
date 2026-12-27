package com.bookledger.di

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.bookledger.ui.detail.BookDetailViewModel
import com.bookledger.ui.editor.BookEditorViewModel
import com.bookledger.ui.home.HomeViewModel
import com.bookledger.ui.scanner.ScannerViewModel
import com.bookledger.ui.settings.SettingsViewModel
import com.bookledger.ui.stats.StatsViewModel

class BookLedgerViewModelFactory(
    private val container: AppContainer,
    private val bookId: Long? = null,
    private val prefillIsbn: String? = null
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = when {
        modelClass.isAssignableFrom(HomeViewModel::class.java) -> HomeViewModel(
            bookRepository = container.bookRepository,
            userPreferences = container.userPreferences,
            logicalDateProvider = container.logicalDateProvider,
            onShelfChanged = { container.syncFamilyShelfSafely() }
        ) as T

        modelClass.isAssignableFrom(ScannerViewModel::class.java) -> ScannerViewModel(
            bookRepository = container.bookRepository,
            bookLookupDataSource = container.bookLookupDataSource,
            onDeviceCoverOcr = container.onDeviceCoverOcr,
            pendingBookPrefill = container.pendingBookPrefill,
            homeServerCoverPipeline = { jpegBytes ->
                val cfg = container.userPreferences.getHomeServerConfig()
                if (!cfg.isConfigured || !container.homeServerCircuitBreaker.allowRequest()) {
                    null
                } else {
                    val result = container.homeServerClient.recognizeCoverOneStop(jpegBytes)
                    if (result.isSuccess) {
                        container.homeServerCircuitBreaker.recordSuccess()
                        result
                    } else {
                        container.homeServerCircuitBreaker.recordThrowable(result.exceptionOrNull()!!)
                        result
                    }
                }
            },
            familyOwnerLookup = { isbn13 ->
                val cfg = container.userPreferences.getHomeServerConfig()
                if (!cfg.isConfigured || !container.homeServerCircuitBreaker.allowRequest()) {
                    emptyList()
                } else {
                    val result = container.homeServerClient.lookupFamilyOwners(isbn13)
                    if (result.isSuccess) {
                        container.homeServerCircuitBreaker.recordSuccess()
                        result.getOrDefault(emptyList())
                    } else {
                        result.exceptionOrNull()?.let(container.homeServerCircuitBreaker::recordThrowable)
                        emptyList()
                    }
                }
            }
        ) as T

        modelClass.isAssignableFrom(BookEditorViewModel::class.java) -> BookEditorViewModel(
            bookRepository = container.bookRepository,
            bookLookupDataSource = container.bookLookupDataSource,
            coverResolver = container.coverResolver,
            userPreferences = container.userPreferences,
            logicalDateProvider = container.logicalDateProvider,
            editingBookId = bookId,
            prefillIsbn = prefillIsbn,
            pendingBookPrefill = container.pendingBookPrefill,
            dueDateAlarmScheduler = container.dueDateAlarmScheduler,
            onShelfChanged = { container.syncFamilyShelfSafely() }
        ) as T

        modelClass.isAssignableFrom(BookDetailViewModel::class.java) -> BookDetailViewModel(
            bookId = requireNotNull(bookId) { "bookId is required for BookDetailViewModel" },
            bookRepository = container.bookRepository,
            userPreferences = container.userPreferences,
            logicalDateProvider = container.logicalDateProvider,
            coverImageManager = container.coverImageManager,
            dueDateAlarmScheduler = container.dueDateAlarmScheduler,
            onShelfChanged = { container.syncFamilyShelfSafely() }
        ) as T

        modelClass.isAssignableFrom(StatsViewModel::class.java) -> StatsViewModel(
            statsRepository = container.statsRepository,
            userPreferences = container.userPreferences,
            logicalDateProvider = container.logicalDateProvider,
            homeServerClient = container.homeServerClient,
            bookRepository = container.bookRepository
        ) as T

        modelClass.isAssignableFrom(SettingsViewModel::class.java) -> SettingsViewModel(
            userPreferences = container.userPreferences,
            bookLookupDataSource = container.bookLookupDataSource,
            homeServerClient = container.homeServerClient,
            homeServerCircuitBreaker = container.homeServerCircuitBreaker,
            homeServerBackupSyncManager = container.homeServerBackupSyncManager,
            bookRepository = container.bookRepository,
            dueDateAlarmScheduler = container.dueDateAlarmScheduler,
            appUpdateChecker = container.appUpdateChecker,
            onShelfChanged = { container.syncFamilyShelfSafely() }
        ) as T

        else -> throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
    }
}
