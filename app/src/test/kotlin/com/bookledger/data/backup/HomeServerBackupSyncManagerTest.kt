package com.bookledger.data.backup

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.bookledger.data.local.db.BookLedgerDatabase
import com.bookledger.data.local.db.entity.BookEntity
import com.bookledger.data.remote.homeserver.HomeServerClient
import com.bookledger.domain.model.HomeServerConfig
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HomeServerBackupSyncManagerTest {

    private lateinit var database: BookLedgerDatabase
    private lateinit var backupManager: BackupManager
    private val config = HomeServerConfig(
        enabled = true,
        baseUrl = "https://bookledger.tail11f7a2.ts.net",
        apiToken = "secret-token"
    )

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, BookLedgerDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        backupManager = BackupManager(database = database, appVersion = "1.0.0")
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun skipsAutoBackupWhenDatabaseHasZeroBooks() = runTest {
        var uploadCalls = 0
        val engine = MockEngine {
            uploadCalls++
            respond("{}", HttpStatusCode.Created)
        }
        val syncManager = HomeServerBackupSyncManager(
            backupManager = backupManager,
            homeServerClient = HomeServerClient(
                httpClient = HttpClient(engine),
                visionHttpClient = HttpClient(engine),
                configProvider = { config }
            )
        )

        val result = syncManager.backupNow(mode = "auto")
        assertTrue(result.isSuccess)
        assertEquals(HomeServerBackupOutcome.SkippedEmpty, result.getOrNull())
        assertEquals(0, uploadCalls)
    }

    @Test
    fun uploadsBackupWhenBooksExistAndRestoresLatest() = runTest {
        database.bookDao().insert(
            BookEntity(
                uuid = "book-uuid-1",
                isbn13 = "9788966260959",
                title = "클린 코드",
                author = "로버트 C. 마틴",
                categoryL1 = "기술과학",
                totalPages = 584,
                source = "NATIONAL_LIBRARY",
                createdAt = 1_000L,
                updatedAt = 1_000L
            )
        )
        val exportedJson = backupManager.exportToJson()

        val engine = MockEngine { req ->
            if (req.url.encodedPath.endsWith("/api/backups")) {
                respond(
                    content = """{"filename":"bookledger_backup_20261225_220000.json","sourceMode":"manual","schemaVersion":1,"appVersion":"1.0.0","bookCount":1,"sizeBytes":512,"sha256":"abc","createdAt":1000}""",
                    status = HttpStatusCode.Created,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                )
            } else {
                respond(
                    content = exportedJson,
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                )
            }
        }
        val syncManager = HomeServerBackupSyncManager(
            backupManager = backupManager,
            homeServerClient = HomeServerClient(
                httpClient = HttpClient(engine),
                visionHttpClient = HttpClient(engine),
                configProvider = { config }
            )
        )

        val uploadResult = syncManager.backupNow(mode = "manual")
        assertTrue(uploadResult.isSuccess)
        val outcome = uploadResult.getOrThrow() as HomeServerBackupOutcome.Uploaded
        assertEquals(1, outcome.snapshot.bookCount)

        // Wipe local DB then restore from server
        database.backupDao().clearBooks()
        assertEquals(0, database.backupDao().getAllBooks().size)

        val restoreResult = syncManager.restoreLatest()
        assertTrue(restoreResult.isSuccess)
        assertEquals(1, restoreResult.getOrThrow().books)
        assertEquals("클린 코드", database.backupDao().getAllBooks().single().title)
    }
}
