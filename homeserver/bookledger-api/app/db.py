from __future__ import annotations

import base64
import hashlib
import json
import sqlite3
import time
from pathlib import Path
from typing import Any, Mapping, Sequence

import aiosqlite

try:
    from cryptography.fernet import Fernet, InvalidToken
except ImportError:  # pragma: no cover
    Fernet = None  # type: ignore[assignment]
    InvalidToken = Exception  # type: ignore[assignment,misc]

try:
    import psycopg
    from psycopg.rows import dict_row
    from psycopg_pool import AsyncConnectionPool
except ImportError:  # pragma: no cover - optional in pure SQLite test environments
    psycopg = None  # type: ignore[assignment]
    dict_row = None  # type: ignore[assignment]
    AsyncConnectionPool = None  # type: ignore[assignment]


class DatabaseIntegrityError(Exception):
    """Backend-agnostic unique/constraint violation error."""


_PG_SCHEMA_STATEMENTS: tuple[str, ...] = (
    """
    CREATE TABLE IF NOT EXISTS isbn_cache (
        isbn13 TEXT PRIMARY KEY,
        payload_json TEXT NOT NULL,
        sources TEXT NOT NULL,
        updated_at BIGINT NOT NULL,
        expires_at BIGINT NOT NULL
    )
    """,
    """
    CREATE TABLE IF NOT EXISTS backup_snapshots (
        id BIGSERIAL PRIMARY KEY,
        user_id TEXT NOT NULL DEFAULT 'default',
        filename TEXT NOT NULL,
        source_mode TEXT NOT NULL DEFAULT 'manual',
        schema_version INTEGER NOT NULL,
        app_version TEXT NOT NULL,
        book_count INTEGER NOT NULL,
        size_bytes BIGINT NOT NULL,
        sha256 TEXT NOT NULL,
        created_at BIGINT NOT NULL,
        UNIQUE(user_id, filename)
    )
    """,
    """
    CREATE TABLE IF NOT EXISTS cover_files (
        user_id TEXT NOT NULL DEFAULT 'default',
        cover_key TEXT NOT NULL,
        filename TEXT NOT NULL,
        content_type TEXT NOT NULL,
        size_bytes BIGINT NOT NULL,
        sha256 TEXT NOT NULL,
        updated_at BIGINT NOT NULL,
        PRIMARY KEY(user_id, cover_key)
    )
    """,
    """
    CREATE TABLE IF NOT EXISTS users (
        user_id TEXT PRIMARY KEY,
        display_name TEXT NOT NULL,
        token_hash TEXT NOT NULL UNIQUE,
        token_prefix TEXT NOT NULL,
        token_plain TEXT,
        google_email TEXT,
        is_active INTEGER NOT NULL DEFAULT 1,
        created_at BIGINT NOT NULL,
        last_used_at BIGINT
    )
    """,
    """
    CREATE TABLE IF NOT EXISTS runtime_settings (
        key TEXT PRIMARY KEY,
        value TEXT NOT NULL,
        updated_at BIGINT NOT NULL
    )
    """,
    """
    CREATE TABLE IF NOT EXISTS api_logs (
        id BIGSERIAL PRIMARY KEY,
        user_id TEXT,
        method TEXT NOT NULL,
        path TEXT NOT NULL,
        status_code INTEGER NOT NULL,
        duration_ms INTEGER NOT NULL,
        client_ip TEXT,
        detail TEXT,
        created_at BIGINT NOT NULL
    )
    """,
    """
    CREATE TABLE IF NOT EXISTS llm_usage_logs (
        id BIGSERIAL PRIMARY KEY,
        user_id TEXT,
        task_type TEXT NOT NULL,
        requested_model TEXT NOT NULL,
        actual_model TEXT,
        success INTEGER NOT NULL,
        status_code INTEGER,
        duration_ms INTEGER NOT NULL,
        error_text TEXT,
        created_at BIGINT NOT NULL
    )
    """,
    """
    CREATE TABLE IF NOT EXISTS monthly_reports (
        user_id TEXT NOT NULL,
        year_month TEXT NOT NULL,
        input_hash TEXT NOT NULL,
        report_json TEXT NOT NULL,
        model_used TEXT NOT NULL,
        created_at BIGINT NOT NULL,
        PRIMARY KEY(user_id, year_month)
    )
    """,
    """
    CREATE TABLE IF NOT EXISTS family_shelf_items (
        user_id TEXT NOT NULL,
        isbn13 TEXT NOT NULL,
        updated_at BIGINT NOT NULL,
        PRIMARY KEY(user_id, isbn13)
    )
    """,
    "CREATE INDEX IF NOT EXISTS idx_family_shelf_isbn ON family_shelf_items(isbn13)",
    """
    CREATE TABLE IF NOT EXISTS registration_requests (
        id BIGSERIAL PRIMARY KEY,
        google_email TEXT NOT NULL UNIQUE,
        google_name TEXT NOT NULL DEFAULT '',
        display_name TEXT NOT NULL DEFAULT '',
        note TEXT NOT NULL DEFAULT '',
        status TEXT NOT NULL DEFAULT 'pending',
        assigned_user_id TEXT,
        created_at BIGINT NOT NULL,
        updated_at BIGINT NOT NULL,
        reviewed_at BIGINT
    )
    """,
)


class Database:
    _TOKEN_ENC_PREFIX = "enc:v1:"

    def __init__(
        self,
        db_path: Path,
        backups_dir: Path,
        covers_dir: Path,
        database_url: str = "",
        token_secret: str = "",
    ) -> None:
        self.db_path = db_path
        self.backups_dir = backups_dir
        self.covers_dir = covers_dir
        self.database_url = database_url.strip()
        self._is_pg = self.database_url.lower().startswith(("postgresql://", "postgres://"))
        self._conn: aiosqlite.Connection | None = None
        self._pg_pool: Any = None
        self._fernet: Any = None
        cleaned_secret = token_secret.strip()
        if cleaned_secret and Fernet is not None:
            key = base64.urlsafe_b64encode(hashlib.sha256(cleaned_secret.encode("utf-8")).digest())
            self._fernet = Fernet(key)

    def _encrypt_token_plain(self, plain: str) -> str:
        if not plain or self._fernet is None:
            return plain
        if plain.startswith(self._TOKEN_ENC_PREFIX):
            return plain
        return self._TOKEN_ENC_PREFIX + self._fernet.encrypt(plain.encode("utf-8")).decode("ascii")

    def _decrypt_token_plain(self, stored: str | None) -> str | None:
        if not stored:
            return stored
        if not stored.startswith(self._TOKEN_ENC_PREFIX):
            return stored
        if self._fernet is None:
            return None
        raw = stored[len(self._TOKEN_ENC_PREFIX):]
        try:
            return self._fernet.decrypt(raw.encode("ascii")).decode("utf-8")
        except InvalidToken:
            return None

    async def _encrypt_existing_user_tokens(self) -> None:
        if self._fernet is None:
            return
        rows = await self._fetchall("SELECT user_id, token_plain FROM users WHERE token_plain IS NOT NULL")
        for row in rows:
            val = row["token_plain"]
            if val and not str(val).startswith(self._TOKEN_ENC_PREFIX):
                enc = self._encrypt_token_plain(str(val))
                await self._execute(
                    "UPDATE users SET token_plain = ? WHERE user_id = ?",
                    (enc, row["user_id"]),
                )

    @property
    def is_postgres(self) -> bool:
        return self._is_pg

    @property
    def is_connected(self) -> bool:
        return self._pg_pool is not None or self._conn is not None

    def _sql(self, query: str) -> str:
        if not self._is_pg:
            return query
        return query.replace("?", "%s")

    async def connect(self) -> None:
        self.backups_dir.mkdir(parents=True, exist_ok=True)
        self.covers_dir.mkdir(parents=True, exist_ok=True)

        if self._is_pg:
            if AsyncConnectionPool is None or psycopg is None:
                raise RuntimeError("psycopg[binary,pool] is required when DATABASE_URL is set")
            pool = AsyncConnectionPool(
                conninfo=self.database_url,
                min_size=1,
                max_size=5,
                open=False,
                kwargs={"row_factory": dict_row},
            )
            await pool.open(wait=True)
            async with pool.connection() as conn:
                for stmt in _PG_SCHEMA_STATEMENTS:
                    await conn.execute(stmt)
                await conn.commit()
            self._pg_pool = pool
            await self._encrypt_existing_user_tokens()
            return

        self.db_path.parent.mkdir(parents=True, exist_ok=True)
        conn = await aiosqlite.connect(self.db_path)
        conn.row_factory = aiosqlite.Row
        await conn.execute("PRAGMA journal_mode = WAL;")
        await conn.execute("PRAGMA busy_timeout = 5000;")
        await conn.executescript(
            """
            CREATE TABLE IF NOT EXISTS isbn_cache (
                isbn13 TEXT PRIMARY KEY,
                payload_json TEXT NOT NULL,
                sources TEXT NOT NULL,
                updated_at INTEGER NOT NULL,
                expires_at INTEGER NOT NULL
            );

            CREATE TABLE IF NOT EXISTS backup_snapshots (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                user_id TEXT NOT NULL DEFAULT 'default',
                filename TEXT NOT NULL,
                source_mode TEXT NOT NULL DEFAULT 'manual',
                schema_version INTEGER NOT NULL,
                app_version TEXT NOT NULL,
                book_count INTEGER NOT NULL,
                size_bytes INTEGER NOT NULL,
                sha256 TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                UNIQUE(user_id, filename)
            );

            CREATE TABLE IF NOT EXISTS cover_files (
                user_id TEXT NOT NULL DEFAULT 'default',
                cover_key TEXT NOT NULL,
                filename TEXT NOT NULL,
                content_type TEXT NOT NULL,
                size_bytes INTEGER NOT NULL,
                sha256 TEXT NOT NULL,
                updated_at INTEGER NOT NULL,
                PRIMARY KEY(user_id, cover_key)
            );

            CREATE TABLE IF NOT EXISTS users (
                user_id TEXT PRIMARY KEY,
                display_name TEXT NOT NULL,
                token_hash TEXT NOT NULL UNIQUE,
                token_prefix TEXT NOT NULL,
                token_plain TEXT,
                google_email TEXT,
                is_active INTEGER NOT NULL DEFAULT 1,
                created_at INTEGER NOT NULL,
                last_used_at INTEGER
            );

            CREATE TABLE IF NOT EXISTS runtime_settings (
                key TEXT PRIMARY KEY,
                value TEXT NOT NULL,
                updated_at INTEGER NOT NULL
            );

            CREATE TABLE IF NOT EXISTS api_logs (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                user_id TEXT,
                method TEXT NOT NULL,
                path TEXT NOT NULL,
                status_code INTEGER NOT NULL,
                duration_ms INTEGER NOT NULL,
                client_ip TEXT,
                detail TEXT,
                created_at INTEGER NOT NULL
            );

            CREATE TABLE IF NOT EXISTS llm_usage_logs (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                user_id TEXT,
                task_type TEXT NOT NULL,
                requested_model TEXT NOT NULL,
                actual_model TEXT,
                success INTEGER NOT NULL,
                status_code INTEGER,
                duration_ms INTEGER NOT NULL,
                error_text TEXT,
                created_at INTEGER NOT NULL
            );

            CREATE TABLE IF NOT EXISTS monthly_reports (
                user_id TEXT NOT NULL,
                year_month TEXT NOT NULL,
                input_hash TEXT NOT NULL,
                report_json TEXT NOT NULL,
                model_used TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                PRIMARY KEY(user_id, year_month)
            );

            CREATE TABLE IF NOT EXISTS family_shelf_items (
                user_id TEXT NOT NULL,
                isbn13 TEXT NOT NULL,
                updated_at INTEGER NOT NULL,
                PRIMARY KEY(user_id, isbn13)
            );

            CREATE INDEX IF NOT EXISTS idx_family_shelf_isbn ON family_shelf_items(isbn13);

            CREATE TABLE IF NOT EXISTS registration_requests (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                google_email TEXT NOT NULL UNIQUE,
                google_name TEXT NOT NULL DEFAULT '',
                display_name TEXT NOT NULL DEFAULT '',
                note TEXT NOT NULL DEFAULT '',
                status TEXT NOT NULL DEFAULT 'pending',
                assigned_user_id TEXT,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL,
                reviewed_at INTEGER
            );
            """
        )
        await self._migrate_user_id_columns(conn)
        await conn.commit()
        self._conn = conn
        await self._encrypt_existing_user_tokens()

    async def _migrate_user_id_columns(self, conn: aiosqlite.Connection) -> None:
        async with conn.execute("PRAGMA table_info(backup_snapshots)") as cur:
            backup_cols = {row["name"] for row in await cur.fetchall()}
        if "user_id" not in backup_cols:
            await conn.execute(
                "ALTER TABLE backup_snapshots ADD COLUMN user_id TEXT NOT NULL DEFAULT 'default'"
            )

        async with conn.execute("PRAGMA table_info(cover_files)") as cur:
            cover_cols = {row["name"] for row in await cur.fetchall()}
        if "user_id" not in cover_cols:
            await conn.execute(
                """
                CREATE TABLE cover_files_new (
                    user_id TEXT NOT NULL DEFAULT 'default',
                    cover_key TEXT NOT NULL,
                    filename TEXT NOT NULL,
                    content_type TEXT NOT NULL,
                    size_bytes INTEGER NOT NULL,
                    sha256 TEXT NOT NULL,
                    updated_at INTEGER NOT NULL,
                    PRIMARY KEY(user_id, cover_key)
                )
                """
            )
            await conn.execute(
                """
                INSERT INTO cover_files_new (user_id, cover_key, filename, content_type, size_bytes, sha256, updated_at)
                SELECT 'default', cover_key, filename, content_type, size_bytes, sha256, updated_at FROM cover_files
                """
            )
            await conn.execute("DROP TABLE cover_files")
            await conn.execute("ALTER TABLE cover_files_new RENAME TO cover_files")

        async with conn.execute("PRAGMA table_info(users)") as cur:
            user_cols = {row["name"] for row in await cur.fetchall()}
        if user_cols and "token_plain" not in user_cols:
            await conn.execute("ALTER TABLE users ADD COLUMN token_plain TEXT")
        if user_cols and "google_email" not in user_cols:
            await conn.execute("ALTER TABLE users ADD COLUMN google_email TEXT")

    async def close(self) -> None:
        if self._pg_pool is not None:
            await self._pg_pool.close()
            self._pg_pool = None
        if self._conn is not None:
            await self._conn.close()
            self._conn = None

    @property
    def conn(self) -> aiosqlite.Connection:
        if self._conn is None:
            raise RuntimeError("SQLite database is not connected")
        return self._conn

    async def _fetchone(self, query: str, params: tuple[Any, ...] = ()) -> Mapping[str, Any] | None:
        if self._is_pg:
            if self._pg_pool is None:
                raise RuntimeError("PostgreSQL pool is not connected")
            async with self._pg_pool.connection() as conn:
                async with conn.cursor() as cur:
                    await cur.execute(self._sql(query), params)
                    return await cur.fetchone()
        async with self.conn.execute(query, params) as cur:
            return await cur.fetchone()

    async def _fetchall(self, query: str, params: tuple[Any, ...] = ()) -> list[Mapping[str, Any]]:
        if self._is_pg:
            if self._pg_pool is None:
                raise RuntimeError("PostgreSQL pool is not connected")
            async with self._pg_pool.connection() as conn:
                async with conn.cursor() as cur:
                    await cur.execute(self._sql(query), params)
                    return list(await cur.fetchall())
        async with self.conn.execute(query, params) as cur:
            return list(await cur.fetchall())

    async def _execute(self, query: str, params: tuple[Any, ...] = ()) -> int:
        if self._is_pg:
            if self._pg_pool is None:
                raise RuntimeError("PostgreSQL pool is not connected")
            try:
                async with self._pg_pool.connection() as conn:
                    async with conn.cursor() as cur:
                        await cur.execute(self._sql(query), params)
                        rowcount = cur.rowcount or 0
                    await conn.commit()
                    return rowcount
            except Exception as exc:
                if psycopg is not None and isinstance(exc, psycopg.errors.IntegrityError):
                    raise DatabaseIntegrityError(str(exc)) from exc
                raise
        try:
            cur = await self.conn.execute(query, params)
            await self.conn.commit()
            return cur.rowcount or 0
        except sqlite3.IntegrityError as exc:
            raise DatabaseIntegrityError(str(exc)) from exc

    async def _executemany(self, query: str, params_seq: Sequence[tuple[Any, ...]]) -> None:
        if not params_seq:
            return
        if self._is_pg:
            if self._pg_pool is None:
                raise RuntimeError("PostgreSQL pool is not connected")
            async with self._pg_pool.connection() as conn:
                async with conn.cursor() as cur:
                    await cur.executemany(self._sql(query), params_seq)
                await conn.commit()
            return
        await self.conn.executemany(query, params_seq)
        await self.conn.commit()

    def user_backups_dir(self, user_id: str) -> Path:
        path = self.backups_dir / user_id
        path.mkdir(parents=True, exist_ok=True)
        return path

    def user_covers_dir(self, user_id: str) -> Path:
        path = self.covers_dir / user_id
        path.mkdir(parents=True, exist_ok=True)
        return path

    def resolve_backup_path(self, user_id: str, filename: str) -> Path:
        scoped = self.backups_dir / user_id / filename
        if scoped.exists():
            return scoped
        if user_id == "default":
            legacy = self.backups_dir / filename
            if legacy.exists():
                return legacy
        return scoped

    def resolve_cover_path(self, user_id: str, filename: str) -> Path:
        scoped = self.covers_dir / user_id / filename
        if scoped.exists():
            return scoped
        if user_id == "default":
            legacy = self.covers_dir / filename
            if legacy.exists():
                return legacy
        return scoped

    async def get_isbn_cache(self, isbn13: str) -> tuple[bool, dict[str, Any] | None]:
        """Returns (hit, payload). payload is None for a cached negative lookup."""
        now = int(time.time())
        row = await self._fetchone(
            "SELECT payload_json, expires_at FROM isbn_cache WHERE isbn13 = ?",
            (isbn13,),
        )
        if row is None or int(row["expires_at"]) <= now:
            return False, None
        parsed = json.loads(row["payload_json"])
        return True, parsed

    async def set_isbn_cache(
        self,
        isbn13: str,
        payload: dict[str, Any] | None,
        sources: list[str],
        ttl_seconds: int,
    ) -> None:
        now = int(time.time())
        await self._execute(
            """
            INSERT INTO isbn_cache (isbn13, payload_json, sources, updated_at, expires_at)
            VALUES (?, ?, ?, ?, ?)
            ON CONFLICT(isbn13) DO UPDATE SET
                payload_json = excluded.payload_json,
                sources = excluded.sources,
                updated_at = excluded.updated_at,
                expires_at = excluded.expires_at
            """,
            (isbn13, json.dumps(payload, ensure_ascii=False), ",".join(sources), now, now + ttl_seconds),
        )

    async def count_valid_backups(self, user_id: str) -> int:
        row = await self._fetchone(
            "SELECT COUNT(*) AS cnt FROM backup_snapshots WHERE user_id = ? AND book_count > 0",
            (user_id,),
        )
        return int(row["cnt"]) if row else 0

    async def insert_backup_snapshot(
        self,
        *,
        user_id: str,
        filename: str,
        source_mode: str,
        schema_version: int,
        app_version: str,
        book_count: int,
        size_bytes: int,
        sha256: str,
        max_snapshots: int,
    ) -> dict[str, Any]:
        now = int(time.time())
        await self._execute(
            """
            INSERT INTO backup_snapshots
                (user_id, filename, source_mode, schema_version, app_version, book_count, size_bytes, sha256, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            """,
            (user_id, filename, source_mode, schema_version, app_version, book_count, size_bytes, sha256, now),
        )

        # Prune oldest snapshots strictly within this user's namespace
        rows = await self._fetchall(
            "SELECT id, filename FROM backup_snapshots WHERE user_id = ? ORDER BY created_at DESC, id DESC",
            (user_id,),
        )
        for stale in rows[max_snapshots:]:
            await self._execute("DELETE FROM backup_snapshots WHERE id = ?", (stale["id"],))
            stale_path = self.resolve_backup_path(user_id, stale["filename"])
            if stale_path.exists():
                stale_path.unlink(missing_ok=True)

        return {
            "userId": user_id,
            "filename": filename,
            "sourceMode": source_mode,
            "schemaVersion": schema_version,
            "appVersion": app_version,
            "bookCount": book_count,
            "sizeBytes": size_bytes,
            "sha256": sha256,
            "createdAt": now,
        }

    async def list_backup_snapshots(self, user_id: str) -> list[dict[str, Any]]:
        rows = await self._fetchall(
            """
            SELECT user_id, filename, source_mode, schema_version, app_version, book_count, size_bytes, sha256, created_at
            FROM backup_snapshots
            WHERE user_id = ?
            ORDER BY created_at DESC, id DESC
            """,
            (user_id,),
        )
        return [self._row_to_snapshot(row) for row in rows]

    async def get_latest_backup_snapshot(self, user_id: str) -> dict[str, Any] | None:
        row = await self._fetchone(
            """
            SELECT user_id, filename, source_mode, schema_version, app_version, book_count, size_bytes, sha256, created_at
            FROM backup_snapshots
            WHERE user_id = ?
            ORDER BY created_at DESC, id DESC
            LIMIT 1
            """,
            (user_id,),
        )
        return self._row_to_snapshot(row) if row else None

    async def get_backup_snapshot_by_name(self, user_id: str, filename: str) -> dict[str, Any] | None:
        row = await self._fetchone(
            """
            SELECT user_id, filename, source_mode, schema_version, app_version, book_count, size_bytes, sha256, created_at
            FROM backup_snapshots
            WHERE user_id = ? AND filename = ?
            """,
            (user_id, filename),
        )
        return self._row_to_snapshot(row) if row else None

    async def upsert_cover_file(
        self,
        *,
        user_id: str,
        cover_key: str,
        filename: str,
        content_type: str,
        size_bytes: int,
        sha256: str,
    ) -> dict[str, Any]:
        now = int(time.time())
        await self._execute(
            """
            INSERT INTO cover_files (user_id, cover_key, filename, content_type, size_bytes, sha256, updated_at)
            VALUES (?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT(user_id, cover_key) DO UPDATE SET
                filename = excluded.filename,
                content_type = excluded.content_type,
                size_bytes = excluded.size_bytes,
                sha256 = excluded.sha256,
                updated_at = excluded.updated_at
            """,
            (user_id, cover_key, filename, content_type, size_bytes, sha256, now),
        )
        return {
            "userId": user_id,
            "coverKey": cover_key,
            "filename": filename,
            "contentType": content_type,
            "sizeBytes": size_bytes,
            "sha256": sha256,
            "updatedAt": now,
        }

    async def get_cover_file(self, user_id: str, cover_key: str) -> dict[str, Any] | None:
        row = await self._fetchone(
            """
            SELECT user_id, cover_key, filename, content_type, size_bytes, sha256, updated_at
            FROM cover_files
            WHERE user_id = ? AND cover_key = ?
            """,
            (user_id, cover_key),
        )
        if row is None:
            return None
        return {
            "userId": row["user_id"],
            "coverKey": row["cover_key"],
            "filename": row["filename"],
            "contentType": row["content_type"],
            "sizeBytes": int(row["size_bytes"]),
            "sha256": row["sha256"],
            "updatedAt": int(row["updated_at"]),
        }

    @staticmethod
    def _row_to_snapshot(row: Mapping[str, Any]) -> dict[str, Any]:
        return {
            "userId": row["user_id"],
            "filename": row["filename"],
            "sourceMode": row["source_mode"],
            "schemaVersion": int(row["schema_version"]),
            "appVersion": row["app_version"],
            "bookCount": int(row["book_count"]),
            "sizeBytes": int(row["size_bytes"]),
            "sha256": row["sha256"],
            "createdAt": int(row["created_at"]),
        }

    # --- Family / DB Users ---

    async def create_user(
        self,
        *,
        user_id: str,
        display_name: str,
        token_hash: str,
        token_prefix: str,
        token_plain: str,
        google_email: str | None = None,
    ) -> dict[str, Any]:
        now = int(time.time())
        clean_email = (google_email or "").strip().lower() or None
        stored_plain = self._encrypt_token_plain(token_plain)
        await self._execute(
            """
            INSERT INTO users (user_id, display_name, token_hash, token_prefix, token_plain, google_email, is_active, created_at, last_used_at)
            VALUES (?, ?, ?, ?, ?, ?, 1, ?, NULL)
            """,
            (user_id, display_name, token_hash, token_prefix, stored_plain, clean_email, now),
        )
        return {
            "userId": user_id,
            "displayName": display_name,
            "tokenPrefix": token_prefix,
            "token": token_plain,
            "googleEmail": clean_email,
            "isActive": True,
            "createdAt": now,
            "lastUsedAt": None,
            "source": "db",
        }

    async def list_users(self) -> list[dict[str, Any]]:
        rows = await self._fetchall(
            """
            SELECT user_id, display_name, token_prefix, token_plain, google_email, is_active, created_at, last_used_at
            FROM users
            ORDER BY created_at ASC, user_id ASC
            """
        )
        return [
            {
                "userId": r["user_id"],
                "displayName": r["display_name"],
                "tokenPrefix": r["token_prefix"],
                "token": self._decrypt_token_plain(r["token_plain"]) or r["token_prefix"],
                "googleEmail": r["google_email"],
                "isActive": bool(r["is_active"]),
                "createdAt": int(r["created_at"]),
                "lastUsedAt": int(r["last_used_at"]) if r["last_used_at"] is not None else None,
                "source": "db",
            }
            for r in rows
        ]

    async def get_user_by_google_email(self, email: str) -> dict[str, Any] | None:
        clean_email = email.strip().lower()
        if not clean_email:
            return None
        row = await self._fetchone(
            """
            SELECT user_id, display_name, token_plain, is_active, google_email
            FROM users
            WHERE LOWER(google_email) = LOWER(?)
            LIMIT 1
            """,
            (clean_email,),
        )
        if row is None:
            return None
        return {
            "userId": row["user_id"],
            "displayName": row["display_name"],
            "tokenPlain": self._decrypt_token_plain(row["token_plain"]),
            "isActive": bool(row["is_active"]),
            "googleEmail": row["google_email"],
        }

    async def update_user_google_email(self, user_id: str, google_email: str | None) -> bool:
        clean_email = (google_email or "").strip().lower() or None
        updated = await self._execute(
            "UPDATE users SET google_email = ? WHERE user_id = ?",
            (clean_email, user_id),
        )
        return updated > 0

    async def get_user_by_token_hash(self, token_hash: str) -> dict[str, Any] | None:
        row = await self._fetchone(
            "SELECT user_id, display_name, is_active FROM users WHERE token_hash = ?",
            (token_hash,),
        )
        if row is None:
            return None
        return {
            "userId": row["user_id"],
            "displayName": row["display_name"],
            "isActive": bool(row["is_active"]),
        }

    async def touch_user_last_used(self, user_id: str) -> None:
        now = int(time.time())
        await self._execute(
            "UPDATE users SET last_used_at = ? WHERE user_id = ?",
            (now, user_id),
        )

    async def update_user_active(self, user_id: str, is_active: bool) -> bool:
        updated = await self._execute(
            "UPDATE users SET is_active = ? WHERE user_id = ?",
            (1 if is_active else 0, user_id),
        )
        return updated > 0

    async def rotate_user_token(
        self, user_id: str, new_token_hash: str, new_prefix: str, new_token_plain: str
    ) -> bool:
        stored_plain = self._encrypt_token_plain(new_token_plain)
        updated = await self._execute(
            "UPDATE users SET token_hash = ?, token_prefix = ?, token_plain = ? WHERE user_id = ?",
            (new_token_hash, new_prefix, stored_plain, user_id),
        )
        return updated > 0

    async def delete_user(self, user_id: str) -> bool:
        deleted = await self._execute("DELETE FROM users WHERE user_id = ?", (user_id,))
        return deleted > 0

    # --- Runtime Settings ---

    async def get_all_runtime_settings(self) -> dict[str, str]:
        rows = await self._fetchall("SELECT key, value FROM runtime_settings")
        return {str(r["key"]): str(r["value"]) for r in rows}

    async def set_runtime_settings(self, values: dict[str, str]) -> None:
        now = int(time.time())
        for key, value in values.items():
            await self._execute(
                """
                INSERT INTO runtime_settings (key, value, updated_at)
                VALUES (?, ?, ?)
                ON CONFLICT(key) DO UPDATE SET
                    value = excluded.value,
                    updated_at = excluded.updated_at
                """,
                (key, value, now),
            )

    async def delete_runtime_setting(self, key: str) -> bool:
        deleted = await self._execute("DELETE FROM runtime_settings WHERE key = ?", (key,))
        return deleted > 0

    # --- Overview / Maintenance ---

    async def get_overview_stats(self) -> dict[str, Any]:
        isbn_row = await self._fetchone("SELECT COUNT(*) AS cnt FROM isbn_cache")
        isbn_count = int(isbn_row["cnt"]) if isbn_row else 0
        b_row = await self._fetchone(
            "SELECT COUNT(*) AS cnt, COALESCE(SUM(size_bytes), 0) AS total_bytes FROM backup_snapshots"
        )
        per_user_rows = await self._fetchall(
            """
            SELECT user_id, COUNT(*) AS cnt, COALESCE(SUM(size_bytes), 0) AS total_bytes, MAX(created_at) AS latest_at
            FROM backup_snapshots
            GROUP BY user_id
            ORDER BY user_id ASC
            """
        )
        cover_row = await self._fetchone("SELECT COUNT(*) AS cnt FROM cover_files")
        cover_count = int(cover_row["cnt"]) if cover_row else 0
        return {
            "isbnCacheCount": isbn_count,
            "backupCount": int(b_row["cnt"]) if b_row else 0,
            "backupTotalBytes": int(b_row["total_bytes"]) if b_row else 0,
            "coverFileCount": cover_count,
            "backupsByUser": [
                {
                    "userId": r["user_id"],
                    "count": int(r["cnt"]),
                    "totalBytes": int(r["total_bytes"]),
                    "latestAt": int(r["latest_at"]) if r["latest_at"] is not None else None,
                }
                for r in per_user_rows
            ],
        }

    async def clear_isbn_cache(self) -> int:
        return await self._execute("DELETE FROM isbn_cache")

    # --- S2: Admin backup browser ---

    async def list_all_backup_snapshots(self, user_id: str | None = None) -> list[dict[str, Any]]:
        if user_id:
            return await self.list_backup_snapshots(user_id)
        rows = await self._fetchall(
            """
            SELECT user_id, filename, source_mode, schema_version, app_version, book_count, size_bytes, sha256, created_at
            FROM backup_snapshots
            ORDER BY created_at DESC, id DESC
            LIMIT 200
            """
        )
        return [self._row_to_snapshot(row) for row in rows]

    async def delete_backup_snapshot(self, user_id: str, filename: str) -> bool:
        deleted = await self._execute(
            "DELETE FROM backup_snapshots WHERE user_id = ? AND filename = ?",
            (user_id, filename),
        )
        path = self.resolve_backup_path(user_id, filename)
        if path.exists():
            path.unlink(missing_ok=True)
        return deleted > 0

    # --- S3: API request logs ---

    async def insert_api_log(
        self,
        *,
        user_id: str | None,
        method: str,
        path: str,
        status_code: int,
        duration_ms: int,
        client_ip: str | None,
        detail: str | None = None,
        max_rows: int = 500,
    ) -> None:
        now = int(time.time())
        await self._execute(
            """
            INSERT INTO api_logs (user_id, method, path, status_code, duration_ms, client_ip, detail, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            """,
            (user_id, method, path, status_code, duration_ms, client_ip, detail, now),
        )
        await self._execute(
            "DELETE FROM api_logs WHERE id NOT IN (SELECT id FROM api_logs ORDER BY id DESC LIMIT ?)",
            (max_rows,),
        )

    async def list_api_logs(
        self,
        limit: int = 100,
        errors_only: bool = False,
        path_prefix: str | None = None,
    ) -> list[dict[str, Any]]:
        clauses: list[str] = []
        params: list[Any] = []
        if errors_only:
            clauses.append("status_code >= 400")
        if path_prefix:
            clauses.append("path LIKE ?")
            params.append(f"{path_prefix}%")
        where = f"WHERE {' AND '.join(clauses)}" if clauses else ""
        params.append(max(1, min(300, limit)))
        rows = await self._fetchall(
            f"""
            SELECT id, user_id, method, path, status_code, duration_ms, client_ip, detail, created_at
            FROM api_logs
            {where}
            ORDER BY id DESC
            LIMIT ?
            """,
            tuple(params),
        )
        return [
            {
                "id": int(r["id"]),
                "userId": r["user_id"],
                "method": r["method"],
                "path": r["path"],
                "statusCode": int(r["status_code"]),
                "durationMs": int(r["duration_ms"]),
                "clientIp": r["client_ip"],
                "detail": r["detail"],
                "createdAt": int(r["created_at"]),
            }
            for r in rows
        ]

    # --- S4: LLM usage stats ---

    async def insert_llm_usage(
        self,
        *,
        user_id: str | None,
        task_type: str,
        requested_model: str,
        actual_model: str | None,
        success: bool,
        status_code: int | None,
        duration_ms: int,
        error_text: str | None = None,
        max_rows: int = 1000,
    ) -> None:
        now = int(time.time())
        await self._execute(
            """
            INSERT INTO llm_usage_logs
                (user_id, task_type, requested_model, actual_model, success, status_code, duration_ms, error_text, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            """,
            (
                user_id,
                task_type,
                requested_model,
                actual_model,
                1 if success else 0,
                status_code,
                duration_ms,
                (error_text or "")[:240] or None,
                now,
            ),
        )
        await self._execute(
            "DELETE FROM llm_usage_logs WHERE id NOT IN (SELECT id FROM llm_usage_logs ORDER BY id DESC LIMIT ?)",
            (max_rows,),
        )

    async def get_llm_usage_stats(self, days: int = 7) -> dict[str, Any]:
        since = int(time.time()) - max(1, min(90, days)) * 86400
        model_rows = await self._fetchall(
            """
            SELECT
                COALESCE(actual_model, requested_model) AS model,
                COUNT(*) AS total,
                SUM(CASE WHEN success = 1 THEN 1 ELSE 0 END) AS ok_count,
                SUM(CASE WHEN status_code = 429 THEN 1 ELSE 0 END) AS rate_limit_count,
                AVG(duration_ms) AS avg_ms
            FROM llm_usage_logs
            WHERE created_at >= ?
            GROUP BY model
            ORDER BY total DESC
            """,
            (since,),
        )
        recent_rows = await self._fetchall(
            """
            SELECT user_id, task_type, requested_model, actual_model, success, status_code, duration_ms, error_text, created_at
            FROM llm_usage_logs
            WHERE created_at >= ?
            ORDER BY id DESC
            LIMIT 25
            """,
            (since,),
        )
        total_calls = sum(int(r["total"]) for r in model_rows)
        return {
            "days": days,
            "totalCalls": total_calls,
            "byModel": [
                {
                    "model": r["model"],
                    "total": int(r["total"]),
                    "successCount": int(r["ok_count"] or 0),
                    "rateLimitCount": int(r["rate_limit_count"] or 0),
                    "avgMs": int(round(float(r["avg_ms"] or 0))),
                }
                for r in model_rows
            ],
            "recent": [
                {
                    "userId": r["user_id"],
                    "taskType": r["task_type"],
                    "requestedModel": r["requested_model"],
                    "actualModel": r["actual_model"],
                    "success": bool(r["success"]),
                    "statusCode": r["status_code"],
                    "durationMs": int(r["duration_ms"]),
                    "errorText": r["error_text"],
                    "createdAt": int(r["created_at"]),
                }
                for r in recent_rows
            ],
        }

    # --- A5: Cached monthly AI reports ---

    async def get_monthly_report(
        self, user_id: str, year_month: str, input_hash: str
    ) -> dict[str, Any] | None:
        row = await self._fetchone(
            """
            SELECT report_json, model_used, created_at
            FROM monthly_reports
            WHERE user_id = ? AND year_month = ? AND input_hash = ?
            """,
            (user_id, year_month, input_hash),
        )
        if row is None:
            return None
        return {
            "report": json.loads(row["report_json"]),
            "modelUsed": row["model_used"],
            "createdAt": int(row["created_at"]),
        }

    async def upsert_monthly_report(
        self,
        *,
        user_id: str,
        year_month: str,
        input_hash: str,
        report: dict[str, Any],
        model_used: str,
    ) -> int:
        now = int(time.time())
        await self._execute(
            """
            INSERT INTO monthly_reports (user_id, year_month, input_hash, report_json, model_used, created_at)
            VALUES (?, ?, ?, ?, ?, ?)
            ON CONFLICT(user_id, year_month) DO UPDATE SET
                input_hash = excluded.input_hash,
                report_json = excluded.report_json,
                model_used = excluded.model_used,
                created_at = excluded.created_at
            """,
            (user_id, year_month, input_hash, json.dumps(report, ensure_ascii=False), model_used, now),
        )
        return now

    # --- N1: Family shared shelf (ISBN + owner only, no ratings) ---

    async def replace_family_shelf(self, user_id: str, isbn13_list: list[str]) -> int:
        now = int(time.time())
        deduped = list(dict.fromkeys(isbn13_list))
        await self._execute("DELETE FROM family_shelf_items WHERE user_id = ?", (user_id,))
        if deduped:
            await self._executemany(
                "INSERT INTO family_shelf_items (user_id, isbn13, updated_at) VALUES (?, ?, ?)",
                [(user_id, isbn, now) for isbn in deduped],
            )
        return len(deduped)

    async def find_family_owners_by_isbn(
        self, isbn13: str, exclude_user_id: str | None = None
    ) -> list[dict[str, str]]:
        if exclude_user_id:
            query = """
                SELECT f.user_id, u.display_name
                FROM family_shelf_items f
                LEFT JOIN users u ON u.user_id = f.user_id
                WHERE f.isbn13 = ? AND f.user_id != ?
                ORDER BY f.updated_at ASC, f.user_id ASC
            """
            params: tuple[Any, ...] = (isbn13, exclude_user_id)
        else:
            query = """
                SELECT f.user_id, u.display_name
                FROM family_shelf_items f
                LEFT JOIN users u ON u.user_id = f.user_id
                WHERE f.isbn13 = ?
                ORDER BY f.updated_at ASC, f.user_id ASC
            """
            params = (isbn13,)
        rows = await self._fetchall(query, params)
        results: list[dict[str, str]] = []
        for row in rows:
            uid = str(row["user_id"])
            display = str(row["display_name"] or "").strip()
            if not display:
                display = "기본 관리자" if uid == "default" else uid
            results.append({"userId": uid, "displayName": display})
        return results

    # --- Google Signup / Registration Requests ---

    @staticmethod
    def _row_to_registration_request(row: Mapping[str, Any]) -> dict[str, Any]:
        return {
            "id": int(row["id"]),
            "googleEmail": row["google_email"],
            "googleName": row["google_name"],
            "displayName": row["display_name"],
            "note": row["note"],
            "status": row["status"],
            "assignedUserId": row["assigned_user_id"],
            "createdAt": int(row["created_at"]),
            "updatedAt": int(row["updated_at"]),
            "reviewedAt": int(row["reviewed_at"]) if row["reviewed_at"] is not None else None,
        }

    async def get_registration_request_by_email(self, email: str) -> dict[str, Any] | None:
        clean_email = email.strip().lower()
        if not clean_email:
            return None
        row = await self._fetchone(
            """
            SELECT id, google_email, google_name, display_name, note, status,
                   assigned_user_id, created_at, updated_at, reviewed_at
            FROM registration_requests
            WHERE LOWER(google_email) = LOWER(?)
            LIMIT 1
            """,
            (clean_email,),
        )
        return self._row_to_registration_request(row) if row else None

    async def get_registration_request_by_id(self, request_id: int) -> dict[str, Any] | None:
        row = await self._fetchone(
            """
            SELECT id, google_email, google_name, display_name, note, status,
                   assigned_user_id, created_at, updated_at, reviewed_at
            FROM registration_requests
            WHERE id = ?
            LIMIT 1
            """,
            (request_id,),
        )
        return self._row_to_registration_request(row) if row else None

    async def upsert_registration_request(
        self,
        *,
        google_email: str,
        google_name: str,
        display_name: str,
        note: str,
    ) -> dict[str, Any]:
        now = int(time.time())
        clean_email = google_email.strip().lower()
        clean_google_name = google_name.strip()[:80]
        clean_display_name = display_name.strip()[:60]
        clean_note = note.strip()[:200]
        await self._execute(
            """
            INSERT INTO registration_requests
                (google_email, google_name, display_name, note, status, assigned_user_id, created_at, updated_at, reviewed_at)
            VALUES (?, ?, ?, ?, 'pending', NULL, ?, ?, NULL)
            ON CONFLICT(google_email) DO UPDATE SET
                google_name = excluded.google_name,
                display_name = excluded.display_name,
                note = excluded.note,
                status = 'pending',
                assigned_user_id = NULL,
                updated_at = excluded.updated_at,
                reviewed_at = NULL
            """,
            (clean_email, clean_google_name, clean_display_name, clean_note, now, now),
        )
        row = await self.get_registration_request_by_email(clean_email)
        assert row is not None
        return row

    async def list_registration_requests(self) -> list[dict[str, Any]]:
        rows = await self._fetchall(
            """
            SELECT id, google_email, google_name, display_name, note, status,
                   assigned_user_id, created_at, updated_at, reviewed_at
            FROM registration_requests
            ORDER BY CASE status WHEN 'pending' THEN 0 ELSE 1 END, updated_at DESC, id DESC
            LIMIT 100
            """
        )
        return [self._row_to_registration_request(r) for r in rows]

    async def count_pending_registration_requests(self) -> int:
        row = await self._fetchone(
            "SELECT COUNT(*) AS cnt FROM registration_requests WHERE status = 'pending'"
        )
        return int(row["cnt"]) if row else 0

    async def mark_registration_request(
        self,
        request_id: int,
        status_value: str,
        assigned_user_id: str | None = None,
    ) -> bool:
        now = int(time.time())
        updated = await self._execute(
            """
            UPDATE registration_requests
            SET status = ?, assigned_user_id = ?, reviewed_at = ?, updated_at = ?
            WHERE id = ?
            """,
            (status_value, assigned_user_id, now, now, request_id),
        )
        return updated > 0

    async def delete_registration_request(self, request_id: int) -> bool:
        deleted = await self._execute(
            "DELETE FROM registration_requests WHERE id = ?",
            (request_id,),
        )
        return deleted > 0
