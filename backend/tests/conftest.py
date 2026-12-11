import hashlib
import os
import shutil
import sqlite3
import pytest
from sqlalchemy import create_engine, event
from sqlalchemy.orm import sessionmaker
from backend.app.main import app
import backend.app.database.session as db_session_module
import backend.app.services.scheduler_service as scheduler_service_module
from backend.app.database.session import get_db

TEST_DB = "brain_scratch/test_api_runner.db"
ORIGINAL_DB_PATH = "parksmart.db"


def _sha256_file(path: str):
    if not os.path.exists(path):
        return None
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()


def capture_db_integrity_snapshot(db_path: str = ORIGINAL_DB_PATH) -> dict:
    """Capture SHA-256 digests of the SQLite DB and any companion WAL file."""
    return {
        "db": _sha256_file(db_path),
        "wal": _sha256_file(f"{db_path}-wal"),
    }


def verify_db_integrity_unchanged(before_snapshot: dict, db_path: str = ORIGINAL_DB_PATH) -> None:
    """Fail immediately if the original SQLite DB or its WAL file changed."""
    after_snapshot = capture_db_integrity_snapshot(db_path)
    if after_snapshot != before_snapshot:
        raise AssertionError(
            f"Original database '{db_path}' was modified during test execution! "
            f"Before: {before_snapshot}, After: {after_snapshot}"
        )


def clone_sqlite_readonly(src_db_path: str, dst_db_path: str) -> None:
    """Copy a SQLite database into an isolated destination without opening the source in SQLite."""
    shutil.copyfile(src_db_path, dst_db_path)
    src_wal = f"{src_db_path}-wal"
    src_shm = f"{src_db_path}-shm"
    dst_wal = f"{dst_db_path}-wal"
    dst_shm = f"{dst_db_path}-shm"
    if os.path.exists(src_wal) and os.path.getsize(src_wal) > 0:
        shutil.copyfile(src_wal, dst_wal)
    if os.path.exists(src_shm) and os.path.getsize(src_shm) > 0:
        shutil.copyfile(src_shm, dst_shm)

    # Switch the isolated clone out of WAL mode / flush any copied WAL cleanly inside the clone
    dst = sqlite3.connect(dst_db_path)
    try:
        dst.execute("PRAGMA wal_checkpoint(TRUNCATE)")
        dst.execute("PRAGMA journal_mode=DELETE")
    finally:
        dst.close()


@pytest.fixture(scope="session", autouse=True)
def setup_test_db():
    os.makedirs("brain_scratch", exist_ok=True)
    if os.path.exists(TEST_DB):
        try:
            os.remove(TEST_DB)
        except Exception:
            pass

    before_snapshot = capture_db_integrity_snapshot(ORIGINAL_DB_PATH)
    clone_sqlite_readonly(ORIGINAL_DB_PATH, TEST_DB)

    test_engine = create_engine(
        f"sqlite:///{TEST_DB}",
        connect_args={"check_same_thread": False}
    )

    @event.listens_for(test_engine, "connect")
    def _configure_test_sqlite(dbapi_connection, connection_record):
        cursor = dbapi_connection.cursor()
        cursor.execute("PRAGMA busy_timeout=10000")
        cursor.execute("PRAGMA foreign_keys=ON")
        cursor.close()

    TestingSessionLocal = sessionmaker(autocommit=False, autoflush=False, bind=test_engine)

    def override_get_db():
        db = TestingSessionLocal()
        try:
            yield db
        finally:
            db.close()

    orig_session_local = db_session_module.SessionLocal
    orig_engine = db_session_module.engine
    orig_scheduler_session_local = scheduler_service_module.SessionLocal

    db_session_module.SessionLocal = TestingSessionLocal
    db_session_module.engine = test_engine
    scheduler_service_module.SessionLocal = TestingSessionLocal
    app.dependency_overrides[get_db] = override_get_db

    try:
        yield
    finally:
        db_session_module.SessionLocal = orig_session_local
        db_session_module.engine = orig_engine
        scheduler_service_module.SessionLocal = orig_scheduler_session_local
        app.dependency_overrides.clear()
        test_engine.dispose()
        if os.path.exists(TEST_DB):
            try:
                os.remove(TEST_DB)
            except Exception:
                pass
        verify_db_integrity_unchanged(before_snapshot, ORIGINAL_DB_PATH)
