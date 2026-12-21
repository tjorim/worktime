"""The migration chain must run on SQLite, which the local-dev shortcut in AGENTS.md relies on.

SQLite has no ALTER TABLE ADD CONSTRAINT, so a revision that adds a constraint to an
existing table has to use batch mode. This runs the real chain, not a mock.
"""

from __future__ import annotations

import os
import sqlite3
import subprocess
import sys
from pathlib import Path

import pytest

BACKEND = Path(__file__).resolve().parent.parent.parent


def _alembic(database_url: str, *args: str) -> None:
    result = subprocess.run(
        [sys.executable, "-m", "alembic", *args],
        cwd=BACKEND,
        env={**os.environ, "DATABASE_URL": database_url},
        capture_output=True,
        text=True,
        check=False,
    )
    assert result.returncode == 0, f"alembic {' '.join(args)} failed:\n{result.stderr[-2000:]}"


def test_migrations_upgrade_and_downgrade_on_sqlite(tmp_path):
    database = tmp_path / "migrations.db"
    url = f"sqlite+aiosqlite:///{database}"

    _alembic(url, "upgrade", "head")
    with sqlite3.connect(database) as connection:
        gantt_tasks = connection.execute("SELECT sql FROM sqlite_master WHERE name = 'gantt_tasks'").fetchone()[0]
    assert "ck_gantt_tasks_date_range" in gantt_tasks

    _alembic(url, "downgrade", "base")
    _alembic(url, "upgrade", "head")


def test_cleanup_migrates_existing_rows_and_cascades_account_deletion(tmp_path):
    database = tmp_path / "legacy.db"
    url = f"sqlite+aiosqlite:///{database}"
    _alembic(url, "upgrade", "003")
    with sqlite3.connect(database) as connection:
        connection.executescript("""
            INSERT INTO users (id, username, display_name) VALUES (1, 'owner', 'Owner');
            INSERT INTO labels (id, user_id, name, color)
                VALUES ('existing', 1, 'Unlabelled', '#123456');
            INSERT INTO gantt_tasks (id, user_id, name, start_date, end_date, dependencies, label_id)
                VALUES ('gantt', 1, 'Gantt', '2026-01-01', '2026-01-01', ' a, b,a, ', 'existing');
            INSERT INTO time_tracking_tasks (id, user_id, text, gantt_task_id)
                VALUES ('task', 1, 'Task', 'gantt');
            INSERT INTO time_tracking_templates (id, user_id, text, start_time, stop_time)
                VALUES ('template', 1, 'Template', '09:00', '10:00');
            INSERT INTO work_locations (user_id, date, country_code) VALUES (1, '2026-01-01', 'NL');
            INSERT INTO integration_clients (user_id, name, key_hash, key_preview, is_active)
                VALUES (1, 'Client', 'hash', 'preview', false);
            INSERT INTO cached_holidays (holiday_type, country, year, data, fetched_at)
                VALUES ('public', 'NL', 2026, '[]', '2026-01-01'),
                       ('public', 'NL', 2026, '[1]', '2026-01-02');
        """)

    _alembic(url, "upgrade", "head")
    _alembic(url, "check")
    with sqlite3.connect(database) as connection:
        connection.execute("PRAGMA foreign_keys = ON")
        assert connection.execute("PRAGMA foreign_key_check").fetchall() == []
        label_id, gantt_id = connection.execute("SELECT label_id, gantt_task_id FROM time_tracking_tasks").fetchone()
        assert gantt_id == "gantt"
        assert connection.execute("SELECT label_id FROM time_tracking_templates").fetchone() == (label_id,)
        assert connection.execute("SELECT name FROM labels WHERE id = ?", (label_id,)).fetchone() == ("Unlabelled (2)",)
        assert connection.execute(
            "SELECT json_extract(dependency_ids, '$[0]'), json_array_length(dependency_ids) FROM gantt_tasks"
        ).fetchone() == ("a", 2)
        assert connection.execute("SELECT subdivision, data FROM cached_holidays").fetchall() == [("", "[1]")]
        assert connection.execute("SELECT revoked_at IS NOT NULL FROM integration_clients").fetchone() == (1,)
        connection.execute("DELETE FROM users WHERE id = 1")
        for table in ("labels", "time_tracking_tasks", "time_tracking_templates", "gantt_tasks", "work_locations"):
            assert connection.execute(f"SELECT count(*) FROM {table}").fetchone() == (0,)


def test_cleanup_rejects_nonempty_legacy_settings(tmp_path):
    database = tmp_path / "legacy-settings.db"
    url = f"sqlite+aiosqlite:///{database}"
    _alembic(url, "upgrade", "003")
    with sqlite3.connect(database) as connection:
        connection.execute(
            "INSERT INTO users (username, display_name, settings) VALUES (?, ?, ?)",
            ("owner", "Owner", '{"theme":"dark"}'),
        )

    with pytest.raises(AssertionError, match=r"Archive non-empty users.settings"):
        _alembic(url, "upgrade", "head")
    with sqlite3.connect(database) as connection:
        assert connection.execute("SELECT settings FROM users").fetchone() == ('{"theme":"dark"}',)
