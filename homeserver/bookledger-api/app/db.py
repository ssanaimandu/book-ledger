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

            CREATE TABLE IF NOT EXISTS users (
                user_id TEXT PRIMARY KEY,
                display_name TEXT NOT NULL,
                token_hash TEXT NOT NULL UNIQUE,
                token_prefix TEXT NOT NULL,
                token_plain TEXT,
                is_active INTEGER NOT NULL DEFAULT 1,
                created_at INTEGER NOT NULL,
                last_used_at INTEGER
            );

            CREATE TABLE IF NOT EXISTS runtime_settings (
                key TEXT PRIMARY KEY,
                value TEXT NOT NULL,
                updated_at INTEGER NOT NULL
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

        async with conn.execute("PRAGMA table_info(users)") as cur:
            user_cols = {row["name"] for row in await cur.fetchall()}
        if user_cols and "token_plain" not in user_cols:
            await conn.execute("ALTER TABLE users ADD COLUMN token_plain TEXT")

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

    # --- Family / DB Users ---

    async def create_user(
        self,
        *,
        user_id: str,
        display_name: str,
        token_hash: str,
        token_prefix: str,
        token_plain: str,
    ) -> dict[str, Any]:
        now = int(time.time())
        await self.conn.execute(
            """
            INSERT INTO users (user_id, display_name, token_hash, token_prefix, token_plain, is_active, created_at, last_used_at)
            VALUES (?, ?, ?, ?, ?, 1, ?, NULL)
            """,
            (user_id, display_name, token_hash, token_prefix, token_plain, now),
        )
        await self.conn.commit()
        return {
            "userId": user_id,
            "displayName": display_name,
            "tokenPrefix": token_prefix,
            "token": token_plain,
            "isActive": True,
            "createdAt": now,
            "lastUsedAt": None,
            "source": "db",
        }

    async def list_users(self) -> list[dict[str, Any]]:
        async with self.conn.execute(
            """
            SELECT user_id, display_name, token_prefix, token_plain, is_active, created_at, last_used_at
            FROM users
            ORDER BY created_at ASC, user_id ASC
            """
        ) as cur:
            rows = await cur.fetchall()
        return [
            {
                "userId": r["user_id"],
                "displayName": r["display_name"],
                "tokenPrefix": r["token_prefix"],
                "token": r["token_plain"] or r["token_prefix"],
                "isActive": bool(r["is_active"]),
                "createdAt": int(r["created_at"]),
                "lastUsedAt": int(r["last_used_at"]) if r["last_used_at"] is not None else None,
                "source": "db",
            }
            for r in rows
        ]

    async def get_user_by_token_hash(self, token_hash: str) -> dict[str, Any] | None:
        async with self.conn.execute(
            "SELECT user_id, display_name, is_active FROM users WHERE token_hash = ?",
            (token_hash,),
        ) as cur:
            row = await cur.fetchone()
        if row is None:
            return None
        return {
            "userId": row["user_id"],
            "displayName": row["display_name"],
            "isActive": bool(row["is_active"]),
        }

    async def touch_user_last_used(self, user_id: str) -> None:
        now = int(time.time())
        await self.conn.execute(
            "UPDATE users SET last_used_at = ? WHERE user_id = ?",
            (now, user_id),
        )
        await self.conn.commit()

    async def update_user_active(self, user_id: str, is_active: bool) -> bool:
        cur = await self.conn.execute(
            "UPDATE users SET is_active = ? WHERE user_id = ?",
            (1 if is_active else 0, user_id),
        )
        await self.conn.commit()
        return cur.rowcount > 0

    async def rotate_user_token(
        self, user_id: str, new_token_hash: str, new_prefix: str, new_token_plain: str
    ) -> bool:
        cur = await self.conn.execute(
            "UPDATE users SET token_hash = ?, token_prefix = ?, token_plain = ? WHERE user_id = ?",
            (new_token_hash, new_prefix, new_token_plain, user_id),
        )
        await self.conn.commit()
        return cur.rowcount > 0

    async def delete_user(self, user_id: str) -> bool:
        cur = await self.conn.execute("DELETE FROM users WHERE user_id = ?", (user_id,))
        await self.conn.commit()
        return cur.rowcount > 0

    # --- Runtime Settings ---

    async def get_all_runtime_settings(self) -> dict[str, str]:
        async with self.conn.execute("SELECT key, value FROM runtime_settings") as cur:
            rows = await cur.fetchall()
        return {str(r["key"]): str(r["value"]) for r in rows}

    async def set_runtime_settings(self, values: dict[str, str]) -> None:
        now = int(time.time())
        for key, value in values.items():
            await self.conn.execute(
                """
                INSERT INTO runtime_settings (key, value, updated_at)
                VALUES (?, ?, ?)
                ON CONFLICT(key) DO UPDATE SET
                    value = excluded.value,
                    updated_at = excluded.updated_at
                """,
                (key, value, now),
            )
        await self.conn.commit()

    async def delete_runtime_setting(self, key: str) -> bool:
        cur = await self.conn.execute("DELETE FROM runtime_settings WHERE key = ?", (key,))
        await self.conn.commit()
        return cur.rowcount > 0

    # --- Overview / Maintenance ---

    async def get_overview_stats(self) -> dict[str, Any]:
        async with self.conn.execute("SELECT COUNT(*) AS cnt FROM isbn_cache") as cur:
            isbn_count = int((await cur.fetchone())["cnt"])
        async with self.conn.execute(
            "SELECT COUNT(*) AS cnt, COALESCE(SUM(size_bytes), 0) AS total_bytes FROM backup_snapshots"
        ) as cur:
            b_row = await cur.fetchone()
        async with self.conn.execute(
            """
            SELECT user_id, COUNT(*) AS cnt, COALESCE(SUM(size_bytes), 0) AS total_bytes, MAX(created_at) AS latest_at
            FROM backup_snapshots
            GROUP BY user_id
            ORDER BY user_id ASC
            """
        ) as cur:
            per_user_rows = await cur.fetchall()
        async with self.conn.execute("SELECT COUNT(*) AS cnt FROM cover_files") as cur:
            cover_count = int((await cur.fetchone())["cnt"])
        return {
            "isbnCacheCount": isbn_count,
            "backupCount": int(b_row["cnt"]),
            "backupTotalBytes": int(b_row["total_bytes"]),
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
        cur = await self.conn.execute("DELETE FROM isbn_cache")
        await self.conn.commit()
        return cur.rowcount
