package com.bookledger.data.local.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.bookledger.data.local.db.entity.BookEntity
import com.bookledger.data.local.db.entity.BookLinkEntity
import com.bookledger.data.local.db.entity.BookNoteEntity
import com.bookledger.data.local.db.entity.ReadingLogEntity
import com.bookledger.data.local.db.entity.ReadingSessionEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface BookDao {
    @Query("SELECT * FROM books ORDER BY updated_at DESC")
    fun observeAll(): Flow<List<BookEntity>>

    @Query("SELECT * FROM books WHERE id = :id")
    fun observeById(id: Long): Flow<BookEntity?>

    @Query("SELECT * FROM books WHERE id = :id")
    suspend fun findById(id: Long): BookEntity?

    @Query("SELECT * FROM books WHERE due_date IS NOT NULL AND due_date != ''")
    suspend fun findBooksWithDueDate(): List<BookEntity>

    @Query("SELECT DISTINCT isbn13 FROM books WHERE isbn13 IS NOT NULL AND isbn13 != ''")
    suspend fun findAllIsbn13(): List<String>

    @Query("SELECT * FROM books WHERE isbn13 = :isbn13 LIMIT 1")
    suspend fun findByIsbn13(isbn13: String): BookEntity?

    @Query("SELECT * FROM books WHERE LOWER(TRIM(title)) = LOWER(TRIM(:title)) AND LOWER(TRIM(author)) = LOWER(TRIM(:author)) LIMIT 1")
    suspend fun findByTitleAndAuthor(title: String, author: String): BookEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(book: BookEntity): Long

    @Update
    suspend fun update(book: BookEntity)

    @Query("UPDATE books SET cover_local_path = :localPath, updated_at = :updatedAt WHERE id = :bookId")
    suspend fun updateCoverLocalPath(bookId: Long, localPath: String?, updatedAt: Long)

    @Query("UPDATE books SET total_pages = :totalPages, updated_at = :updatedAt WHERE id = :bookId")
    suspend fun updateTotalPages(bookId: Long, totalPages: Int, updatedAt: Long)

    @Query("UPDATE books SET rating = :rating, updated_at = :updatedAt WHERE id = :bookId")
    suspend fun updateRating(bookId: Long, rating: Float, updatedAt: Long)

    @Query("DELETE FROM books WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface BookLinkDao {
    @Query("SELECT * FROM book_links WHERE book_id = :bookId ORDER BY is_primary DESC, id ASC")
    fun observeByBookId(bookId: Long): Flow<List<BookLinkEntity>>

    @Query("SELECT * FROM book_links WHERE book_id = :bookId ORDER BY is_primary DESC, id ASC")
    suspend fun findByBookId(bookId: Long): List<BookLinkEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(links: List<BookLinkEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(link: BookLinkEntity): Long

    @Update
    suspend fun update(link: BookLinkEntity)

    @Query("DELETE FROM book_links WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM book_links WHERE book_id = :bookId")
    suspend fun deleteByBookId(bookId: Long)
}

@Dao
interface ReadingSessionDao {
    @Query("SELECT * FROM reading_sessions ORDER BY book_id ASC, session_number DESC")
    fun observeAll(): Flow<List<ReadingSessionEntity>>

    @Query("SELECT * FROM reading_sessions WHERE book_id = :bookId ORDER BY session_number DESC")
    fun observeByBookId(bookId: Long): Flow<List<ReadingSessionEntity>>

    @Query("SELECT * FROM reading_sessions WHERE book_id = :bookId ORDER BY session_number DESC")
    suspend fun findByBookId(bookId: Long): List<ReadingSessionEntity>

    @Query("SELECT * FROM reading_sessions WHERE id = :id")
    suspend fun findById(id: Long): ReadingSessionEntity?

    @Query("SELECT * FROM reading_sessions WHERE id = :id")
    fun observeById(id: Long): Flow<ReadingSessionEntity?>

    @Query("SELECT COALESCE(MAX(session_number), 0) FROM reading_sessions WHERE book_id = :bookId")
    suspend fun getMaxSessionNumber(bookId: Long): Int

    @Query("SELECT COUNT(*) FROM reading_sessions WHERE book_id = :bookId AND id != :excludeSessionId AND status IN ('WISH', 'READING')")
    suspend fun countOtherActiveSessions(bookId: Long, excludeSessionId: Long): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(session: ReadingSessionEntity): Long

    @Update
    suspend fun update(session: ReadingSessionEntity)
}

@Dao
interface ReadingLogDao {
    @Query("SELECT * FROM reading_logs ORDER BY read_date DESC, id DESC")
    fun observeAll(): Flow<List<ReadingLogEntity>>

    @Query("SELECT * FROM reading_logs WHERE session_id = :sessionId ORDER BY read_date DESC, id DESC")
    fun observeBySessionId(sessionId: Long): Flow<List<ReadingLogEntity>>

    @Query("SELECT * FROM reading_logs WHERE session_id = :sessionId ORDER BY read_date ASC, id ASC")
    suspend fun findBySessionIdAsc(sessionId: Long): List<ReadingLogEntity>

    @Query("SELECT * FROM reading_logs WHERE session_id = :sessionId AND entry_mode = 'CHECKPOINT' ORDER BY read_date ASC, id ASC")
    suspend fun findCheckpointsAsc(sessionId: Long): List<ReadingLogEntity>

    @Query("SELECT * FROM reading_logs WHERE id = :id")
    suspend fun findById(id: Long): ReadingLogEntity?

    @Query("SELECT MIN(read_date) FROM reading_logs WHERE session_id = :sessionId")
    suspend fun findMinReadDate(sessionId: Long): String?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(log: ReadingLogEntity): Long

    @Update
    suspend fun updateAll(logs: List<ReadingLogEntity>)

    @Update
    suspend fun update(log: ReadingLogEntity)

    @Query("DELETE FROM reading_logs WHERE id = :id")
    suspend fun deleteById(id: Long)
}

data class DatePagesRow(
    val read_date: String,
    val pages: Int
)

data class YearMonthPagesRow(
    val year_month: String,
    val pages: Int
)

data class YearMonthCountRow(
    val year_month: String,
    val count: Int
)

data class CategoryValueRow(
    val category: String,
    val value: Int
)

@Dao
interface StatsDao {
    @Query(
        """
        SELECT read_date, COALESCE(SUM(delta_pages), 0) AS pages
        FROM reading_logs
        WHERE read_date BETWEEN :startDate AND :endDate
        GROUP BY read_date
        """
    )
    suspend fun sumPagesByDate(startDate: String, endDate: String): List<DatePagesRow>

    @Query(
        """
        SELECT substr(read_date, 1, 7) AS year_month, COALESCE(SUM(delta_pages), 0) AS pages
        FROM reading_logs
        WHERE read_date BETWEEN :startDate AND :endDate
        GROUP BY year_month
        """
    )
    suspend fun sumPagesByYearMonth(startDate: String, endDate: String): List<YearMonthPagesRow>

    @Query(
        """
        SELECT substr(finished_date, 1, 7) AS year_month, COUNT(*) AS count
        FROM reading_sessions
        WHERE status = 'DONE' AND finished_date BETWEEN :startDate AND :endDate
        GROUP BY year_month
        """
    )
    suspend fun countCompletedByYearMonth(startDate: String, endDate: String): List<YearMonthCountRow>

    @Query(
        """
        SELECT COUNT(*)
        FROM reading_sessions
        WHERE status = 'DONE' AND finished_date BETWEEN :startDate AND :endDate
        """
    )
    suspend fun countCompleted(startDate: String, endDate: String): Int

    @Query(
        """
        SELECT DISTINCT read_date
        FROM reading_logs
        WHERE delta_pages > 0 AND read_date <= :logicalToday
        ORDER BY read_date DESC
        """
    )
    suspend fun findDistinctActiveDatesDesc(logicalToday: String): List<String>

    @Query(
        """
        SELECT b.category_l1 AS category, COALESCE(SUM(l.delta_pages), 0) AS value
        FROM reading_logs l
        INNER JOIN reading_sessions s ON s.id = l.session_id
        INNER JOIN books b ON b.id = s.book_id
        WHERE l.read_date BETWEEN :startDate AND :endDate
        GROUP BY b.category_l1
        """
    )
    suspend fun sumPagesByCategory(startDate: String, endDate: String): List<CategoryValueRow>

    @Query(
        """
        SELECT b.category_l1 AS category, COUNT(*) AS value
        FROM reading_sessions s
        INNER JOIN books b ON b.id = s.book_id
        WHERE s.status = 'DONE' AND s.finished_date BETWEEN :startDate AND :endDate
        GROUP BY b.category_l1
        """
    )
    suspend fun countCompletedBooksByCategory(startDate: String, endDate: String): List<CategoryValueRow>
}

@Dao
interface BookNoteDao {
    @Query("SELECT * FROM book_notes WHERE book_id = :bookId ORDER BY created_at DESC, id DESC")
    fun observeByBookId(bookId: Long): Flow<List<BookNoteEntity>>

    @Query("SELECT * FROM book_notes WHERE book_id = :bookId ORDER BY created_at DESC, id DESC")
    suspend fun findByBookId(bookId: Long): List<BookNoteEntity>

    @Query("SELECT * FROM book_notes WHERE id = :id")
    suspend fun findById(id: Long): BookNoteEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(note: BookNoteEntity): Long

    @Query("DELETE FROM book_notes WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface BackupDao {
    @Query("SELECT * FROM books ORDER BY id ASC")
    suspend fun getAllBooks(): List<BookEntity>

    @Query("SELECT * FROM book_links ORDER BY id ASC")
    suspend fun getAllBookLinks(): List<BookLinkEntity>

    @Query("SELECT * FROM reading_sessions ORDER BY id ASC")
    suspend fun getAllSessions(): List<ReadingSessionEntity>

    @Query("SELECT * FROM reading_logs ORDER BY id ASC")
    suspend fun getAllLogs(): List<ReadingLogEntity>

    @Query("SELECT * FROM book_notes ORDER BY id ASC")
    suspend fun getAllNotes(): List<BookNoteEntity>

    @Query("DELETE FROM book_notes")
    suspend fun clearNotes()

    @Query("DELETE FROM reading_logs")
    suspend fun clearLogs()

    @Query("DELETE FROM reading_sessions")
    suspend fun clearSessions()

    @Query("DELETE FROM book_links")
    suspend fun clearBookLinks()

    @Query("DELETE FROM books")
    suspend fun clearBooks()

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertBooks(books: List<BookEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertBookLinks(links: List<BookLinkEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertSessions(sessions: List<ReadingSessionEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertLogs(logs: List<ReadingLogEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertNotes(notes: List<BookNoteEntity>)
}
