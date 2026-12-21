"""Store Gantt dependency IDs as an ordered JSON list.

Revision ID: 008
Revises: 007
"""

import sqlalchemy as sa
from alembic import op

revision = "008"
down_revision = "007"
branch_labels = None
depends_on = None

_TASKS = sa.table(
    "gantt_tasks",
    sa.column("id", sa.String()),
    sa.column("dependencies", sa.String()),
    sa.column("dependency_ids", sa.JSON()),
)


def upgrade() -> None:
    op.add_column("gantt_tasks", sa.Column("dependency_ids", sa.JSON(), nullable=False, server_default="[]"))
    bind = op.get_bind()
    rows = bind.execute(sa.select(_TASKS.c.id, _TASKS.c.dependencies).where(_TASKS.c.dependencies.is_not(None))).all()
    for task_id, raw in rows:
        ids = list(dict.fromkeys(part.strip() for part in raw.split(",") if part.strip()))
        bind.execute(_TASKS.update().where(_TASKS.c.id == task_id).values(dependency_ids=ids))
    op.drop_column("gantt_tasks", "dependencies")


def downgrade() -> None:
    op.add_column("gantt_tasks", sa.Column("dependencies", sa.String(), nullable=True))
    bind = op.get_bind()
    for task_id, ids in bind.execute(sa.select(_TASKS.c.id, _TASKS.c.dependency_ids)).all():
        if ids:
            bind.execute(_TASKS.update().where(_TASKS.c.id == task_id).values(dependencies=", ".join(ids)))
    op.drop_column("gantt_tasks", "dependency_ids")
