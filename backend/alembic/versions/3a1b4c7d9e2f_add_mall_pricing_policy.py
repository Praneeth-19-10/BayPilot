"""add_mall_pricing_policy

Revision ID: 3a1b4c7d9e2f
Revises: f66049408ad0
Create Date: 2026-11-09

"""
from typing import Sequence, Union
from alembic import op
import sqlalchemy as sa


# revision identifiers, used by Alembic.
revision: str = '3a1b4c7d9e2f'
down_revision: Union[str, None] = 'f66049408ad0'
branch_labels: Union[str, Sequence[str], None] = None
depends_on: Union[str, Sequence[str], None] = None


def upgrade() -> None:
    """Add per-facility overstay pricing and refund policy columns with safe defaults."""
    with op.batch_alter_table('malls', schema=None) as batch_op:
        batch_op.add_column(sa.Column('grace_period_minutes', sa.Integer(), nullable=False, server_default='15'))
        batch_op.add_column(sa.Column('overstay_penalty_rate', sa.Numeric(precision=10, scale=2), nullable=False, server_default='30.00'))
        batch_op.add_column(sa.Column('overstay_interval_minutes', sa.Integer(), nullable=False, server_default='15'))
        batch_op.add_column(sa.Column('currency', sa.String(length=10), nullable=False, server_default='INR'))
        batch_op.add_column(sa.Column('full_refund_cutoff_minutes', sa.Integer(), nullable=False, server_default='60'))
        batch_op.add_column(sa.Column('partial_refund_cutoff_minutes', sa.Integer(), nullable=False, server_default='15'))
        batch_op.add_column(sa.Column('partial_refund_percentage', sa.Numeric(precision=5, scale=2), nullable=False, server_default='50.00'))


def downgrade() -> None:
    """Drop the 7 pricing policy columns and restore malls table to f66049408ad0 state."""
    with op.batch_alter_table('malls', schema=None) as batch_op:
        batch_op.drop_column('partial_refund_percentage')
        batch_op.drop_column('partial_refund_cutoff_minutes')
        batch_op.drop_column('full_refund_cutoff_minutes')
        batch_op.drop_column('currency')
        batch_op.drop_column('overstay_interval_minutes')
        batch_op.drop_column('overstay_penalty_rate')
        batch_op.drop_column('grace_period_minutes')
