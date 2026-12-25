package com.bookledger.ui.scanner

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.bookledger.data.local.db.BookLedgerDatabase
import com.bookledger.data.repository.BookRepository
import com.bookledger.domain.lookup.BookCoverRecognizer
import com.bookledger.domain.lookup.BookLookupDataSource
import com.bookledger.domain.lookup.ExtractedBookQuery
import com.bookledger.domain.lookup.OnDeviceCoverOcr
import com.bookledger.domain.model.BookMetadata
import com.bookledger.domain.model.BookSource
import com.bookledger.domain.model.CoverRecognitionEngine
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

    private fun stubRecognizer(
        configured: Boolean = true,
        onCall: () -> Result<ExtractedBookQuery>
    ) = object : BookCoverRecognizer {
        override suspend fun isConfigured(): Boolean = configured
        override suspend fun extractBookQuery(jpegBytes: ByteArray): Result<ExtractedBookQuery> = onCall()
    }

    @Test
    fun photoWithDetectedIsbnSkipsAllEnginesAndUsesIsbnLookup() = runTest {
        var llmCalled = false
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
            geminiRecognizer = stubRecognizer { llmCalled = true; Result.success(ExtractedBookQuery("토지")) },
            openRouterRecognizer = stubRecognizer { llmCalled = true; Result.success(ExtractedBookQuery("토지")) },
            onDeviceCoverOcr = object : OnDeviceCoverOcr {
                override suspend fun extractTextBlocks(jpegBytes: ByteArray): List<String> = emptyList()
            },
            pendingBookPrefill = MutableStateFlow(null)
        )

        vm.onCoverImageCaptured(isbnFromPhoto = "9788960532403", jpegBytes = byteArrayOf(1, 2, 3))
        val effects = listOf(vm.effects.first(), vm.effects.first())

        assertFalse(llmCalled)
        assertEquals("9788960532403", lookedUpIsbn)
        assertTrue(effects.contains(ScannerUiEffect.TriggerHaptic))
        val navEffect = effects.filterIsInstance<ScannerUiEffect.NavigateToEditor>().first()
        assertEquals("9788960532403", navEffect.isbn13)
    }

    @Test
    fun defaultOrderTriesGeminiFirstAndSkipsOpenRouterWhenGeminiSucceeds() = runTest {
        var geminiCalled = false
        var openRouterCalled = false
        val candidate = BookMetadata(
            isbn13 = "9788960532403",
            title = "토지 1",
            author = "박경리",
            source = BookSource.NATIONAL_LIBRARY
        )
        val vm = ScannerViewModel(
            bookRepository = repository,
            bookLookupDataSource = object : BookLookupDataSource {
                override suspend fun findByIsbn(isbn13: String): Result<BookMetadata?> = Result.success(null)
                override suspend fun searchByQuery(title: String, author: String?, limit: Int) =
                    Result.success(listOf(candidate))
            },
            geminiRecognizer = stubRecognizer {
                geminiCalled = true
                Result.success(ExtractedBookQuery("토지", "박경리"))
            },
            openRouterRecognizer = stubRecognizer {
                openRouterCalled = true
                Result.success(ExtractedBookQuery("다른책"))
            },
            onDeviceCoverOcr = object : OnDeviceCoverOcr {
                override suspend fun extractTextBlocks(jpegBytes: ByteArray): List<String> = emptyList()
            },
            pendingBookPrefill = MutableStateFlow(null)
        )

        vm.onCoverImageCaptured(isbnFromPhoto = null, jpegBytes = byteArrayOf(1, 2, 3))
        advanceUntilIdle()

        assertTrue(geminiCalled)
        assertFalse(openRouterCalled)
        assertTrue(vm.uiState.value.scanState is ScanState.Candidates)
    }

    @Test
    fun fallsBackFromGeminiToOpenRouterWhenGeminiFails() = runTest {
        var openRouterCalled = false
        val candidate = BookMetadata(
            isbn13 = "9788966260959",
            title = "클린 코드",
            author = "로버트 C. 마틴",
            source = BookSource.NATIONAL_LIBRARY
        )
        val vm = ScannerViewModel(
            bookRepository = repository,
            bookLookupDataSource = object : BookLookupDataSource {
                override suspend fun findByIsbn(isbn13: String): Result<BookMetadata?> = Result.success(null)
                override suspend fun searchByQuery(title: String, author: String?, limit: Int) =
                    Result.success(listOf(candidate))
            },
            geminiRecognizer = stubRecognizer { Result.failure(IllegalStateException("Gemini 429")) },
            openRouterRecognizer = stubRecognizer {
                openRouterCalled = true
                Result.success(ExtractedBookQuery("클린 코드", "로버트 C. 마틴"))
            },
            onDeviceCoverOcr = object : OnDeviceCoverOcr {
                override suspend fun extractTextBlocks(jpegBytes: ByteArray): List<String> = emptyList()
            },
            pendingBookPrefill = MutableStateFlow(null)
        )

        vm.onCoverImageCaptured(isbnFromPhoto = null, jpegBytes = byteArrayOf(1, 2, 3))
        advanceUntilIdle()

        assertTrue(openRouterCalled)
        assertEquals(listOf(candidate), (vm.uiState.value.scanState as ScanState.Candidates).items)
    }

    @Test
    fun respectsCustomEngineOrderWithOnDeviceOcrFirst() = runTest {
        var llmCalled = false
        val vm = ScannerViewModel(
            bookRepository = repository,
            bookLookupDataSource = object : BookLookupDataSource {
                override suspend fun findByIsbn(isbn13: String): Result<BookMetadata?> = Result.success(null)
            },
            geminiRecognizer = stubRecognizer { llmCalled = true; Result.success(ExtractedBookQuery("토지")) },
            openRouterRecognizer = stubRecognizer { llmCalled = true; Result.success(ExtractedBookQuery("토지")) },
            onDeviceCoverOcr = object : OnDeviceCoverOcr {
                override suspend fun extractTextBlocks(jpegBytes: ByteArray): List<String> = listOf("토지", "박경리")
            },
            engineOrderProvider = {
                listOf(
                    CoverRecognitionEngine.ON_DEVICE_OCR,
                    CoverRecognitionEngine.GEMINI,
                    CoverRecognitionEngine.OPENROUTER
                )
            },
            pendingBookPrefill = MutableStateFlow(null)
        )

        vm.onCoverImageCaptured(isbnFromPhoto = null, jpegBytes = byteArrayOf(1, 2, 3))
        advanceUntilIdle()

        assertFalse(llmCalled)
        val state = vm.uiState.value.scanState as ScanState.OcrChipSelection
        assertEquals(listOf("토지", "박경리"), state.blocks)
    }

    @Test
    fun entersOcrChipSelectionEvenWhenNoKeysConfiguredAndOcrReturnsEmpty() = runTest {
        val vm = ScannerViewModel(
            bookRepository = repository,
            bookLookupDataSource = object : BookLookupDataSource {
                override suspend fun findByIsbn(isbn13: String): Result<BookMetadata?> = Result.success(null)
            },
            geminiRecognizer = stubRecognizer(configured = false) { error("skipped") },
            openRouterRecognizer = stubRecognizer(configured = false) { error("skipped") },
            onDeviceCoverOcr = object : OnDeviceCoverOcr {
                override suspend fun extractTextBlocks(jpegBytes: ByteArray): List<String> = emptyList()
            },
            pendingBookPrefill = MutableStateFlow(null)
        )

        vm.onCoverImageCaptured(isbnFromPhoto = null, jpegBytes = byteArrayOf(1, 2, 3))
        advanceUntilIdle()

        val state = vm.uiState.value.scanState
        assertTrue(state is ScanState.OcrChipSelection)
        assertTrue((state as ScanState.OcrChipSelection).blocks.isEmpty())
    }
}
