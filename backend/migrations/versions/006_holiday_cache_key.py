"""Remove unused holiday-cache language and unify uniqueness across databases.

Revision ID: 006
Revises: 005
"""

import sqlalchemy as sa
from alembic import op

revision = "006"
down_revision = "005"
branch_labels = None
depends_on = None

_KEY = ["holiday_type", "country", "year", "subdivision"]
_TABLE = "cached_holidays"
_CONSTRAINT = "uq_cached_holiday"


def upgrade() -> None:
    # Old language-specific responses are not interchangeable with today's
    # fixed upstream requests. Keep the freshest nationwide/region result.
    op.execute(sa.text("DELETE FROM cached_holidays WHERE language IS NOT NULL"))
    op.execute(
        sa.text("""
        DELETE FROM cached_holidays WHERE id IN (
            SELECT id FROM (
                SELECT id, ROW_NUMBER() OVER (
                    PARTITION BY holiday_type, country, year, COALESCE(subdivision, '')
                    ORDER BY fetched_at DESC, id DESC
                ) AS position
                FROM cached_holidays
            ) AS ranked WHERE position > 1
        )
    """)
    )
    op.execute(sa.text("UPDATE cached_holidays SET subdivision = '' WHERE subdivision IS NULL"))
    with op.batch_alter_table(_TABLE) as batch:
        batch.drop_constraint(_CONSTRAINT, type_="unique")
        batch.drop_column("language")
        batch.alter_column("subdivision", existing_type=sa.String(), nullable=False)
        batch.create_unique_constraint(_CONSTRAINT, _KEY)


def downgrade() -> None:
    with op.batch_alter_table(_TABLE) as batch:
        batch.drop_constraint(_CONSTRAINT, type_="unique")
        batch.add_column(sa.Column("language", sa.String(2), nullable=True))
        batch.alter_column("subdivision", existing_type=sa.String(), nullable=True)
        batch.create_unique_constraint(_CONSTRAINT, [*_KEY, "language"], postgresql_nulls_not_distinct=True)
    op.execute(sa.text("UPDATE cached_holidays SET subdivision = NULL WHERE subdivision = ''"))
