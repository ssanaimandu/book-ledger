package com.bookledger.data.backup

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.bookledger.data.local.db.BookLedgerDatabase
import com.bookledger.data.local.db.entity.BookEntity
import com.bookledger.data.local.file.CoverImageManager
import com.bookledger.data.local.prefs.UserPreferencesRepository
import com.bookledger.data.remote.homeserver.HomeServerClient
import com.bookledger.domain.model.ApiKeysConfig
import com.bookledger.domain.model.HomeServerConfig
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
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

    @Test
    fun encryptedBackupIncludesCoversAndWrongPassphraseKeepsLocalData() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val coverManager = CoverImageManager(context)
        coverManager.clearAllCovers()
        val coverBytes = byteArrayOf(10, 20, 30, 40, 50)
        val coverRelPath = coverManager.writeCoverFile("book-enc-1.webp", coverBytes)!!

        database.bookDao().insert(
            BookEntity(
                uuid = "book-enc-1",
                isbn13 = "9788966260959",
                title = "암호화 테스트 책",
                author = "저자",
                categoryL1 = "기술과학",
                totalPages = 300,
                coverLocalPath = coverRelPath,
                source = "NATIONAL_LIBRARY",
                createdAt = 1_000L,
                updatedAt = 1_000L
            )
        )

        var storedArchive: ByteArray? = null
        val engine = MockEngine { req ->
            if (req.url.encodedPath.endsWith("/api/backups")) {
                val uploaded = req.body.toByteArray()
                storedArchive = uploaded
                assertEquals("1", req.headers["X-BookLedger-Book-Count"])
                respond(
                    content = """{"filename":"bookledger_backup_20261225_221500.blbak","sourceMode":"manual","schemaVersion":1,"appVersion":"1.0.0","bookCount":1,"sizeBytes":${uploaded.size},"sha256":"abc","createdAt":1000}""",
                    status = HttpStatusCode.Created,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                )
            } else {
                respond(
                    content = storedArchive!!,
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.OctetStream.toString())
                )
            }
        }

        val syncManager = HomeServerBackupSyncManager(
            backupManager = backupManager,
            homeServerClient = HomeServerClient(
                httpClient = HttpClient(engine),
                visionHttpClient = HttpClient(engine),
                configProvider = { config }
            ),
            coverImageManager = coverManager
        )

        val up = syncManager.backupEncryptedNow(passphrase = "my-secret-pass")
        assertTrue("upload failed: ${up.exceptionOrNull()}", up.isSuccess)
        assertTrue(EncryptedBackupArchive.isEncryptedBackup(storedArchive!!))

        // Wipe local DB and covers
        database.backupDao().clearBooks()
        coverManager.clearAllCovers()

        // Wrong passphrase must fail and leave DB empty (not corrupted)
        val badRestore = syncManager.restoreLatestEncrypted("wrong-pass")
        assertTrue(badRestore.isFailure)
        assertEquals(0, database.backupDao().getAllBooks().size)

        // Correct passphrase restores DB + cover path + cover file bytes
        val goodRestore = syncManager.restoreLatestEncrypted("my-secret-pass")
        assertTrue(goodRestore.isSuccess)
        val summary = goodRestore.getOrThrow()
        assertTrue(summary.wasEncrypted)
        assertEquals(1, summary.counts.books)
        assertEquals(1, summary.restoredCovers)
        val restoredBook = database.backupDao().getAllBooks().single()
        assertEquals("암호화 테스트 책", restoredBook.title)
        assertEquals(coverRelPath, restoredBook.coverLocalPath)
        val restoredCoverFile = coverManager.resolveCoverFile(coverRelPath)!!
        assertArrayEquals(coverBytes, restoredCoverFile.readBytes())
    }

    @Test
    fun encryptedBackupExcludesGeminiAndOpenRouterKeysFromSettingsSnapshot() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = UserPreferencesRepository(context)
        prefs.saveApiKeys(ApiKeysConfig(nlApiKey = "nl-only-key"))

        database.bookDao().insert(
            BookEntity(
                uuid = "book-settings-1",
                isbn13 = "9788966260959",
                title = "설정 백업 테스트",
                author = "저자",
                categoryL1 = "기술과학",
                totalPages = 100,
                source = "NATIONAL_LIBRARY",
                createdAt = 1_000L,
                updatedAt = 1_000L
            )
        )

        var storedArchive: ByteArray? = null
        val engine = MockEngine { req ->
            val bytes = req.body.toByteArray()
            storedArchive = bytes
            respond(
                content = """{"filename":"bookledger_backup_20261226_100000.blbak","sourceMode":"manual","schemaVersion":2,"appVersion":"1.2.0","bookCount":1,"sizeBytes":${bytes.size},"sha256":"abc","createdAt":1000}""",
                status = HttpStatusCode.Created,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
            )
        }

        val syncManager = HomeServerBackupSyncManager(
            backupManager = backupManager,
            homeServerClient = HomeServerClient(
                httpClient = HttpClient(engine),
                visionHttpClient = HttpClient(engine),
                configProvider = { config }
            ),
            userPreferences = prefs
        )

        val up = syncManager.backupEncryptedNow(passphrase = "my-secret-pass")
        assertTrue(up.isSuccess)
        val unpacked = EncryptedBackupArchive.decryptAndUnpack(storedArchive!!, "my-secret-pass").getOrThrow()
        assertEquals("nl-only-key", unpacked.settings?.nlApiKey)
        assertEquals("", unpacked.settings?.geminiApiKey)
        assertEquals("", unpacked.settings?.openRouterApiKey)
        assertTrue(unpacked.settings?.engineOrder.isNullOrEmpty())
        assertTrue(unpacked.settings?.geminiModels.isNullOrEmpty())
        assertTrue(unpacked.settings?.openRouterModels.isNullOrEmpty())
    }

    @Test
    fun offlineEncryptedPackageAndBytesRestoreRequireNoNetworkCalls() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val coverManager = CoverImageManager(context)
        coverManager.clearAllCovers()
        val coverBytes = byteArrayOf(1, 3, 5, 7, 9)
        val coverRelPath = coverManager.writeCoverFile("offline-cover.webp", coverBytes)!!

        database.bookDao().insert(
            BookEntity(
                uuid = "book-offline-1",
                isbn13 = "9788966260959",
                title = "로컬 암호화 백업 책",
                author = "저자",
                categoryL1 = "기술과학",
                totalPages = 240,
                coverLocalPath = coverRelPath,
                source = "MANUAL",
                createdAt = 1_000L,
                updatedAt = 1_000L
            )
        )

        var networkCalls = 0
        val engine = MockEngine {
            networkCalls++
            respond("{}", HttpStatusCode.InternalServerError)
        }
        val syncManager = HomeServerBackupSyncManager(
            backupManager = backupManager,
            homeServerClient = HomeServerClient(
                httpClient = HttpClient(engine),
                visionHttpClient = HttpClient(engine),
                configProvider = { HomeServerConfig(enabled = false) }
            ),
            coverImageManager = coverManager
        )

        val pkg = syncManager.createEncryptedBackupPackage(passphrase = "offline-pass-123").getOrThrow()
        assertEquals(0, networkCalls)
        assertEquals(1, pkg.bookCount)
        assertTrue(pkg.filename.endsWith(".blbak"))
        assertTrue(EncryptedBackupArchive.isEncryptedBackup(pkg.bytes))

        // Clear local DB and covers
        database.backupDao().clearBooks()
        coverManager.clearAllCovers()

        // Wrong passphrase keeps DB untouched
        val failed = syncManager.restoreEncryptedBytes(pkg.bytes, "wrong-pass")
        assertTrue(failed.isFailure)
        assertEquals(0, database.backupDao().getAllBooks().size)

        // Correct passphrase restores offline without any network call
        val restored = syncManager.restoreEncryptedBytes(pkg.bytes, "offline-pass-123").getOrThrow()
        assertEquals(0, networkCalls)
        assertTrue(restored.wasEncrypted)
        assertEquals(1, restored.counts.books)
        assertEquals(1, restored.restoredCovers)
        assertEquals("로컬 암호화 백업 책", database.backupDao().getAllBooks().single().title)
        assertArrayEquals(coverBytes, coverManager.resolveCoverFile(coverRelPath)!!.readBytes())
    }
}
