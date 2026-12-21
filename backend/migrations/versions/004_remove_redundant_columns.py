"""Remove legacy user settings and redundant integration-client state.

Revision ID: 004
Revises: 003
"""

import sqlalchemy as sa
from alembic import op

revision = "004"
down_revision = "003"
branch_labels = None
depends_on = None


def upgrade() -> None:
    users = sa.table("users", sa.column("settings", sa.JSON()))
    bind = op.get_bind()
    if bind.dialect.name == "postgresql":
        # Hold the same lock DROP COLUMN needs from before the safety check.
        op.execute(sa.text("LOCK TABLE users IN ACCESS EXCLUSIVE MODE"))

    # On SQLite this write starts the transaction and excludes other writers
    # before we inspect settings. A failed check rolls the update back.
    op.execute(
        sa.text(
            "UPDATE integration_clients SET revoked_at = CURRENT_TIMESTAMP WHERE NOT is_active AND revoked_at IS NULL"
        )
    )
    if any(value != {} for value in bind.scalars(sa.select(users.c.settings))):
        raise RuntimeError("Archive non-empty users.settings values and clear them before upgrading to 004.")

    op.drop_column("integration_clients", "is_active")
    op.drop_column("users", "settings")


def downgrade() -> None:
    op.add_column("users", sa.Column("settings", sa.JSON(), nullable=False, server_default="{}"))
    op.add_column("integration_clients", sa.Column("is_active", sa.Boolean(), nullable=False, server_default=sa.true()))
    op.execute(sa.text("UPDATE integration_clients SET is_active = false WHERE revoked_at IS NOT NULL"))
