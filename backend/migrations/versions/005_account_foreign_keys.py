"""Cascade user deletion consistently and rename legacy label indexes.

Revision ID: 005
Revises: 004
"""

import sqlalchemy as sa
from alembic import op

revision = "005"
down_revision = "004"
branch_labels = None
depends_on = None

_USER_KEYS = {
    "labels": "time_tracking_labels_user_id_fkey",
    "time_tracking_tasks": "time_tracking_tasks_user_id_fkey",
    "time_tracking_templates": "time_tracking_templates_user_id_fkey",
    "work_locations": "work_locations_user_id_fkey",
}
_INDEX_COLUMNS = (
    ("user_id",),
    ("updated_at",),
    ("deleted_at",),
    ("user_id", "updated_at"),
)


def _change_keys(ondelete: str | None) -> None:
    for table, name in _USER_KEYS.items():
        with op.batch_alter_table(table, naming_convention={"fk": "%(table_name)s_%(column_0_name)s_fkey"}) as batch:
            batch.drop_constraint(name, type_="foreignkey")
            batch.create_foreign_key(name, "users", ["user_id"], ["id"], ondelete=ondelete)


def _rename_indexes(old_prefix: str, new_prefix: str) -> None:
    for columns in _INDEX_COLUMNS:
        suffix = "_".join(columns)
        old = f"{old_prefix}_{suffix}"
        new = f"{new_prefix}_{suffix}"
        if op.get_bind().dialect.name == "postgresql":
            op.execute(sa.text(f"ALTER INDEX {old} RENAME TO {new}"))
        else:
            op.drop_index(old, table_name="labels")
            op.create_index(new, "labels", columns)


def upgrade() -> None:
    _change_keys("CASCADE")
    _rename_indexes("ix_time_tracking_labels", "ix_labels")


def downgrade() -> None:
    _change_keys(None)
    _rename_indexes("ix_labels", "ix_time_tracking_labels")
