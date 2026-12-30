package com.bookledger.ui.home

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.bookledger.data.local.db.BookLedgerDatabase
import com.bookledger.data.local.prefs.UserPreferencesRepository
import com.bookledger.data.repository.BookRepository
import com.bookledger.domain.logic.LogicalDateProvider
import com.bookledger.domain.model.BookSource
import com.bookledger.domain.model.LibrarySortOption
import com.bookledger.domain.model.LibraryViewMode
import com.bookledger.domain.model.OwnershipType
import com.bookledger.domain.model.SessionStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HomeViewModelLibraryToolsTest {

    private val testDispatcher = UnconfinedTestDispatcher()
    private lateinit var database: BookLedgerDatabase
    private lateinit var repository: BookRepository
    private lateinit var prefs: UserPreferencesRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, BookLedgerDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = BookRepository(database = database)
        prefs = UserPreferencesRepository(context)
    }

    @After
    fun tearDown() {
        database.close()
        Dispatchers.resetMain()
    }

    @Test
    fun filtersByOwnershipAndShelfAndTogglesGridAndBulkSelection() = runBlocking {
        val id1 = repository.createBookWithInitialSession(
            isbn13 = null, title = "종이책 1", subtitle = null, author = "저자1",
            publisher = null, pubYear = null, rawCategory = null, categoryL1 = "문학",
            categoryL2 = null, totalPages = 200, coverUrl = null, source = BookSource.MANUAL,
            initialStatus = SessionStatus.READING, links = emptyList(),
            ownershipType = OwnershipType.OWNED_PAPER, shelfName = "인생책"
        )
        val id2 = repository.createBookWithInitialSession(
            isbn13 = null, title = "전자책 1", subtitle = null, author = "저자2",
            publisher = null, pubYear = null, rawCategory = null, categoryL1 = "기술과학",
            categoryL2 = null, totalPages = 300, coverUrl = null, source = BookSource.MANUAL,
            initialStatus = SessionStatus.WISH, links = emptyList(),
            ownershipType = OwnershipType.EBOOK, shelfName = "개발서"
        )

        val vm = HomeViewModel(
            bookRepository = repository,
            userPreferences = prefs,
            logicalDateProvider = LogicalDateProvider()
        )
        val collectJob = launch { vm.uiState.collect {} }

        val loaded = withTimeout(5_000L) { vm.uiState.first { !it.isLoading && it.books.size == 2 } }
        assertEquals(2, loaded.books.size)
        assertEquals(listOf("개발서", "인생책"), loaded.availableShelves)

        // Toggle grid view
        vm.toggleViewMode()
        val gridState = withTimeout(5_000L) { vm.uiState.first { it.viewMode == LibraryViewMode.GRID } }
        assertEquals(LibraryViewMode.GRID, gridState.viewMode)

        // Filter by ownership
        vm.onOwnershipFilterChange(OwnershipType.EBOOK)
        val ebookState = withTimeout(5_000L) { vm.uiState.first { it.selectedOwnership == OwnershipType.EBOOK && it.books.size == 1 } }
        assertEquals(id2, ebookState.books.single().book.id)

        // Clear ownership filter & filter by shelf
        vm.onOwnershipFilterChange(OwnershipType.EBOOK)
        vm.onShelfFilterChange("인생책")
        val shelfState = withTimeout(5_000L) { vm.uiState.first { it.selectedShelf == "인생책" && it.books.size == 1 } }
        assertEquals(id1, shelfState.books.single().book.id)

        // Clear shelf filter & bulk select + add tag
        vm.onShelfFilterChange("인생책")
        withTimeout(5_000L) { vm.uiState.first { it.selectedShelf == null && it.books.size == 2 } }
        vm.enterSelectionMode(id1)
        vm.selectAllVisible()
        val selectedState = withTimeout(5_000L) { vm.uiState.first { it.isSelectionMode && it.selectedBookIds.size == 2 } }
        assertTrue(selectedState.isSelectionMode)
        assertEquals(setOf(id1, id2), selectedState.selectedBookIds)

        vm.bulkAddTag("필독")
        val afterBulk = withTimeout(5_000L) { vm.uiState.first { !it.isSelectionMode && "필독" in it.availableTags } }
        assertFalse(afterBulk.isSelectionMode)
        assertTrue("필독" in repository.findBook(id1)!!.tags)
        assertTrue("필독" in repository.findBook(id2)!!.tags)

        collectJob.cancel()
    }

    @Test
    fun recommendsContextTagsAndSortsByRatingAuthorDueDateAndPages() = runBlocking {
        val idA = repository.createBookWithInitialSession(
            isbn13 = null, title = "알고리즘", subtitle = null, author = "다저자",
            publisher = null, pubYear = null, rawCategory = null, categoryL1 = "기술과학",
            categoryL2 = null, totalPages = 500, coverUrl = null, source = BookSource.MANUAL,
            initialStatus = SessionStatus.READING, links = emptyList(),
            dueDate = "2027-01-10", ownershipType = OwnershipType.LIBRARY, rating = 3.5f
        )
        val idB = repository.createBookWithInitialSession(
            isbn13 = null, title = "소설집", subtitle = null, author = "가저자",
            publisher = null, pubYear = null, rawCategory = null, categoryL1 = "문학",
            categoryL2 = null, totalPages = 220, coverUrl = null, source = BookSource.MANUAL,
            initialStatus = SessionStatus.DONE, links = emptyList(),
            dueDate = "2027-01-02", ownershipType = OwnershipType.OWNED_PAPER, rating = 5.0f
        )

        val vm = HomeViewModel(
            bookRepository = repository,
            userPreferences = prefs,
            logicalDateProvider = LogicalDateProvider()
        )
        val collectJob = launch { vm.uiState.collect {} }

        val loaded = withTimeout(5_000L) { vm.uiState.first { !it.isLoading && it.books.size == 2 } }
        assertTrue("도서관" in loaded.recommendedTags)
        assertTrue("인생책" in loaded.recommendedTags)
        assertTrue("개발" in loaded.recommendedTags)

        vm.onSortOptionChange(LibrarySortOption.RATING)
        val byRating = withTimeout(5_000L) { vm.uiState.first { it.sortOption == LibrarySortOption.RATING } }
        assertEquals(listOf(idB, idA), byRating.books.map { it.book.id })

        vm.onSortOptionChange(LibrarySortOption.AUTHOR)
        val byAuthor = withTimeout(5_000L) { vm.uiState.first { it.sortOption == LibrarySortOption.AUTHOR } }
        assertEquals(listOf(idB, idA), byAuthor.books.map { it.book.id })

        vm.onSortOptionChange(LibrarySortOption.DUE_DATE)
        val byDue = withTimeout(5_000L) { vm.uiState.first { it.sortOption == LibrarySortOption.DUE_DATE } }
        assertEquals(listOf(idB, idA), byDue.books.map { it.book.id })

        vm.onSortOptionChange(LibrarySortOption.PAGES_DESC)
        val byPages = withTimeout(5_000L) { vm.uiState.first { it.sortOption == LibrarySortOption.PAGES_DESC } }
        assertEquals(listOf(idA, idB), byPages.books.map { it.book.id })

        collectJob.cancel()
    }
}
