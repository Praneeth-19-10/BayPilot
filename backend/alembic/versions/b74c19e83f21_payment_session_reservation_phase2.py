"""b74c19e83f21 – Payment, session, and reservation Phase 2 schema

Revision ID: b74c19e83f21
Revises: 3a1b4c7d9e2f
Create Date: 2026-11-09

Changes
-------
reservations
  + payment_status VARCHAR(50) NOT NULL DEFAULT 'UNKNOWN'
      Backfill: CANCELLED → NOT_APPLICABLE; COMPLETED with verified paid session → PAID
  + gateway_order_id VARCHAR(100) NULL — UNIQUE partial index (WHERE NOT NULL)
  + cancellation_reason VARCHAR(255) NULL
  + refund_amount NUMERIC(10, 2) NOT NULL DEFAULT 0.00

parking_sessions
  + scheduled_start_time DATETIME NULL   — backfilled from reservations.start_time
  + scheduled_end_time   DATETIME NULL   — backfilled from reservations.end_time
  + actual_exit_time     DATETIME NULL   — backfilled from exit_time for COMPLETED sessions
  + overstay_raw_minutes INTEGER NOT NULL DEFAULT 0
  + grace_period_applied_minutes INTEGER NOT NULL DEFAULT 0
  + chargeable_overstay_minutes INTEGER NOT NULL DEFAULT 0
  + overstay_penalty_fee NUMERIC(10, 2) NOT NULL DEFAULT 0.00
  + checkout_payment_status VARCHAR(50) NOT NULL DEFAULT 'NOT_REQUIRED'
  + exit_barrier_status  VARCHAR(50) NOT NULL DEFAULT 'LOCKED'
      Backfill: COMPLETED sessions → 'SIMULATED_OPENED'

payments
  - UNIQUE(session_id) constraint removed (allows OVERSTAY_PENALTY payments per session)
  - session_id altered to nullable (allows INITIAL_RESERVATION payments before session creation)
  + reservation_id       INTEGER NULL (FK to reservations.id ondelete SET NULL)
      Backfill: linked reservation_id from parking_sessions where session_id matches
  + payment_reference    VARCHAR(100) NOT NULL UNIQUE  — copied from transaction_reference
  + payment_purpose      VARCHAR(50)  NOT NULL DEFAULT 'LEGACY_CHECKOUT'
      Backfill: all existing rows → 'LEGACY_CHECKOUT'
  + gateway              VARCHAR(50)  NOT NULL DEFAULT 'SIMULATED'
  + gateway_order_id     VARCHAR(100) NULL
  + gateway_payment_id   VARCHAR(100) NULL
  + failure_reason       TEXT         NULL
  + metadata             TEXT         NULL (JSON blob)

payment_webhooks (new table)
  • event_id    VARCHAR(100) PRIMARY KEY   (Razorpay event UUID from payload.id)
  • gateway     VARCHAR(50)  NOT NULL DEFAULT 'RAZORPAY'
  • event_type  VARCHAR(100) NOT NULL
  • payload     TEXT NOT NULL
  • status      VARCHAR(20)  NOT NULL DEFAULT 'RECEIVED'
  • received_at DATETIME     NOT NULL   (Python datetime — not SQL now())
  • processed_at DATETIME    NULL
  • error_message TEXT       NULL
  • UNIQUE(event_id) — explicit in addition to PK for atomic insert-or-ignore semantics

Downgrade safety
  Rolls back all schema changes.
  Refuses to downgrade if payments table contains multiple rows for the same session_id,
  or if any payment has NULL session_id, because the original schema required UNIQUE(session_id)
  and session_id NOT NULL.

Field name policy
  'payment_purpose' is the canonical field name used in:
    - this migration (payments)
    - SQLAlchemy ORM models (entities.py)
    - Pydantic schemas (schemas.py)
    - application code (parking_service.py, payment_service.py)
    - MOBILE_INTEGRATION_PLAN.md Section 8.4 uses 'payment_purpose'
  The earlier draft field name 'payment_type' is NOT used anywhere.
  'reservations' does NOT contain 'payment_purpose'.
"""

from alembic import op
import sqlalchemy as sa

revision = 'b74c19e83f21'
down_revision = '3a1b4c7d9e2f'
branch_labels = None
depends_on = None

convention = {
    "uq": "uq_%(table_name)s_%(column_0_name)s",
    "fk": "fk_%(table_name)s_%(column_0_name)s_%(referred_table_name)s",
    "pk": "pk_%(table_name)s"
}


def upgrade() -> None:
    # =========================================================================
    # 1. PAYMENTS
    #    Remove UNIQUE(session_id) and make session_id nullable.
    #    Add reservation_id (FK to reservations.id), payment_reference,
    #    payment_purpose, gateway, gateway_order_id, gateway_payment_id,
    #    failure_reason, metadata.
    #    Backfill payment_reference, payment_purpose, gateway, reservation_id.
    # =========================================================================

    # Phase 1a — add columns and drop UNIQUE(session_id)
    with op.batch_alter_table('payments', recreate='always', naming_convention=convention) as batch_op:
        # Explicitly drop UNIQUE(session_id)
        batch_op.drop_constraint('uq_payments_session_id', type_='unique')
        # Allow session_id to be NULL for INITIAL_RESERVATION payments
        batch_op.alter_column('session_id', existing_type=sa.Integer(), nullable=True)
        # Add reservation_id foreign key
        batch_op.add_column(sa.Column('reservation_id', sa.Integer(), nullable=True))
        batch_op.create_foreign_key(
            'fk_payments_reservation_id', 'reservations', ['reservation_id'], ['id'], ondelete='SET NULL'
        )
        batch_op.add_column(sa.Column('payment_reference',  sa.String(100), nullable=True))
        batch_op.add_column(sa.Column(
            'payment_purpose', sa.String(50), nullable=False, server_default='LEGACY_CHECKOUT'
        ))
        batch_op.add_column(sa.Column(
            'gateway', sa.String(50), nullable=False, server_default='SIMULATED'
        ))
        batch_op.add_column(sa.Column('gateway_order_id',   sa.String(100), nullable=True))
        batch_op.add_column(sa.Column('gateway_payment_id', sa.String(100), nullable=True))
        batch_op.add_column(sa.Column('failure_reason',     sa.Text(),      nullable=True))
        batch_op.add_column(sa.Column('metadata',           sa.Text(),      nullable=True))

    # Phase 1b — backfill payment_reference from transaction_reference
    op.execute(sa.text(
        "UPDATE payments SET payment_reference = transaction_reference "
        "WHERE payment_reference IS NULL"
    ))

    # Phase 1c — backfill payment_purpose and gateway for all existing legacy rows
    op.execute(sa.text(
        "UPDATE payments SET payment_purpose = 'LEGACY_CHECKOUT' "
        "WHERE payment_purpose IS NULL OR payment_purpose = 'LEGACY_CHECKOUT'"
    ))
    op.execute(sa.text(
        "UPDATE payments SET gateway = 'SIMULATED' "
        "WHERE gateway IS NULL OR gateway = 'SIMULATED'"
    ))

    # Phase 1d — backfill reservation_id from parking_sessions where session_id is linked
    op.execute(sa.text("""
        UPDATE payments
        SET reservation_id = (
            SELECT reservation_id FROM parking_sessions
            WHERE parking_sessions.id = payments.session_id
        )
        WHERE reservation_id IS NULL AND session_id IS NOT NULL
    """))

    # Phase 1e — enforce NOT NULL on payment_reference
    with op.batch_alter_table('payments', recreate='always', naming_convention=convention) as batch_op:
        batch_op.alter_column('payment_reference', nullable=False)

    # Phase 1f — Indexes on payments
    op.create_index(
        'ix_payments_payment_reference',
        'payments',
        ['payment_reference'],
        unique=True
    )
    op.create_index(
        'ix_payments_reservation_id',
        'payments',
        ['reservation_id'],
        unique=False
    )
    op.create_index(
        'ix_payments_gateway_order_id',
        'payments',
        ['gateway_order_id'],
        unique=False
    )

    # =========================================================================
    # 2. RESERVATIONS
    #    Add payment_status, gateway_order_id, cancellation_reason, refund_amount.
    #    Backfill payment_status per row using verified evidence only.
    #    Partial UNIQUE index on gateway_order_id.
    # =========================================================================
    with op.batch_alter_table('reservations', recreate='always') as batch_op:
        batch_op.add_column(sa.Column(
            'payment_status', sa.String(50), nullable=False, server_default='UNKNOWN'
        ))
        batch_op.add_column(sa.Column('gateway_order_id', sa.String(100), nullable=True))
        batch_op.add_column(sa.Column('cancellation_reason', sa.String(255), nullable=True))
        batch_op.add_column(sa.Column(
            'refund_amount', sa.Numeric(10, 2), nullable=False, server_default='0.00'
        ))

    # Backfill: CANCELLED → NOT_APPLICABLE
    op.execute(sa.text(
        "UPDATE reservations SET payment_status = 'NOT_APPLICABLE' WHERE status = 'CANCELLED'"
    ))

    # Backfill: COMPLETED with a linked session that has payment_status='PAID'
    # and at least one SUCCESS payment → PAID
    op.execute(sa.text("""
        UPDATE reservations
        SET payment_status = 'PAID'
        WHERE status = 'COMPLETED'
          AND id IN (
              SELECT r.id
              FROM reservations r
              JOIN parking_sessions ps ON ps.reservation_id = r.id
              JOIN payments p          ON p.session_id      = ps.id
              WHERE ps.payment_status = 'PAID'
                AND p.status = 'SUCCESS'
          )
    """))

    # Partial UNIQUE index on gateway_order_id — NULL rows excluded from uniqueness
    op.execute(sa.text(
        "CREATE UNIQUE INDEX ix_reservations_gateway_order_id "
        "ON reservations(gateway_order_id) "
        "WHERE gateway_order_id IS NOT NULL"
    ))
    op.create_index(
        'ix_reservations_payment_status',
        'reservations',
        ['payment_status'],
        unique=False
    )

    # =========================================================================
    # 3. PARKING_SESSIONS
    #    Add scheduled_start_time, scheduled_end_time, actual_exit_time,
    #    overstay_raw_minutes, grace_period_applied_minutes,
    #    chargeable_overstay_minutes, overstay_penalty_fee,
    #    checkout_payment_status, exit_barrier_status.
    # =========================================================================
    with op.batch_alter_table('parking_sessions', recreate='always') as batch_op:
        batch_op.add_column(sa.Column('scheduled_start_time', sa.DateTime(), nullable=True))
        batch_op.add_column(sa.Column('scheduled_end_time',   sa.DateTime(), nullable=True))
        batch_op.add_column(sa.Column('actual_exit_time',     sa.DateTime(), nullable=True))
        batch_op.add_column(sa.Column(
            'overstay_raw_minutes', sa.Integer(), nullable=False, server_default='0'
        ))
        batch_op.add_column(sa.Column(
            'grace_period_applied_minutes', sa.Integer(), nullable=False, server_default='0'
        ))
        batch_op.add_column(sa.Column(
            'chargeable_overstay_minutes', sa.Integer(), nullable=False, server_default='0'
        ))
        batch_op.add_column(sa.Column(
            'overstay_penalty_fee', sa.Numeric(10, 2), nullable=False, server_default='0.00'
        ))
        batch_op.add_column(sa.Column(
            'checkout_payment_status', sa.String(50), nullable=False, server_default='NOT_REQUIRED'
        ))
        batch_op.add_column(sa.Column(
            'exit_barrier_status', sa.String(50), nullable=False, server_default='LOCKED'
        ))

    # Backfill scheduled times from parent reservation
    op.execute(sa.text("""
        UPDATE parking_sessions
        SET scheduled_start_time = (
                SELECT start_time FROM reservations
                WHERE id = parking_sessions.reservation_id
            ),
            scheduled_end_time = (
                SELECT end_time FROM reservations
                WHERE id = parking_sessions.reservation_id
            )
        WHERE reservation_id IS NOT NULL
    """))

    # Backfill actual_exit_time from exit_time where completed
    op.execute(sa.text("""
        UPDATE parking_sessions
        SET actual_exit_time = exit_time
        WHERE status = 'COMPLETED' AND exit_time IS NOT NULL AND actual_exit_time IS NULL
    """))

    # Backfill exit_barrier_status:
    #   COMPLETED sessions that actually recorded an exit → SIMULATED_OPENED
    #   Active sessions keep default                      → LOCKED
    op.execute(sa.text(
        "UPDATE parking_sessions "
        "SET exit_barrier_status = 'SIMULATED_OPENED' "
        "WHERE status = 'COMPLETED'"
    ))

    # =========================================================================
    # 4. PAYMENT_WEBHOOKS (new table)
    # =========================================================================
    op.create_table(
        'payment_webhooks',
        sa.Column('event_id',      sa.String(100), primary_key=True, nullable=False),
        sa.Column('gateway',       sa.String(50),  nullable=False, server_default='RAZORPAY'),
        sa.Column('event_type',    sa.String(100), nullable=False),
        sa.Column('payload',       sa.Text(),      nullable=False),
        sa.Column('status',        sa.String(20),  nullable=False, server_default='RECEIVED'),
        sa.Column('received_at',   sa.DateTime(),  nullable=False),
        sa.Column('processed_at',  sa.DateTime(),  nullable=True),
        sa.Column('error_message', sa.Text(),      nullable=True),
        sa.UniqueConstraint('event_id', name='uq_payment_webhooks_event_id'),
    )


def downgrade() -> None:
    conn = op.get_bind()

    # Safety check 1: refuse downgrade if duplicate session payments exist
    dups = conn.execute(sa.text(
        "SELECT session_id, COUNT(*) AS cnt FROM payments "
        "WHERE session_id IS NOT NULL "
        "GROUP BY session_id HAVING cnt > 1"
    )).fetchall()
    if dups:
        raise RuntimeError(
            "Downgrade aborted: payments table contains multiple rows for the same "
            "session_id: %s. "
            "The original schema required UNIQUE(session_id). "
            "Remove duplicate payments manually before downgrading." % list(dups)
        )

    # Safety check 2: refuse downgrade if any payments have NULL session_id
    null_cnt = conn.execute(sa.text(
        "SELECT COUNT(*) FROM payments WHERE session_id IS NULL"
    )).scalar()
    if null_cnt > 0:
        raise RuntimeError(
            "Downgrade aborted: payments table contains %d rows with NULL session_id. "
            "The original schema required session_id NOT NULL." % null_cnt
        )

    # 4. Drop payment_webhooks
    op.drop_table('payment_webhooks')

    # 3. Revert parking_sessions — remove added columns
    with op.batch_alter_table('parking_sessions', recreate='always') as batch_op:
        batch_op.drop_column('exit_barrier_status')
        batch_op.drop_column('checkout_payment_status')
        batch_op.drop_column('overstay_penalty_fee')
        batch_op.drop_column('chargeable_overstay_minutes')
        batch_op.drop_column('grace_period_applied_minutes')
        batch_op.drop_column('overstay_raw_minutes')
        batch_op.drop_column('actual_exit_time')
        batch_op.drop_column('scheduled_end_time')
        batch_op.drop_column('scheduled_start_time')

    # 2. Revert reservations — remove added columns and partial index
    op.execute(sa.text("DROP INDEX IF EXISTS ix_reservations_gateway_order_id"))
    op.execute(sa.text("DROP INDEX IF EXISTS ix_reservations_payment_status"))
    with op.batch_alter_table('reservations', recreate='always') as batch_op:
        batch_op.drop_column('refund_amount')
        batch_op.drop_column('cancellation_reason')
        batch_op.drop_column('gateway_order_id')
        batch_op.drop_column('payment_status')

    # 1. Revert payments — remove added columns and RESTORE UNIQUE(session_id)
    op.drop_index('ix_payments_gateway_order_id', table_name='payments')
    op.drop_index('ix_payments_reservation_id', table_name='payments')
    op.drop_index('ix_payments_payment_reference', table_name='payments')
    with op.batch_alter_table('payments', recreate='always', naming_convention=convention) as batch_op:
        batch_op.drop_constraint('fk_payments_reservation_id', type_='foreignkey')
        batch_op.alter_column('session_id', existing_type=sa.Integer(), nullable=False)
        batch_op.drop_column('metadata')
        batch_op.drop_column('failure_reason')
        batch_op.drop_column('gateway_payment_id')
        batch_op.drop_column('gateway_order_id')
        batch_op.drop_column('gateway')
        batch_op.drop_column('payment_purpose')
        batch_op.drop_column('payment_reference')
        batch_op.drop_column('reservation_id')
        # Restore the original UNIQUE(session_id) constraint
        batch_op.create_unique_constraint('uq_payments_session_id', ['session_id'])
