package com.bookledger.data.backup

import com.bookledger.domain.logic.SessionStateRules
import com.bookledger.domain.model.EntryMode
import com.bookledger.domain.model.SessionStatus

object BackupValidator {

    fun validate(
        envelope: BackupEnvelope,
        preserveCoverPaths: Boolean = false
    ): Result<BackupEnvelope> = runCatching {
        require(envelope.formatVersion in 1..BackupEnvelope.CURRENT_FORMAT_VERSION) {
            "지원하지 않는 백업 포맷 버전입니다: ${envelope.formatVersion}"
        }

        val books = envelope.data.books
        val links = envelope.data.bookLinks
        val sessions = envelope.data.readingSessions
        val logs = envelope.data.readingLogs

        ensureUnique("books.id", books.map { it.id })
        ensureUnique("books.uuid", books.map { it.uuid })
        ensureUnique("book_links.id", links.map { it.id })
        ensureUnique("book_links.uuid", links.map { it.uuid })
        ensureUnique("reading_sessions.id", sessions.map { it.id })
        ensureUnique("reading_sessions.uuid", sessions.map { it.uuid })
        ensureUnique("reading_logs.id", logs.map { it.id })
        ensureUnique("reading_logs.uuid", logs.map { it.uuid })

        val bookIds = books.map { it.id }.toSet()
        val sessionIds = sessions.map { it.id }.toSet()

        books.forEach { book ->
            require(book.title.isNotBlank()) { "도서 제목이 비어 있습니다 (id=${book.id})." }
            require(book.author.isNotBlank()) { "저자가 비어 있습니다 (id=${book.id})." }
            require(book.totalPages >= 0) { "총 페이지 수는 0 이상이어야 합니다 (id=${book.id})." }
        }

        links.forEach { link ->
            require(link.bookId in bookIds) { "참조하는 도서가 없습니다 (book_id=${link.bookId})." }
        }

        val activeBooksSeen = mutableSetOf<Long>()
        val normalizedSessions = sessions.map { session ->
            require(session.bookId in bookIds) { "참조하는 도서가 없습니다 (book_id=${session.bookId})." }
            val status = runCatching { SessionStatus.valueOf(session.status) }.getOrElse {
                throw IllegalArgumentException("알 수 없는 세션 상태입니다: ${session.status}")
            }
            val activeBookId = SessionStateRules.computeActiveBookId(status, session.bookId)
            if (activeBookId != null && !activeBooksSeen.add(activeBookId)) {
                throw IllegalArgumentException(
                    "동일 도서에 활성 세션(WISH/READING)이 2개 이상 존재합니다 (book_id=$activeBookId)."
                )
            }
            session.copy(activeBookId = activeBookId)
        }

        ensureUnique(
            "reading_sessions(book_id, session_number)",
            normalizedSessions.map { "${it.bookId}:${it.sessionNumber}" }
        )

        logs.forEach { log ->
            require(log.sessionId in sessionIds) { "참조하는 세션이 없습니다 (session_id=${log.sessionId})." }
            runCatching { EntryMode.valueOf(log.entryMode) }.getOrElse {
                throw IllegalArgumentException("알 수 없는 로그 모드입니다: ${log.entryMode}")
            }
            require(log.deltaPages >= 1) { "delta_pages는 1 이상이어야 합니다 (log_id=${log.id})." }
        }

        val normalizedBooks = books.map { book ->
            book.copy(
                isbn13 = book.isbn13?.takeIf { it.isNotBlank() },
                coverLocalPath = if (preserveCoverPaths) {
                    book.coverLocalPath?.takeIf { it.isNotBlank() }
                } else {
                    null // Reset local cache path on plain JSON restore
                }
            )
        }

        val notes = envelope.data.bookNotes
        ensureUnique("book_notes.id", notes.map { it.id })
        ensureUnique("book_notes.uuid", notes.map { it.uuid })
        notes.forEach { note ->
            require(note.bookId in bookIds) { "참조하는 도서가 없습니다 (book_id=${note.bookId})." }
        }

        envelope.copy(
            data = envelope.data.copy(
                books = normalizedBooks,
                readingSessions = normalizedSessions
            )
        )
    }

    private fun <T> ensureUnique(fieldName: String, values: List<T>) {
        val seen = HashSet<T>(values.size)
        for (value in values) {
            if (!seen.add(value)) {
                throw IllegalArgumentException("중복된 값이 발견되었습니다 ($fieldName: $value).")
            }
        }
    }
}
