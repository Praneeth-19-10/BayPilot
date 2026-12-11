import os
import tempfile
import threading
import time
from datetime import datetime, timezone
import pytest
from pydantic import ValidationError
from sqlalchemy import create_engine, event, text
from sqlalchemy.exc import OperationalError
from sqlalchemy.orm import sessionmaker

from backend.app.core.config import Settings
from backend.app.database.session import immediate_transaction
from backend.app.schemas.schemas import (
    ReservationResponse,
    PaymentInitiateRequest,
    PaymentInitiateResponse,
    PaymentVerifyRequest,
    PaymentVerifyResponse,
    PaymentHistoryItem,
    PaymentHistoryResponse,
)


class TestRazorpayConfigValidation:
    """Test fail-closed production validation and dev mode flexibility for Razorpay configuration."""

    VALID_LIVE_WEBHOOK_SECRET = "whsec_live_prod_k8s_9948271048591827401928"
    VALID_LIVE_KEY_ID = "rzp_live_99482710485918"
    VALID_LIVE_KEY_SECRET = "live_secret_key_prod_9948271048591827"

    def test_production_rejects_missing_or_empty_key_id(self):
        """Production rejects missing or empty RAZORPAY_KEY_ID."""
        with pytest.raises(ValidationError) as exc_info:
            Settings(
                ENVIRONMENT="production",
                RAZORPAY_WEBHOOK_SECRET=self.VALID_LIVE_WEBHOOK_SECRET,
                RAZORPAY_KEY_ID="",
                RAZORPAY_KEY_SECRET=self.VALID_LIVE_KEY_SECRET,
                RAZORPAY_MODE="live",
            )
        msg = exc_info.value.errors()[0]["msg"]
        assert "RAZORPAY_KEY_ID is required" in msg

    def test_production_rejects_placeholder_key_id(self):
        """Production rejects placeholder RAZORPAY_KEY_ID values."""
        for placeholder in ["your_key_id_here", "placeholder", "change_me"]:
            with pytest.raises(ValidationError) as exc_info:
                Settings(
                    ENVIRONMENT="production",
                    RAZORPAY_WEBHOOK_SECRET=self.VALID_LIVE_WEBHOOK_SECRET,
                    RAZORPAY_KEY_ID=placeholder,
                    RAZORPAY_KEY_SECRET=self.VALID_LIVE_KEY_SECRET,
                    RAZORPAY_MODE="live",
                )
            msg = exc_info.value.errors()[0]["msg"]
            assert "cannot use an insecure placeholder" in msg

    def test_production_rejects_test_key_id(self):
        """Production rejects test key IDs starting with rzp_test_ or containing test."""
        with pytest.raises(ValidationError) as exc_info:
            Settings(
                ENVIRONMENT="production",
                RAZORPAY_WEBHOOK_SECRET=self.VALID_LIVE_WEBHOOK_SECRET,
                RAZORPAY_KEY_ID="rzp_test_dev_local_mock_1234",
                RAZORPAY_KEY_SECRET=self.VALID_LIVE_KEY_SECRET,
                RAZORPAY_MODE="live",
            )
        msg = exc_info.value.errors()[0]["msg"]
        assert "cannot use a test key (rzp_test_*)" in msg

    def test_production_rejects_missing_or_insecure_key_secret(self):
        """Production rejects empty, placeholder, short, or low-entropy key secrets."""
        # Empty
        with pytest.raises(ValidationError) as exc_info1:
            Settings(
                ENVIRONMENT="production",
                RAZORPAY_WEBHOOK_SECRET=self.VALID_LIVE_WEBHOOK_SECRET,
                RAZORPAY_KEY_ID=self.VALID_LIVE_KEY_ID,
                RAZORPAY_KEY_SECRET="",
                RAZORPAY_MODE="live",
            )
        assert "RAZORPAY_KEY_SECRET is required" in exc_info1.value.errors()[0]["msg"]

        # Dev marker token
        with pytest.raises(ValidationError) as exc_info2:
            Settings(
                ENVIRONMENT="production",
                RAZORPAY_WEBHOOK_SECRET=self.VALID_LIVE_WEBHOOK_SECRET,
                RAZORPAY_KEY_ID=self.VALID_LIVE_KEY_ID,
                RAZORPAY_KEY_SECRET="dev_test_key_secret_local_mock_9876",
                RAZORPAY_MODE="live",
            )
        assert "prohibited development marker" in exc_info2.value.errors()[0]["msg"] or "token markers" in exc_info2.value.errors()[0]["msg"]

        # Too short (<16 chars)
        with pytest.raises(ValidationError) as exc_info3:
            Settings(
                ENVIRONMENT="production",
                RAZORPAY_WEBHOOK_SECRET=self.VALID_LIVE_WEBHOOK_SECRET,
                RAZORPAY_KEY_ID=self.VALID_LIVE_KEY_ID,
                RAZORPAY_KEY_SECRET="short_secret",
                RAZORPAY_MODE="live",
            )
        assert "must be at least 16 characters" in exc_info3.value.errors()[0]["msg"]

    def test_production_rejects_test_mode(self):
        """Production rejects RAZORPAY_MODE='test'."""
        with pytest.raises(ValidationError) as exc_info:
            Settings(
                ENVIRONMENT="production",
                RAZORPAY_WEBHOOK_SECRET=self.VALID_LIVE_WEBHOOK_SECRET,
                RAZORPAY_KEY_ID=self.VALID_LIVE_KEY_ID,
                RAZORPAY_KEY_SECRET=self.VALID_LIVE_KEY_SECRET,
                RAZORPAY_MODE="test",
            )
        assert "RAZORPAY_MODE must be set to 'live'" in exc_info.value.errors()[0]["msg"]

    def test_production_accepts_strong_live_configuration(self):
        """Production successfully initializes with verified live credentials."""
        prod_settings = Settings(
            ENVIRONMENT="production",
            RAZORPAY_WEBHOOK_SECRET=self.VALID_LIVE_WEBHOOK_SECRET,
            RAZORPAY_KEY_ID=self.VALID_LIVE_KEY_ID,
            RAZORPAY_KEY_SECRET=self.VALID_LIVE_KEY_SECRET,
            RAZORPAY_MODE="live",
        )
        assert prod_settings.ENVIRONMENT == "production"
        assert prod_settings.RAZORPAY_KEY_ID == self.VALID_LIVE_KEY_ID
        assert prod_settings.RAZORPAY_MODE == "live"

    def test_development_mode_accepts_test_keys_and_secrets(self):
        """Development mode cleanly allows mock/test keys and secrets."""
        dev_settings = Settings(
            ENVIRONMENT="development",
            RAZORPAY_WEBHOOK_SECRET="dev_test_webhook_secret_parksmart_local_5981",
            RAZORPAY_KEY_ID="rzp_test_dev_local_mock_1234",
            RAZORPAY_KEY_SECRET="dev_test_key_secret_local_mock_9876",
            RAZORPAY_MODE="test",
        )
        assert dev_settings.ENVIRONMENT == "development"
        assert dev_settings.RAZORPAY_KEY_ID.startswith("rzp_test_")
        assert dev_settings.RAZORPAY_MODE == "test"


class TestSQLiteWALAndImmediateTransaction:
    """Test SQLite WAL mode pragmas, autobegin handling, immediate_transaction locking, and multi-session serialization."""

    def test_sqlite_connection_pragmas(self, tmp_path):
        """Verify SQLite connection configures WAL mode, busy timeout, and foreign keys."""
        db_path = tmp_path / "pragma_test.db"
        test_engine = create_engine(f"sqlite:///{db_path}", connect_args={"check_same_thread": False})

        @event.listens_for(test_engine, "connect")
        def configure_sqlite(dbapi_connection, _):
            dbapi_connection.isolation_level = None
            cur = dbapi_connection.cursor()
            cur.execute("PRAGMA journal_mode=WAL")
            cur.execute("PRAGMA busy_timeout=10000")
            cur.execute("PRAGMA synchronous=NORMAL")
            cur.execute("PRAGMA foreign_keys=ON")
            cur.close()

        with test_engine.connect() as conn:
            journal_mode = conn.execute(text("PRAGMA journal_mode")).scalar()
            busy_timeout = conn.execute(text("PRAGMA busy_timeout")).scalar()
            foreign_keys = conn.execute(text("PRAGMA foreign_keys")).scalar()

            assert str(journal_mode).upper() == "WAL"
            assert int(busy_timeout) >= 10000
            assert int(foreign_keys) == 1

        test_engine.dispose()

    def test_autobegin_select_reproduction_and_lock_acquisition(self, tmp_path):
        """
        Reproduce the SQLAlchemy autobegin issue:
        1. Open a SQLAlchemy Session.
        2. Execute an ordinary SELECT query (db.in_transaction() becomes True).
        3. Call immediate_transaction(db).
        4. Verify that BEGIN IMMEDIATE IS executed on DBAPI and SQLite RESERVED write lock is acquired.
        """
        db_path = tmp_path / "autobegin_test.db"
        test_engine = create_engine(f"sqlite:///{db_path}", connect_args={"check_same_thread": False})

        @event.listens_for(test_engine, "connect")
        def configure_sqlite(dbapi_connection, _):
            dbapi_connection.isolation_level = None
            cur = dbapi_connection.cursor()
            cur.execute("PRAGMA journal_mode=WAL")
            cur.execute("PRAGMA busy_timeout=10000")
            cur.close()

        with test_engine.connect() as conn:
            conn.execute(text("CREATE TABLE slots (id INT PRIMARY KEY, is_reserved INT)"))
            conn.execute(text("INSERT INTO slots VALUES (1, 0)"))

        TestSession = sessionmaker(bind=test_engine, autocommit=False, autoflush=False)
        db = TestSession()

        # Step A: Execute ordinary SELECT
        row = db.execute(text("SELECT id, is_reserved FROM slots WHERE id = 1")).fetchone()
        assert row[0] == 1
        # SQLAlchemy Session level autobegin has occurred:
        assert db.in_transaction() is True

        # Step B: Underlying DBAPI is NOT in transaction yet (autocommit mode)
        conn = db.connection()
        dbapi_conn = conn.connection.dbapi_connection
        assert dbapi_conn.in_transaction is False

        # Step C: Call immediate_transaction(db)
        with immediate_transaction(db):
            # Verify BEGIN IMMEDIATE was actually executed on the SQLite connection
            assert dbapi_conn.in_transaction is True

            # Step D: Verify SQLite RESERVED write lock is active:
            # Another connection attempting BEGIN IMMEDIATE cannot acquire the lock immediately
            with test_engine.connect() as other_conn:
                other_dbapi = other_conn.connection.dbapi_connection
                cur2 = other_dbapi.cursor()
                cur2.execute("PRAGMA busy_timeout=100")  # short timeout to test contention
                with pytest.raises(Exception) as exc_info:
                    cur2.execute("BEGIN IMMEDIATE")
                assert "database is locked" in str(exc_info.value).lower()
                cur2.close()

            # Execute update inside the protected write lock
            db.execute(text("UPDATE slots SET is_reserved = 1 WHERE id = 1"))

        # Step E: Verify committed and lock released
        assert dbapi_conn.in_transaction is False
        val = db.execute(text("SELECT is_reserved FROM slots WHERE id = 1")).scalar()
        assert val == 1
        db.close()
        test_engine.dispose()

    def test_concurrency_serialization_with_prior_select(self, tmp_path):
        """
        Verify write serialization between two independent SQLAlchemy sessions when both
        perform a SELECT before calling immediate_transaction(db).
        Guarantees that exactly one of two overlapping reservation attempts succeeds,
        and the second worker detects the conflict under the acquired write lock.
        """
        db_path = tmp_path / "concurrency_select_test.db"
        test_engine = create_engine(f"sqlite:///{db_path}", connect_args={"check_same_thread": False})

        @event.listens_for(test_engine, "connect")
        def configure_sqlite(dbapi_connection, _):
            dbapi_connection.isolation_level = None
            cur = dbapi_connection.cursor()
            cur.execute("PRAGMA journal_mode=WAL")
            cur.execute("PRAGMA busy_timeout=5000")  # 5-second queue
            cur.close()

        with test_engine.connect() as conn:
            conn.execute(text("CREATE TABLE slots (id INT PRIMARY KEY, is_reserved INT)"))
            conn.execute(text("INSERT INTO slots VALUES (1, 0)"))

        TestSession = sessionmaker(bind=test_engine, autocommit=False, autoflush=False)
        results = []
        errors = []

        def worker(worker_name: str, hold_duration: float):
            db = TestSession()
            try:
                # 1. Perform a SELECT before immediate_transaction
                slot = db.execute(text("SELECT id, is_reserved FROM slots WHERE id = 1")).fetchone()
                assert slot is not None
                assert db.in_transaction() is True  # SQLAlchemy autobegin active

                # 2. Enter immediate_transaction
                with immediate_transaction(db):
                    # 3. Protected conflict query inside the write lock
                    current_status = db.execute(text("SELECT is_reserved FROM slots WHERE id = 1")).scalar()
                    if current_status == 1:
                        results.append((worker_name, "CONFLICT"))
                        return

                    time.sleep(hold_duration)
                    db.execute(text("UPDATE slots SET is_reserved = 1 WHERE id = 1"))
                    results.append((worker_name, "SUCCESS"))
            except Exception as e:
                errors.append((worker_name, type(e).__name__, str(e)))
            finally:
                db.close()

        # Thread 1 starts first, performs SELECT, enters write lock, sleeps 0.3s, commits.
        # Thread 2 starts 0.05s later, performs SELECT, calls immediate_transaction, waits on busy_timeout.
        # Thread 2 enters after Thread 1 commits, runs conflict query, sees is_reserved=1, records CONFLICT.
        t1 = threading.Thread(target=worker, args=("Worker-1", 0.3))
        t2 = threading.Thread(target=worker, args=("Worker-2", 0.05))

        t1.start()
        time.sleep(0.05)
        t2.start()

        t1.join(timeout=8)
        t2.join(timeout=8)

        assert len(errors) == 0, f"Unexpected concurrency errors: {errors}"
        assert len(results) == 2
        assert ("Worker-1", "SUCCESS") in results
        assert ("Worker-2", "CONFLICT") in results

        # Verify only one reservation occurred
        verify_db = TestSession()
        final_state = verify_db.execute(text("SELECT is_reserved FROM slots WHERE id = 1")).scalar()
        assert final_state == 1
        verify_db.close()
        test_engine.dispose()

    def test_lock_timeout_and_rollback_behavior(self, tmp_path):
        """
        Verify lock timeout and rollback behavior:
        When a lock is held beyond busy_timeout, waiting session fails with OperationalError,
        and aborted transaction rolls back cleanly without persisting corrupt state.
        """
        db_path = tmp_path / "timeout_test.db"
        test_engine = create_engine(f"sqlite:///{db_path}", connect_args={"check_same_thread": False})

        @event.listens_for(test_engine, "connect")
        def configure_sqlite(dbapi_connection, _):
            dbapi_connection.isolation_level = None
            cur = dbapi_connection.cursor()
            cur.execute("PRAGMA journal_mode=WAL")
            cur.execute("PRAGMA busy_timeout=300")  # 300ms busy timeout
            cur.close()

        with test_engine.connect() as conn:
            conn.execute(text("CREATE TABLE lock_data (id INT PRIMARY KEY, val TEXT)"))
            conn.execute(text("INSERT INTO lock_data VALUES (1, 'initial')"))

        TestSession = sessionmaker(bind=test_engine, autocommit=False, autoflush=False)
        timeout_errors = []

        def lock_holder():
            db = TestSession()
            with immediate_transaction(db):
                time.sleep(0.7)  # Holds lock for 700ms (exceeds 300ms timeout)
            db.close()

        def timeout_waiter():
            time.sleep(0.05)
            db = TestSession()
            try:
                db.execute(text("SELECT 1"))
                with immediate_transaction(db):
                    db.execute(text("UPDATE lock_data SET val = 'corrupted' WHERE id = 1"))
            except OperationalError as e:
                timeout_errors.append(type(e).__name__)
            finally:
                db.close()

        th1 = threading.Thread(target=lock_holder)
        th2 = threading.Thread(target=timeout_waiter)

        th1.start()
        th2.start()

        th1.join(timeout=5)
        th2.join(timeout=5)

        assert len(timeout_errors) == 1
        assert timeout_errors[0] == "OperationalError"

        # Verify rollback preserved 'initial' value
        check_db = TestSession()
        assert check_db.execute(text("SELECT val FROM lock_data WHERE id = 1")).scalar() == "initial"
        check_db.close()
        test_engine.dispose()

    def test_immediate_transaction_handles_nested_calls_without_error(self, tmp_path):
        """Verify nested calls to immediate_transaction do not raise nested transaction errors."""
        db_path = tmp_path / "nested_tx.db"
        test_engine = create_engine(f"sqlite:///{db_path}", connect_args={"check_same_thread": False})

        @event.listens_for(test_engine, "connect")
        def configure_sqlite(dbapi_connection, _):
            dbapi_connection.isolation_level = None

        with test_engine.connect() as conn:
            conn.execute(text("CREATE TABLE nested_tx (id INTEGER PRIMARY KEY, val TEXT)"))

        TestSession = sessionmaker(bind=test_engine, autocommit=False, autoflush=False)
        db = TestSession()

        # Prior SELECT
        db.execute(text("SELECT 1"))

        # Outer immediate_transaction wraps an inner immediate_transaction
        with immediate_transaction(db):
            db.execute(text("INSERT INTO nested_tx (id, val) VALUES (1, 'outer')"))
            with immediate_transaction(db):
                db.execute(text("INSERT INTO nested_tx (id, val) VALUES (2, 'inner')"))

        db.close()

        db_check = TestSession()
        count = db_check.execute(text("SELECT COUNT(*) FROM nested_tx")).scalar()
        assert count == 2
        db_check.close()
        test_engine.dispose()

    def test_nested_helper_after_db_add(self, tmp_path):
        """Verify nested immediate_transaction succeeds when outer transaction performed db.add() (db.new is non-empty)."""
        from backend.app.models.entities import Base, ParkingSlot

        db_path = tmp_path / "nested_add_test.db"
        test_engine = create_engine(f"sqlite:///{db_path}", connect_args={"check_same_thread": False})

        @event.listens_for(test_engine, "connect")
        def configure_sqlite(dbapi_connection, _):
            dbapi_connection.isolation_level = None

        Base.metadata.create_all(test_engine)
        TestSession = sessionmaker(bind=test_engine, autocommit=False, autoflush=False)
        db = TestSession()

        with immediate_transaction(db):
            # Outer adds entity 1
            slot1 = ParkingSlot(id=101, floor_id=1, slot_code="F1-N01", physical_status="AVAILABLE", is_active=True)
            db.add(slot1)
            assert slot1 in db.new

            # Nested immediate_transaction must NOT raise RuntimeError
            with immediate_transaction(db):
                slot2 = ParkingSlot(id=102, floor_id=1, slot_code="F1-N02", physical_status="AVAILABLE", is_active=True)
                db.add(slot2)
                assert slot2 in db.new

        # Verify outer commit persisted both entities
        assert getattr(db, "_in_immediate_tx", False) is False
        db.close()

        verify_db = TestSession()
        saved1 = verify_db.query(ParkingSlot).filter(ParkingSlot.id == 101).first()
        saved2 = verify_db.query(ParkingSlot).filter(ParkingSlot.id == 102).first()
        assert saved1 is not None and saved1.slot_code == "F1-N01"
        assert saved2 is not None and saved2.slot_code == "F1-N02"
        verify_db.close()
        test_engine.dispose()

    def test_nested_helper_after_modifying_existing_orm_object(self, tmp_path):
        """Verify nested immediate_transaction succeeds when outer transaction modified an entity (db.dirty is non-empty)."""
        from backend.app.models.entities import Base, ParkingSlot

        db_path = tmp_path / "nested_dirty_test.db"
        test_engine = create_engine(f"sqlite:///{db_path}", connect_args={"check_same_thread": False})

        @event.listens_for(test_engine, "connect")
        def configure_sqlite(dbapi_connection, _):
            dbapi_connection.isolation_level = None

        Base.metadata.create_all(test_engine)
        TestSession = sessionmaker(bind=test_engine, autocommit=False, autoflush=False)

        # Pre-seed one slot
        init_db = TestSession()
        slot = ParkingSlot(id=201, floor_id=1, slot_code="F1-D01", physical_status="AVAILABLE", is_active=True)
        init_db.add(slot)
        init_db.commit()
        init_db.close()

        # Run test with modification in outer before entering nested
        db = TestSession()
        with immediate_transaction(db):
            loaded = db.query(ParkingSlot).filter(ParkingSlot.id == 201).first()
            assert loaded is not None
            # Mutate in outer -> puts loaded in db.dirty
            loaded.physical_status = "OCCUPIED"
            assert loaded in db.dirty

            # Nested immediate_transaction must NOT raise RuntimeError
            with immediate_transaction(db):
                assert getattr(db, "_in_immediate_tx", False) is True
                loaded.slot_code = "F1-D01-RENAMED"

        assert getattr(db, "_in_immediate_tx", False) is False
        db.close()

        verify_db = TestSession()
        updated = verify_db.query(ParkingSlot).filter(ParkingSlot.id == 201).first()
        assert updated.physical_status == "OCCUPIED"
        assert updated.slot_code == "F1-D01-RENAMED"
        verify_db.close()
        test_engine.dispose()

    def test_nested_exception_propagates_and_rolls_back_all(self, tmp_path):
        """Verify that an exception in a nested immediate_transaction rolls back all outer and inner modifications."""
        from backend.app.models.entities import Base, ParkingSlot

        db_path = tmp_path / "nested_abort_test.db"
        test_engine = create_engine(f"sqlite:///{db_path}", connect_args={"check_same_thread": False})

        @event.listens_for(test_engine, "connect")
        def configure_sqlite(dbapi_connection, _):
            dbapi_connection.isolation_level = None

        Base.metadata.create_all(test_engine)
        TestSession = sessionmaker(bind=test_engine, autocommit=False, autoflush=False)
        db = TestSession()

        with pytest.raises(ValueError) as exc_info:
            with immediate_transaction(db):
                # Outer adds slot 301
                slot1 = ParkingSlot(id=301, floor_id=1, slot_code="F1-A301", physical_status="AVAILABLE", is_active=True)
                db.add(slot1)

                with immediate_transaction(db):
                    # Inner adds slot 302 and aborts
                    slot2 = ParkingSlot(id=302, floor_id=1, slot_code="F1-A302", physical_status="AVAILABLE", is_active=True)
                    db.add(slot2)
                    raise ValueError("Nested failure in inner block")

        assert "Nested failure in inner block" in str(exc_info.value)
        # Verify _in_immediate_tx is reset cleanly after failure
        assert getattr(db, "_in_immediate_tx", False) is False
        db.close()

        # Verify NEITHER slot301 NOR slot302 is persisted (both rolled back)
        verify_db = TestSession()
        assert verify_db.query(ParkingSlot).filter(ParkingSlot.id == 301).first() is None
        assert verify_db.query(ParkingSlot).filter(ParkingSlot.id == 302).first() is None
        verify_db.close()
        test_engine.dispose()

    def test_successful_outer_transaction_followed_by_session_reuse(self, tmp_path):
        """Verify that after a successful immediate_transaction, the same Session remains fully usable."""
        from backend.app.models.entities import Base, ParkingSlot

        db_path = tmp_path / "reuse_test.db"
        test_engine = create_engine(f"sqlite:///{db_path}", connect_args={"check_same_thread": False})

        @event.listens_for(test_engine, "connect")
        def configure_sqlite(dbapi_connection, _):
            dbapi_connection.isolation_level = None

        Base.metadata.create_all(test_engine)
        TestSession = sessionmaker(bind=test_engine, autocommit=False, autoflush=False)
        db = TestSession()

        # 1. First transaction with nested call
        with immediate_transaction(db):
            s1 = ParkingSlot(id=401, floor_id=1, slot_code="F1-R01", physical_status="AVAILABLE", is_active=True)
            db.add(s1)
            with immediate_transaction(db):
                s2 = ParkingSlot(id=402, floor_id=1, slot_code="F1-R02", physical_status="AVAILABLE", is_active=True)
                db.add(s2)

        # Guard reset
        assert getattr(db, "_in_immediate_tx", False) is False

        # 2. Reuse same session for read
        r1 = db.query(ParkingSlot).filter(ParkingSlot.id == 401).first()
        assert r1 is not None and r1.slot_code == "F1-R01"

        # 3. Reuse same session for second immediate_transaction
        with immediate_transaction(db):
            s3 = ParkingSlot(id=403, floor_id=1, slot_code="F1-R03", physical_status="AVAILABLE", is_active=True)
            db.add(s3)

        assert getattr(db, "_in_immediate_tx", False) is False

        # Verify all 3 persisted
        count = db.query(ParkingSlot).count()
        assert count == 3
        db.close()
        test_engine.dispose()

    def test_uncommitted_caller_modifications_rejected(self, tmp_path):
        """Verify that immediate_transaction rejects sessions with uncommitted caller modifications."""
        db_path = tmp_path / "uncommitted_test.db"
        test_engine = create_engine(f"sqlite:///{db_path}", connect_args={"check_same_thread": False})

        @event.listens_for(test_engine, "connect")
        def configure_sqlite(dbapi_connection, _):
            dbapi_connection.isolation_level = None

        TestSession = sessionmaker(bind=test_engine, autocommit=False, autoflush=False)
        db = TestSession()

        # Simulate caller dirty object
        from backend.app.models.entities import ParkingSlot
        slot = ParkingSlot(id=999, floor_id=1, slot_code="TEST-DIRTY", physical_status="AVAILABLE", is_active=True)
        db.add(slot)
        assert slot in db.new

        with pytest.raises(RuntimeError) as exc_info:
            with immediate_transaction(db):
                pass
        assert "uncommitted caller modifications" in str(exc_info.value)
        db.close()
        test_engine.dispose()


class TestPaymentSchemasAndQRMasking:
    """Test payment initiation/verification schemas and ReservationResponse QR masking."""

    def test_payment_initiate_request_ignores_client_amount(self):
        """PaymentInitiateRequest only takes reservation_id and payment_purpose (no client amount)."""
        req = PaymentInitiateRequest(reservation_id=42)
        assert req.reservation_id == 42
        assert req.payment_purpose == "INITIAL_RESERVATION"
        assert "amount" not in PaymentInitiateRequest.model_fields

    def test_payment_initiate_response_structure(self):
        """PaymentInitiateResponse formats paise integer, rupee string, and metadata."""
        now = datetime.now(timezone.utc)
        resp = PaymentInitiateResponse(
            order_id="order_mock_test_1234",
            amount_paise=24000,
            amount_rupees="240.00",
            currency="INR",
            razorpay_key_id="rzp_test_mock_1234",
            reservation_id=10,
            reservation_code="RES-10-TEST",
            expires_at=now,
        )
        assert resp.amount_paise == 24000
        assert resp.amount_rupees == "240.00"
        assert resp.currency == "INR"
        assert resp.reservation_code == "RES-10-TEST"

    def test_payment_verify_schemas(self):
        """PaymentVerifyRequest and Response validation."""
        req = PaymentVerifyRequest(
            razorpay_order_id="order_123",
            razorpay_payment_id="pay_456",
            razorpay_signature="sig_789"
        )
        assert req.razorpay_order_id == "order_123"

        now = datetime.now(timezone.utc)
        resp = PaymentVerifyResponse(
            status="SUCCESS",
            payment_status="SUCCESS",
            reservation_id=1,
            reservation_code="RES-001",
            qr_token="FASTPASS-ABCDEF123456",
            slot_code="F1-A01",
            start_time=now,
            end_time=now,
        )
        assert resp.status == "SUCCESS"
        assert resp.qr_token == "FASTPASS-ABCDEF123456"

    def test_payment_history_schemas(self):
        """PaymentHistoryItem and PaymentHistoryResponse serialization."""
        now = datetime.now(timezone.utc)
        item = PaymentHistoryItem(
            id=1,
            payment_reference="PAY-2026-001",
            payment_purpose="INITIAL_RESERVATION",
            amount=150.0,
            currency="INR",
            gateway="RAZORPAY",
            gateway_order_id="order_123",
            gateway_payment_id="pay_123",
            status="SUCCESS",
            payment_time=now,
            reservation_id=5,
            reservation_code="RES-005",
        )
        history = PaymentHistoryResponse(items=[item], total=1)
        assert history.total == 1
        assert history.items[0].payment_reference == "PAY-2026-001"

    def test_qr_masking_for_failed_reservation(self):
        """ReservationResponse masks qr_token to None when status is FAILED."""
        now = datetime.now(timezone.utc)
        res = ReservationResponse(
            id=10,
            reservation_code="RES-FAILED-01",
            user_id=1,
            slot_id=2,
            slot_code="F1-A02",
            floor_code="L1",
            mall_name="Phoenix Marketcity",
            vehicle_id=None,
            vehicle_plate="KA01AB1234",
            start_time=now,
            end_time=now,
            status="FAILED",
            payment_status="PAID",
            qr_token="FASTPASS-SHOULD-BE-MASKED",
            total_amount=120.0,
            created_at=now,
        )
        assert res.qr_token is None

    def test_qr_masking_for_cancelled_reservation(self):
        """ReservationResponse masks qr_token to None when status is CANCELLED."""
        now = datetime.now(timezone.utc)
        res = ReservationResponse(
            id=11,
            reservation_code="RES-CANCELLED-02",
            user_id=1,
            slot_id=2,
            slot_code="F1-A02",
            floor_code="L1",
            mall_name="Phoenix Marketcity",
            vehicle_id=None,
            vehicle_plate="KA01AB1234",
            start_time=now,
            end_time=now,
            status="CANCELLED",
            payment_status="NOT_APPLICABLE",
            qr_token="FASTPASS-SHOULD-BE-MASKED",
            total_amount=120.0,
            created_at=now,
        )
        assert res.qr_token is None

    def test_qr_masking_for_pending_payment_reservation(self):
        """ReservationResponse masks qr_token to None when status is PENDING_PAYMENT."""
        now = datetime.now(timezone.utc)
        res = ReservationResponse(
            id=12,
            reservation_code="RES-PENDING-03",
            user_id=1,
            slot_id=2,
            slot_code="F1-A02",
            floor_code="L1",
            mall_name="Phoenix Marketcity",
            vehicle_id=None,
            vehicle_plate="KA01AB1234",
            start_time=now,
            end_time=now,
            status="PENDING_PAYMENT",
            payment_status="PENDING",
            qr_token="UNPAID_550e8400-e29b-41d4-a716-446655440000",
            total_amount=120.0,
            created_at=now,
        )
        assert res.qr_token is None

    def test_qr_masking_for_confirmed_but_unpaid_reservation(self):
        """ReservationResponse masks qr_token to None when status is CONFIRMED but payment_status is UNKNOWN or PENDING."""
        now = datetime.now(timezone.utc)
        # UNKNOWN payment_status
        res1 = ReservationResponse(
            id=13,
            reservation_code="RES-CONF-UNPAID-04",
            user_id=1,
            slot_id=3,
            slot_code="F1-A03",
            floor_code="L1",
            mall_name="Phoenix Marketcity",
            vehicle_id=None,
            vehicle_plate="KA01AB1234",
            start_time=now,
            end_time=now,
            status="CONFIRMED",
            payment_status="UNKNOWN",
            qr_token="FASTPASS-UNPAID-CONFIRMED",
            total_amount=120.0,
            created_at=now,
        )
        assert res1.qr_token is None

        # PENDING payment_status
        res2 = ReservationResponse(
            id=14,
            reservation_code="RES-CONF-PENDING-05",
            user_id=1,
            slot_id=3,
            slot_code="F1-A03",
            floor_code="L1",
            mall_name="Phoenix Marketcity",
            vehicle_id=None,
            vehicle_plate="KA01AB1234",
            start_time=now,
            end_time=now,
            status="CONFIRMED",
            payment_status="PENDING",
            qr_token="FASTPASS-PENDING-CONFIRMED",
            total_amount=120.0,
            created_at=now,
        )
        assert res2.qr_token is None

    def test_qr_masking_for_confirmed_paid_with_sentinel_token(self):
        """ReservationResponse masks qr_token to None if qr_token begins with UNPAID_, even if status is CONFIRMED."""
        now = datetime.now(timezone.utc)
        res = ReservationResponse(
            id=15,
            reservation_code="RES-SENTINEL-06",
            user_id=1,
            slot_id=4,
            slot_code="F1-A04",
            floor_code="L1",
            mall_name="Phoenix Marketcity",
            vehicle_id=None,
            vehicle_plate="KA01AB1234",
            start_time=now,
            end_time=now,
            status="CONFIRMED",
            payment_status="PAID",
            qr_token="UNPAID_661e8400-e29b-41d4-a716-446655440000",
            total_amount=120.0,
            created_at=now,
        )
        assert res.qr_token is None

    def test_reservation_response_preserves_confirmed_and_paid_fastpass_token(self):
        """ReservationResponse strictly preserves qr_token only when status is CONFIRMED and payment_status is PAID."""
        now = datetime.now(timezone.utc)
        fastpass_token = "FASTPASS-CONFIRMED-PAID-994827"
        res = ReservationResponse(
            id=16,
            reservation_code="RES-CONF-PAID-07",
            user_id=1,
            slot_id=5,
            slot_code="F1-A05",
            floor_code="L1",
            mall_name="Phoenix Marketcity",
            vehicle_id=None,
            vehicle_plate="KA01AB1234",
            start_time=now,
            end_time=now,
            status="CONFIRMED",
            payment_status="PAID",
            qr_token=fastpass_token,
            total_amount=120.0,
            created_at=now,
        )
        assert res.qr_token == fastpass_token
