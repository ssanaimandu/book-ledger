package com.bookledger.ui.settings

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.bookledger.data.backup.BackupDestination
import com.bookledger.data.backup.BackupManager
import com.bookledger.data.backup.HomeServerBackupSyncManager
import com.bookledger.data.local.db.BookLedgerDatabase
import com.bookledger.data.local.db.entity.BookEntity
import com.bookledger.data.local.prefs.UserPreferencesRepository
import com.bookledger.data.remote.homeserver.HomeServerClient
import com.bookledger.domain.lookup.BookLookupDataSource
import com.bookledger.domain.model.BookMetadata
import com.bookledger.domain.model.HomeServerConfig
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SettingsViewModelBackupTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var context: Context
    private lateinit var database: BookLedgerDatabase
    private lateinit var prefs: UserPreferencesRepository
    private lateinit var syncManager: HomeServerBackupSyncManager

    private val dummyLookup = object : BookLookupDataSource {
        override suspend fun findByIsbn(isbn13: String): Result<BookMetadata?> = Result.success(null)
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, BookLedgerDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        prefs = UserPreferencesRepository(context)
        val engine = MockEngine { respond("{}", HttpStatusCode.OK) }
        val hsClient = HomeServerClient(
            httpClient = HttpClient(engine),
            visionHttpClient = HttpClient(engine),
            configProvider = { prefs.getHomeServerConfig() }
        )
        syncManager = HomeServerBackupSyncManager(
            backupManager = BackupManager(database = database, appVersion = "1.4.1"),
            homeServerClient = hsClient,
            userPreferences = prefs
        )
    }

    @After
    fun tearDown() {
        database.close()
        Dispatchers.resetMain()
    }

    @Test
    fun destinationOrderMatchesServerAndLocalUsers() = runTest(testDispatcher) {
        prefs.saveHomeServerConfig(HomeServerConfig(enabled = false, baseUrl = "", apiToken = ""))
        val vm = SettingsViewModel(
            userPreferences = prefs,
            bookLookupDataSource = dummyLookup,
            homeServerBackupSyncManager = syncManager
        )
        advanceUntilIdle()

        assertEquals(
            listOf(BackupDestination.LOCAL, BackupDestination.CLOUD),
            vm.uiState.value.availableBackupDestinations
        )

        prefs.saveHomeServerConfig(
            HomeServerConfig(
                enabled = true,
                baseUrl = "https://bookledger.example.com",
                apiToken = "valid-token"
            )
        )
        advanceUntilIdle()

        assertEquals(
            listOf(BackupDestination.SERVER, BackupDestination.LOCAL, BackupDestination.CLOUD),
            vm.uiState.value.availableBackupDestinations
        )
    }

    @Test
    fun localBackupAndCloudRestoreFlowsEmitExpectedEffectsAndRestoreData() = runTest(testDispatcher) {
        database.bookDao().insert(
            BookEntity(
                uuid = "vm-book-1",
                isbn13 = "9788966260959",
                title = "클라우드 백업 테스트 도서",
                author = "작가",
                categoryL1 = "문학",
                totalPages = 320,
                source = "MANUAL",
                createdAt = 1_000L,
                updatedAt = 1_000L
            )
        )

        val vm = SettingsViewModel(
            userPreferences = prefs,
            bookLookupDataSource = dummyLookup,
            homeServerBackupSyncManager = syncManager
        )
        advanceUntilIdle()

        // 1. Choose LOCAL for backup -> passphrase dialog opens -> confirm emits LaunchCreateBackupDocument
        vm.requestBackupDestinationPicker()
        assertEquals(BackupActionType.BACKUP, vm.uiState.value.backupDestinationPickerAction)

        vm.selectBackupDestination(BackupDestination.LOCAL)
        assertNull(vm.uiState.value.backupDestinationPickerAction)
        assertEquals(BackupDestination.LOCAL, vm.uiState.value.activeBackupDestination)
        assertTrue(vm.uiState.value.showHomeServerBackupDialog)

        vm.confirmEncryptedBackup("test-pass-1234")
        advanceUntilIdle()

        val createEffect = vm.effects.first()
        assertTrue(createEffect is SettingsUiEffect.LaunchCreateBackupDocument)
        val launchCreate = createEffect as SettingsUiEffect.LaunchCreateBackupDocument
        assertEquals(BackupDestination.LOCAL, launchCreate.destination)
        assertTrue(launchCreate.suggestedFilename.endsWith(".blbak"))

        val exported = vm.consumePendingBackupExport()
        assertNotNull(exported)
        assertNull(vm.consumePendingBackupExport()) // consumed once

        // 2. Wipe DB then choose CLOUD for restore -> emits LaunchOpenBackupDocument -> restore completes
        database.backupDao().clearBooks()
        assertEquals(0, database.backupDao().getAllBooks().size)

        vm.requestRestoreDestinationPicker()
        vm.selectBackupDestination(BackupDestination.CLOUD)
        advanceUntilIdle()

        val openEffect = vm.effects.first()
        assertEquals(SettingsUiEffect.LaunchOpenBackupDocument(BackupDestination.CLOUD), openEffect)

        vm.onRestoreDocumentLoaded(
            destination = BackupDestination.CLOUD,
            filename = exported!!.pkg.filename,
            bytes = exported.pkg.bytes
        )
        assertNotNull(vm.uiState.value.pendingDocumentRestore)

        vm.confirmDocumentRestore("test-pass-1234")
        advanceUntilIdle()

        assertNull(vm.uiState.value.pendingDocumentRestore)
        assertEquals(1, database.backupDao().getAllBooks().size)
        assertEquals("클라우드 백업 테스트 도서", database.backupDao().getAllBooks().single().title)
        val snackbar = vm.effects.first() as SettingsUiEffect.ShowSnackbar
        assertTrue(snackbar.message.contains("클라우드 드라이브 복원 완료"))
    }
}
