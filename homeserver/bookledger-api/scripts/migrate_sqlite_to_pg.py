"""One-time idempotent migration script: SQLite (/app/data/bookledger.db) -> PostgreSQL."""
from __future__ import annotations

import os
import sqlite3
import sys
from pathlib import Path

import psycopg

from app.db import _PG_SCHEMA_STATEMENTS

TABLES: list[tuple[str, list[str], bool]] = [
    ("isbn_cache", ["isbn13", "payload_json", "sources", "updated_at", "expires_at"], False),
    (
        "backup_snapshots",
        ["id", "user_id", "filename", "source_mode", "schema_version", "app_version", "book_count", "size_bytes", "sha256", "created_at"],
        True,
    ),
    (
        "cover_files",
        ["user_id", "cover_key", "filename", "content_type", "size_bytes", "sha256", "updated_at"],
        False,
    ),
    (
        "users",
        ["user_id", "display_name", "token_hash", "token_prefix", "token_plain", "google_email", "is_active", "created_at", "last_used_at"],
        False,
    ),
    ("runtime_settings", ["key", "value", "updated_at"], False),
    (
        "api_logs",
        ["id", "user_id", "method", "path", "status_code", "duration_ms", "client_ip", "detail", "created_at"],
        True,
    ),
    (
        "llm_usage_logs",
        ["id", "user_id", "task_type", "requested_model", "actual_model", "success", "status_code", "duration_ms", "error_text", "created_at"],
        True,
    ),
    (
        "monthly_reports",
        ["user_id", "year_month", "input_hash", "report_json", "model_used", "created_at"],
        False,
    ),
    ("family_shelf_items", ["user_id", "isbn13", "updated_at"], False),
    (
        "registration_requests",
        ["id", "google_email", "google_name", "display_name", "note", "status", "assigned_user_id", "created_at", "updated_at", "reviewed_at"],
        True,
    ),
]


def main() -> int:
    sqlite_path = Path(os.getenv("SQLITE_PATH", "/app/data/bookledger.db"))
    pg_url = os.getenv("DATABASE_URL", "").strip()
    if not pg_url:
        print("ERROR: DATABASE_URL is not set", file=sys.stderr)
        return 1
    if not sqlite_path.exists():
        print(f"ERROR: SQLite file not found: {sqlite_path}", file=sys.stderr)
        return 1

    src = sqlite3.connect(sqlite_path)
    src.row_factory = sqlite3.Row
    with psycopg.connect(pg_url) as dst:
        with dst.cursor() as cur:
            for stmt in _PG_SCHEMA_STATEMENTS:
                cur.execute(stmt)
        dst.commit()

        for table, cols, has_serial_id in TABLES:
            src_rows = src.execute(f"SELECT {', '.join(cols)} FROM {table}").fetchall()
            placeholders = ", ".join(["%s"] * len(cols))
            col_list = ", ".join(cols)
            insert_sql = f"INSERT INTO {table} ({col_list}) VALUES ({placeholders}) ON CONFLICT DO NOTHING"
            with dst.cursor() as cur:
                if src_rows:
                    cur.executemany(insert_sql, [tuple(r[c] for c in cols) for r in src_rows])
                if has_serial_id:
                    cur.execute(
                        f"SELECT setval(pg_get_serial_sequence('{table}', 'id'), "
                        f"COALESCE((SELECT MAX(id) FROM {table}), 1), "
                        f"(SELECT MAX(id) IS NOT NULL FROM {table}))"
                    )
                pg_count = cur.execute(f"SELECT COUNT(*) FROM {table}").fetchone()[0]
            dst.commit()
            print(f"{table}: sqlite={len(src_rows)} -> postgres={pg_count}")
            if pg_count < len(src_rows):
                print(f"ERROR: row count mismatch on {table}", file=sys.stderr)
                return 1
    src.close()
    print("Migration completed successfully.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
