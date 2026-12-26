package com.bookledger.ui.scanner

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.bookledger.data.local.db.BookLedgerDatabase
import com.bookledger.data.repository.BookRepository
import com.bookledger.domain.lookup.BookLookupDataSource
import com.bookledger.domain.lookup.OnDeviceCoverOcr
import com.bookledger.domain.model.BookMetadata
import com.bookledger.domain.model.BookSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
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
class ScannerViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var database: BookLedgerDatabase
    private lateinit var repository: BookRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, BookLedgerDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = BookRepository(database = database)
    }

    @After
    fun tearDown() {
        database.close()
        Dispatchers.resetMain()
    }

    @Test
    fun photoWithDetectedIsbnSkipsHomeServerAndOcr() = runTest {
        var homeServerCalled = false
        var ocrCalled = false
        var lookedUpIsbn: String? = null
        val vm = ScannerViewModel(
            bookRepository = repository,
            bookLookupDataSource = object : BookLookupDataSource {
                override suspend fun findByIsbn(isbn13: String): Result<BookMetadata?> {
                    lookedUpIsbn = isbn13
                    return Result.success(
                        BookMetadata(
                            isbn13 = isbn13,
                            title = "토지",
                            author = "박경리",
                            source = BookSource.NATIONAL_LIBRARY
                        )
                    )
                }
            },
            onDeviceCoverOcr = object : OnDeviceCoverOcr {
                override suspend fun extractTextBlocks(jpegBytes: ByteArray): List<String> {
                    ocrCalled = true
                    return listOf("토지")
                }
            },
            pendingBookPrefill = MutableStateFlow(null),
            homeServerCoverPipeline = {
                homeServerCalled = true
                null
            }
        )

        vm.onCoverImageCaptured(isbnFromPhoto = "9788960532403", jpegBytes = byteArrayOf(1, 2, 3))
        val effects = listOf(vm.effects.first(), vm.effects.first())

        assertFalse(homeServerCalled)
        assertFalse(ocrCalled)
        assertEquals("9788960532403", lookedUpIsbn)
        assertTrue(effects.contains(ScannerUiEffect.TriggerHaptic))
        val navEffect = effects.filterIsInstance<ScannerUiEffect.NavigateToEditor>().first()
        assertEquals("9788960532403", navEffect.isbn13)
    }

    @Test
    fun unconfiguredHomeServerUsesOnDeviceOcrOnly() = runTest {
        var ocrCalled = false
        val vm = ScannerViewModel(
            bookRepository = repository,
            bookLookupDataSource = object : BookLookupDataSource {
                override suspend fun findByIsbn(isbn13: String): Result<BookMetadata?> = Result.success(null)
            },
            onDeviceCoverOcr = object : OnDeviceCoverOcr {
                override suspend fun extractTextBlocks(jpegBytes: ByteArray): List<String> {
                    ocrCalled = true
                    return listOf("토지", "박경리")
                }
            },
            pendingBookPrefill = MutableStateFlow(null),
            homeServerCoverPipeline = null
        )

        vm.onCoverImageCaptured(isbnFromPhoto = null, jpegBytes = byteArrayOf(1, 2, 3))
        advanceUntilIdle()

        assertTrue(ocrCalled)
        val state = vm.uiState.value.scanState as ScanState.OcrChipSelection
        assertEquals(listOf("토지", "박경리"), state.blocks)
        assertTrue(state.fallbackReason.contains("온디바이스"))
    }

    @Test
    fun entersOcrChipSelectionEvenWhenHomeServerUnconfiguredAndOcrReturnsEmpty() = runTest {
        val vm = ScannerViewModel(
            bookRepository = repository,
            bookLookupDataSource = object : BookLookupDataSource {
                override suspend fun findByIsbn(isbn13: String): Result<BookMetadata?> = Result.success(null)
            },
            onDeviceCoverOcr = object : OnDeviceCoverOcr {
                override suspend fun extractTextBlocks(jpegBytes: ByteArray): List<String> = emptyList()
            },
            pendingBookPrefill = MutableStateFlow(null),
            homeServerCoverPipeline = null
        )

        vm.onCoverImageCaptured(isbnFromPhoto = null, jpegBytes = byteArrayOf(1, 2, 3))
        advanceUntilIdle()

        val state = vm.uiState.value.scanState
        assertTrue(state is ScanState.OcrChipSelection)
        assertTrue((state as ScanState.OcrChipSelection).blocks.isEmpty())
    }
}
