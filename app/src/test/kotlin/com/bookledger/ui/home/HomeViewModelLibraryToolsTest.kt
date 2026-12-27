package com.bookledger.ui.home

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.bookledger.data.local.db.BookLedgerDatabase
import com.bookledger.data.local.prefs.UserPreferencesRepository
import com.bookledger.data.repository.BookRepository
import com.bookledger.domain.logic.LogicalDateProvider
import com.bookledger.domain.model.BookSource
import com.bookledger.domain.model.LibraryViewMode
import com.bookledger.domain.model.OwnershipType
import com.bookledger.domain.model.SessionStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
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

    private val testDispatcher = StandardTestDispatcher()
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
    fun filtersByOwnershipAndShelfAndTogglesGridAndBulkSelection() = runTest(testDispatcher) {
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
        advanceUntilIdle()

        assertEquals(2, vm.uiState.value.books.size)
        assertEquals(listOf("개발서", "인생책"), vm.uiState.value.availableShelves)

        // Toggle grid view
        vm.toggleViewMode()
        advanceUntilIdle()
        assertEquals(LibraryViewMode.GRID, vm.uiState.value.viewMode)

        // Filter by ownership
        vm.onOwnershipFilterChange(OwnershipType.EBOOK)
        advanceUntilIdle()
        assertEquals(1, vm.uiState.value.books.size)
        assertEquals(id2, vm.uiState.value.books.single().book.id)

        // Clear ownership filter & filter by shelf
        vm.onOwnershipFilterChange(OwnershipType.EBOOK)
        vm.onShelfFilterChange("인생책")
        advanceUntilIdle()
        assertEquals(1, vm.uiState.value.books.size)
        assertEquals(id1, vm.uiState.value.books.single().book.id)

        // Clear shelf filter & bulk select + add tag
        vm.onShelfFilterChange("인생책")
        advanceUntilIdle()
        vm.enterSelectionMode(id1)
        vm.selectAllVisible()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isSelectionMode)
        assertEquals(setOf(id1, id2), vm.uiState.value.selectedBookIds)

        vm.bulkAddTag("필독")
        advanceUntilIdle()
        assertFalse(vm.uiState.value.isSelectionMode)
        assertTrue("필독" in repository.findBook(id1)!!.tags)
        assertTrue("필독" in repository.findBook(id2)!!.tags)

        collectJob.cancel()
    }
}
