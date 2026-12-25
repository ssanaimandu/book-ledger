from __future__ import annotations

import json
import time
from pathlib import Path
from typing import Any

import aiosqlite


class Database:
    def __init__(self, db_path: Path, backups_dir: Path, covers_dir: Path) -> None:
        self.db_path = db_path
        self.backups_dir = backups_dir
        self.covers_dir = covers_dir
        self._conn: aiosqlite.Connection | None = None

    async def connect(self) -> None:
        self.db_path.parent.mkdir(parents=True, exist_ok=True)
        self.backups_dir.mkdir(parents=True, exist_ok=True)
        self.covers_dir.mkdir(parents=True, exist_ok=True)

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
            """
        )
        await self._migrate_user_id_columns(conn)
        await conn.commit()
        self._conn = conn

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

    async def close(self) -> None:
        if self._conn is not None:
            await self._conn.close()
            self._conn = None

    @property
    def conn(self) -> aiosqlite.Connection:
        if self._conn is None:
            raise RuntimeError("Database is not connected")
        return self._conn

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
        async with self.conn.execute(
            "SELECT payload_json, expires_at FROM isbn_cache WHERE isbn13 = ?",
            (isbn13,),
        ) as cur:
            row = await cur.fetchone()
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
        await self.conn.execute(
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
        await self.conn.commit()

    async def count_valid_backups(self, user_id: str) -> int:
        async with self.conn.execute(
            "SELECT COUNT(*) AS cnt FROM backup_snapshots WHERE user_id = ? AND book_count > 0",
            (user_id,),
        ) as cur:
            row = await cur.fetchone()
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
        await self.conn.execute(
            """
            INSERT INTO backup_snapshots
                (user_id, filename, source_mode, schema_version, app_version, book_count, size_bytes, sha256, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            """,
            (user_id, filename, source_mode, schema_version, app_version, book_count, size_bytes, sha256, now),
        )
        await self.conn.commit()

        # Prune oldest snapshots strictly within this user's namespace
        async with self.conn.execute(
            "SELECT id, filename FROM backup_snapshots WHERE user_id = ? ORDER BY created_at DESC, id DESC",
            (user_id,),
        ) as cur:
            rows = await cur.fetchall()
        for stale in rows[max_snapshots:]:
            await self.conn.execute("DELETE FROM backup_snapshots WHERE id = ?", (stale["id"],))
            stale_path = self.resolve_backup_path(user_id, stale["filename"])
            if stale_path.exists():
                stale_path.unlink(missing_ok=True)
        if len(rows) > max_snapshots:
            await self.conn.commit()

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
        async with self.conn.execute(
            """
            SELECT user_id, filename, source_mode, schema_version, app_version, book_count, size_bytes, sha256, created_at
            FROM backup_snapshots
            WHERE user_id = ?
            ORDER BY created_at DESC, id DESC
            """,
            (user_id,),
        ) as cur:
            rows = await cur.fetchall()
        return [self._row_to_snapshot(row) for row in rows]

    async def get_latest_backup_snapshot(self, user_id: str) -> dict[str, Any] | None:
        async with self.conn.execute(
            """
            SELECT user_id, filename, source_mode, schema_version, app_version, book_count, size_bytes, sha256, created_at
            FROM backup_snapshots
            WHERE user_id = ?
            ORDER BY created_at DESC, id DESC
            LIMIT 1
            """,
            (user_id,),
        ) as cur:
            row = await cur.fetchone()
        return self._row_to_snapshot(row) if row else None

    async def get_backup_snapshot_by_name(self, user_id: str, filename: str) -> dict[str, Any] | None:
        async with self.conn.execute(
            """
            SELECT user_id, filename, source_mode, schema_version, app_version, book_count, size_bytes, sha256, created_at
            FROM backup_snapshots
            WHERE user_id = ? AND filename = ?
            """,
            (user_id, filename),
        ) as cur:
            row = await cur.fetchone()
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
        await self.conn.execute(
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
        await self.conn.commit()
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
        async with self.conn.execute(
            """
            SELECT user_id, cover_key, filename, content_type, size_bytes, sha256, updated_at
            FROM cover_files
            WHERE user_id = ? AND cover_key = ?
            """,
            (user_id, cover_key),
        ) as cur:
            row = await cur.fetchone()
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
    def _row_to_snapshot(row: aiosqlite.Row) -> dict[str, Any]:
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
