package com.bookledger.data.repository

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.bookledger.data.backup.BackupManager
import com.bookledger.data.local.db.BookLedgerDatabase
import com.bookledger.data.local.prefs.UserPreferencesRepository
import com.bookledger.domain.logic.LogicalDateProvider
import com.bookledger.domain.lookup.BookLookupDataSource
import com.bookledger.domain.model.BookMetadata
import com.bookledger.domain.model.BookRatingHelper
import com.bookledger.domain.model.BookSource
import com.bookledger.domain.model.SessionStatus
import com.bookledger.ui.editor.BookEditorViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BookRatingAndDefaultPagesTest {

    private val testDispatcher = UnconfinedTestDispatcher()
    private lateinit var context: Context
    private lateinit var database: BookLedgerDatabase
    private lateinit var repository: BookRepository
    private lateinit var backupManager: BackupManager
    private lateinit var prefs: UserPreferencesRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, BookLedgerDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = BookRepository(database = database)
        backupManager = BackupManager(database = database, appVersion = "1.5.3")
        prefs = UserPreferencesRepository(context)
    }

    @After
    fun tearDown() {
        database.close()
        Dispatchers.resetMain()
    }

    @Test
    fun ratingHelperSnapsToHalfStarsFromZeroToFive() {
        assertEquals(0f, BookRatingHelper.normalize(-1f), 0.001f)
        assertEquals(0.5f, BookRatingHelper.normalize(0.4f), 0.001f)
        assertEquals(3.5f, BookRatingHelper.normalize(3.6f), 0.001f)
        assertEquals(5f, BookRatingHelper.normalize(6.2f), 0.001f)

        assertEquals(0f, BookRatingHelper.ratingFromFraction(0f), 0.001f)
        assertEquals(0f, BookRatingHelper.ratingFromFraction(0.03f), 0.001f)
        assertEquals(0.5f, BookRatingHelper.ratingFromFraction(0.08f), 0.001f)
        assertEquals(2.5f, BookRatingHelper.ratingFromFraction(0.48f), 0.001f)
        assertEquals(5f, BookRatingHelper.ratingFromFraction(1.0f), 0.001f)
        assertEquals("4.5", BookRatingHelper.format(4.5f))
        assertEquals("0.0", BookRatingHelper.format(0f))
    }

    @Test
    fun ratingPersistsUpdatesAndRoundTripsInBackup() = runTest {
        val bookId = repository.createBookWithInitialSession(
            isbn13 = null,
            title = "별점 테스트 책",
            subtitle = null,
            author = "작가",
            publisher = null,
            pubYear = null,
            rawCategory = null,
            categoryL1 = "문학",
            categoryL2 = null,
            totalPages = 999,
            coverUrl = null,
            source = BookSource.MANUAL,
            initialStatus = SessionStatus.DONE,
            links = emptyList(),
            rating = 3.5f
        )
        assertEquals(3.5f, repository.findBook(bookId)!!.rating, 0.001f)

        repository.updateRating(bookId, 4.5f)
        assertEquals(4.5f, repository.findBook(bookId)!!.rating, 0.001f)

        val exported = backupManager.exportToJson()
        database.bookDao().deleteById(bookId)

        val restore = backupManager.restoreFromJson(exported)
        assertTrue(restore.isSuccess)
        assertEquals(4.5f, repository.findBook(bookId)!!.rating, 0.001f)
    }

    @Test
    fun migration4To5AddsRatingColumnWithZeroDefault() {
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(null)
                .callback(object : SupportSQLiteOpenHelper.Callback(4) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE books (
                                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                uuid TEXT NOT NULL,
                                title TEXT NOT NULL,
                                author TEXT NOT NULL,
                                ownership_type TEXT NOT NULL DEFAULT 'OWNED_PAPER',
                                lent_to TEXT,
                                shelf_name TEXT,
                                source TEXT NOT NULL,
                                created_at INTEGER NOT NULL,
                                updated_at INTEGER NOT NULL
                            )
                            """.trimIndent()
                        )
                        db.execSQL(
                            "INSERT INTO books (uuid, title, author, source, created_at, updated_at) VALUES ('u-r1', '기존 책', '저자', 'MANUAL', 1000, 1000)"
                        )
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        val db = helper.writableDatabase
        BookLedgerDatabase.MIGRATION_4_5.migrate(db)

        db.query("SELECT rating FROM books WHERE uuid = 'u-r1'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(0.0f, cursor.getFloat(0), 0.001f)
        }
        helper.close()
    }

    @Test
    fun editorDefaultsMissingTotalPagesTo999AndAllowsManualOverride() = runTest {
        val dummyLookup = object : BookLookupDataSource {
            override suspend fun findByIsbn(isbn13: String): Result<BookMetadata?> = Result.success(null)
        }
        val prefill = MutableStateFlow<BookMetadata?>(
            BookMetadata(
                isbn13 = null,
                title = "페이지 미상 책",
                author = "작가",
                totalPages = 0,
                source = BookSource.NATIONAL_LIBRARY
            )
        )
        val vm = BookEditorViewModel(
            bookRepository = repository,
            bookLookupDataSource = dummyLookup,
            userPreferences = prefs,
            logicalDateProvider = LogicalDateProvider(),
            editingBookId = null,
            prefillIsbn = null,
            pendingBookPrefill = prefill
        )

        // Missing totalPages (0) automatically defaults to 999
        assertEquals("999", vm.uiState.value.totalPages)

        // User can manually override totalPages and set rating
        vm.onFieldChange { it.copy(totalPages = "320", rating = 4.5f) }
        assertEquals("320", vm.uiState.value.totalPages)
        assertEquals(4.5f, vm.uiState.value.rating, 0.001f)
    }

    @Test
    fun libraryLoanExpiredDetectsPastDueDateOnlyForLibraryBooks() {
        val today = java.time.LocalDate.of(2026, 12, 30)
        val expiredLibrary = com.bookledger.domain.model.Book(
            uuid = "b1", isbn13 = null, title = "도서관 책", author = "저자",
            ownershipType = com.bookledger.domain.model.OwnershipType.LIBRARY,
            dueDate = "2026-12-29"
        )
        val activeLibrary = expiredLibrary.copy(dueDate = "2026-12-30")
        val ownedPaperWithDue = expiredLibrary.copy(
            ownershipType = com.bookledger.domain.model.OwnershipType.OWNED_PAPER
        )

        assertTrue(expiredLibrary.isLibraryLoanExpired(today))
        org.junit.Assert.assertFalse(activeLibrary.isLibraryLoanExpired(today))
        org.junit.Assert.assertFalse(ownedPaperWithDue.isLibraryLoanExpired(today))
    }
}
