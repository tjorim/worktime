"""Backfill legacy unlabeled tasks and templates, then require a label.

Revision ID: 007
Revises: 006
"""

from uuid import uuid4

import sqlalchemy as sa
from alembic import op

revision = "007"
down_revision = "006"
branch_labels = None
depends_on = None

_TABLES = ("time_tracking_tasks", "time_tracking_templates")


def upgrade() -> None:
    bind = op.get_bind()
    owners = bind.scalars(
        sa.text("""
        SELECT user_id FROM time_tracking_tasks WHERE label_id IS NULL
        UNION
        SELECT user_id FROM time_tracking_templates WHERE label_id IS NULL
    """)
    ).all()
    for user_id in owners:
        names = set(
            bind.scalars(
                sa.text("SELECT name FROM labels WHERE user_id = :user_id AND deleted_at IS NULL"),
                {"user_id": user_id},
            )
        )
        name = "Unlabelled"
        suffix = 2
        while name in names:
            name = f"Unlabelled ({suffix})"
            suffix += 1
        label_id = str(uuid4())
        bind.execute(
            sa.text("""
            INSERT INTO labels (id, user_id, name, color, created_at, updated_at, client_updated_at)
            VALUES (:label_id, :user_id, :name, '#808080', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
        """),
            {"user_id": user_id, "label_id": label_id, "name": name},
        )
        for table in _TABLES:
            bind.execute(
                sa.text(f"""
                UPDATE {table}
                SET label_id = :label_id, updated_at = CURRENT_TIMESTAMP
                WHERE user_id = :user_id AND label_id IS NULL
            """),
                {"user_id": user_id, "label_id": label_id},
            )

    for table in _TABLES:
        with op.batch_alter_table(table) as batch:
            batch.alter_column("label_id", existing_type=sa.String(), nullable=False)


def downgrade() -> None:
    # Preserve the assigned labels, which users may have reused or renamed.
    for table in _TABLES:
        with op.batch_alter_table(table) as batch:
            batch.alter_column("label_id", existing_type=sa.String(), nullable=True)
