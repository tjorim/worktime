"""Enforce the existing push endpoint and device token length limits.

Revision ID: 009
Revises: 008
"""

from alembic import op

revision = "009"
down_revision = "008"
branch_labels = None
depends_on = None

_CHECKS = (
    ("push_subscriptions", "ck_push_subscription_endpoint_length", "length(endpoint) BETWEEN 1 AND 2048"),
    ("fcm_device_tokens", "ck_fcm_device_token_length", "length(token) BETWEEN 1 AND 4096"),
)


def upgrade() -> None:
    for table, name, condition in _CHECKS:
        with op.batch_alter_table(table) as batch:
            batch.create_check_constraint(name, condition)


def downgrade() -> None:
    for table, name, _ in reversed(_CHECKS):
        with op.batch_alter_table(table) as batch:
            batch.drop_constraint(name, type_="check")
