package com.bookledger.data.local.db

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.bookledger.data.backup.BackupManager
import com.bookledger.data.repository.BookRepository
import com.bookledger.domain.model.BookLink
import com.bookledger.domain.model.BookNotePhotoHelper
import com.bookledger.domain.model.BookSource
import com.bookledger.domain.model.BookTagHelper
import com.bookledger.domain.model.SessionStatus
import kotlinx.coroutines.flow.first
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
class MigrationAndNotesTagsTest {

    private lateinit var database: BookLedgerDatabase
    private lateinit var repository: BookRepository
    private lateinit var backupManager: BackupManager

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, BookLedgerDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = BookRepository(database = database)
        backupManager = BackupManager(database = database, appVersion = "1.2.0-rc.1")
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun tagHelperNormalizesAndDeduplicates() {
        assertEquals(listOf("소장", "도서관", "북클럽"), BookTagHelper.decode("#소장, 도서관,소장, #북클럽"))
        assertEquals("소장,도서관", BookTagHelper.encode(listOf("#소장", "도서관", "소장", "  ")))
    }

    @Test
    fun notesTagsDueDateAndDuplicateWishInfoPersistAndRoundTripInBackup() = runTest {
        val bookId = repository.createBookWithInitialSession(
            isbn13 = "9788966260959",
            title = "클린 코드",
            subtitle = null,
            author = "로버트 C. 마틴",
            publisher = "인사이트",
            pubYear = 2013,
            rawCategory = null,
            categoryL1 = "기술과학",
            categoryL2 = null,
            totalPages = 584,
            coverUrl = null,
            source = BookSource.NATIONAL_LIBRARY,
            initialStatus = SessionStatus.WISH,
            links = listOf(BookLink(uuid = "lnk-1", bookId = 0L, label = "교보", url = "https://product.kyobobook.co.kr/detail/S000001032980", isPrimary = true)),
            tags = listOf("도서관", "개발"),
            dueDate = "2026-12-30"
        )

        val dup = repository.findDuplicateByIsbn13("9788966260959")!!
        assertEquals(SessionStatus.WISH, dup.latestSession.status)
        assertEquals(listOf("도서관", "개발"), dup.book.tags)
        assertEquals("2026-12-30", dup.book.dueDate)
        assertEquals("https://product.kyobobook.co.kr/detail/S000001032980", dup.primaryLinkUrl)

        val noteId = repository.addNote(
            bookId = bookId,
            pageNumber = 142,
            quoteText = "깨끗한 코드는 한 가지를 잘 한다.",
            memoText = "함수 분리 원칙"
        )
        assertTrue(noteId > 0L)

        // Export & wipe & restore
        val exported = backupManager.exportToJson()
        database.bookDao().deleteById(bookId)
        assertEquals(0, database.backupDao().getAllBooks().size)
        assertEquals(0, database.backupDao().getAllNotes().size)

        val restore = backupManager.restoreFromJson(exported)
        assertTrue(restore.isSuccess)
        val restoredBook = repository.findBook(bookId)!!
        assertEquals(listOf("도서관", "개발"), restoredBook.tags)
        assertEquals("2026-12-30", restoredBook.dueDate)
        val restoredNotes = repository.observeNotes(bookId).first()
        assertEquals(1, restoredNotes.size)
        assertEquals(142, restoredNotes.single().pageNumber)
        assertEquals("깨끗한 코드는 한 가지를 잘 한다.", restoredNotes.single().quoteText)
    }

    @Test
    fun photoOnlyNotePersistsAndPreservesPhotoPathOnEncryptedRestore() = runTest {
        val bookId = repository.createBookWithInitialSession(
            isbn13 = "9788966260959",
            title = "클린 코드",
            subtitle = null,
            author = "로버트 C. 마틴",
            publisher = null,
            pubYear = null,
            rawCategory = null,
            categoryL1 = "기술과학",
            categoryL2 = null,
            totalPages = 584,
            coverUrl = null,
            source = BookSource.MANUAL,
            initialStatus = SessionStatus.READING,
            links = emptyList()
        )
        val noteId = repository.addNote(
            bookId = bookId,
            pageNumber = 88,
            quoteText = "",
            memoText = null,
            photoLocalPath = "covers/note_abc.webp",
            noteUuid = "note-uuid-photo-1"
        )
        assertTrue(noteId > 0L)

        val exported = backupManager.exportToJson()
        database.bookDao().deleteById(bookId)

        val restore = backupManager.restoreFromJson(exported, preserveCoverPaths = true)
        assertTrue(restore.isSuccess)
        val restoredNote = repository.observeNotes(bookId).first().single()
        assertEquals(88, restoredNote.pageNumber)
        assertEquals("", restoredNote.quoteText)
        assertEquals("covers/note_abc.webp", restoredNote.photoLocalPath)
    }

    @Test
    fun multiPhotoHelperEncodesDecodesAndPersists() = runTest {
        val encoded = BookNotePhotoHelper.encode(listOf("covers/n_0.webp", "covers/n_1.webp", "covers/n_0.webp", " "))
        assertEquals("covers/n_0.webp\ncovers/n_1.webp", encoded)
        assertEquals(listOf("covers/n_0.webp", "covers/n_1.webp"), BookNotePhotoHelper.decode(encoded))

        val bookId = repository.createBookWithInitialSession(
            isbn13 = "9788960532403",
            title = "토지",
            subtitle = null,
            author = "박경리",
            publisher = null,
            pubYear = null,
            rawCategory = null,
            categoryL1 = "문학",
            categoryL2 = null,
            totalPages = 400,
            coverUrl = null,
            source = BookSource.MANUAL,
            initialStatus = SessionStatus.READING,
            links = emptyList()
        )
        repository.addNote(
            bookId = bookId,
            pageNumber = 12,
            quoteText = "여러 장 테스트",
            memoText = null,
            photoLocalPath = encoded
        )
        val note = repository.observeNotes(bookId).first().single()
        assertEquals(listOf("covers/n_0.webp", "covers/n_1.webp"), note.photoPaths)
    }
}
