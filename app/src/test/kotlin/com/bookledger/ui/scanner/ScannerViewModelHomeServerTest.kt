package com.bookledger.ui.scanner

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.bookledger.data.local.db.BookLedgerDatabase
import com.bookledger.data.remote.homeserver.HomeServerCoverResult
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
import java.net.ConnectException

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ScannerViewModelHomeServerTest {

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
    fun homeServerOneStopSuccessSkipsDirectEnginesAndSearch() = runTest {
        var directCalled = false
        var searchCalled = false
        val vm = ScannerViewModel(
            bookRepository = repository,
            bookLookupDataSource = object : BookLookupDataSource {
                override suspend fun findByIsbn(isbn13: String): Result<BookMetadata?> = Result.success(null)
                override suspend fun searchByQuery(title: String, author: String?, limit: Int): Result<List<BookMetadata>> {
                    searchCalled = true
                    return Result.success(emptyList())
                }
            },
            geminiRecognizer = object : BookCoverRecognizer {
                override suspend fun extractBookQuery(jpegBytes: ByteArray): Result<ExtractedBookQuery> {
                    directCalled = true
                    return Result.success(ExtractedBookQuery("unused"))
                }
            },
            openRouterRecognizer = object : BookCoverRecognizer {
                override suspend fun extractBookQuery(jpegBytes: ByteArray): Result<ExtractedBookQuery> {
                    directCalled = true
                    return Result.success(ExtractedBookQuery("unused"))
                }
            },
            onDeviceCoverOcr = object : OnDeviceCoverOcr {
                override suspend fun extractTextBlocks(jpegBytes: ByteArray): List<String> {
                    directCalled = true
                    return emptyList()
                }
            },
            pendingBookPrefill = MutableStateFlow(null),
            homeServerCoverPipeline = {
                Result.success(
                    HomeServerCoverResult(
                        extractedQuery = ExtractedBookQuery("클린 코드", "로버트 C. 마틴"),
                        modelUsed = "book-cover-vision",
                        candidates = listOf(
                            BookMetadata(
                                isbn13 = "9788966260959",
                                title = "클린 코드",
                                author = "로버트 C. 마틴",
                                source = BookSource.NATIONAL_LIBRARY
                            )
                        )
                    )
                )
            }
        )

        vm.onCoverImageCaptured(isbnFromPhoto = null, jpegBytes = byteArrayOf(1, 2, 3))
        advanceUntilIdle()

        val state = vm.uiState.value.scanState
        assertTrue(state is ScanState.Candidates)
        val candidates = state as ScanState.Candidates
        assertEquals("클린 코드", candidates.queryText)
        assertEquals(1, candidates.items.size)
        assertFalse(directCalled)
        assertFalse(searchCalled)
    }

    @Test
    fun homeServerFailureFallsBackToDirectGeminiOrOcr() = runTest {
        var ocrCalled = false
        val vm = ScannerViewModel(
            bookRepository = repository,
            bookLookupDataSource = object : BookLookupDataSource {
                override suspend fun findByIsbn(isbn13: String): Result<BookMetadata?> = Result.success(null)
            },
            geminiRecognizer = object : BookCoverRecognizer {
                override suspend fun isConfigured(): Boolean = false
                override suspend fun extractBookQuery(jpegBytes: ByteArray): Result<ExtractedBookQuery> =
                    Result.failure(IllegalStateException("no key"))
            },
            openRouterRecognizer = object : BookCoverRecognizer {
                override suspend fun isConfigured(): Boolean = false
                override suspend fun extractBookQuery(jpegBytes: ByteArray): Result<ExtractedBookQuery> =
                    Result.failure(IllegalStateException("no key"))
            },
            onDeviceCoverOcr = object : OnDeviceCoverOcr {
                override suspend fun extractTextBlocks(jpegBytes: ByteArray): List<String> {
                    ocrCalled = true
                    return listOf("클린", "코드")
                }
            },
            engineOrderProvider = {
                listOf(
                    CoverRecognitionEngine.GEMINI,
                    CoverRecognitionEngine.OPENROUTER,
                    CoverRecognitionEngine.ON_DEVICE_OCR
                )
            },
            pendingBookPrefill = MutableStateFlow(null),
            homeServerCoverPipeline = { Result.failure(ConnectException("server down")) }
        )

        vm.onCoverImageCaptured(isbnFromPhoto = null, jpegBytes = byteArrayOf(1, 2, 3))
        advanceUntilIdle()

        assertTrue(ocrCalled)
        val state = vm.uiState.value.scanState
        assertTrue(state is ScanState.OcrChipSelection)
        assertEquals(listOf("클린", "코드"), (state as ScanState.OcrChipSelection).blocks)
    }
}
