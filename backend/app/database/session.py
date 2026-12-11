from contextlib import contextmanager
from sqlalchemy import create_engine, event, text
from sqlalchemy.orm import sessionmaker, declarative_base, Session
from backend.app.core.config import settings

DATABASE_URL = settings.DATABASE_URL

connect_args = {}
if DATABASE_URL.startswith("sqlite"):
    connect_args = {"check_same_thread": False}

engine = create_engine(
    DATABASE_URL,
    connect_args=connect_args,
    echo=False
)

# Configure SQLite pragmas, WAL mode, busy timeout, and autocommit isolation level safely on connection
if DATABASE_URL.startswith("sqlite"):
    @event.listens_for(engine, "connect")
    def configure_sqlite_connection(dbapi_connection, connection_record):
        # Disable pysqlite implicit transaction management to allow explicit BEGIN IMMEDIATE
        # without nested transaction errors
        dbapi_connection.isolation_level = None
        cursor = dbapi_connection.cursor()
        cursor.execute("PRAGMA journal_mode=WAL")
        cursor.execute("PRAGMA busy_timeout=10000")
        cursor.execute("PRAGMA synchronous=NORMAL")
        cursor.execute("PRAGMA foreign_keys=ON")
        cursor.close()

SessionLocal = sessionmaker(autocommit=False, autoflush=False, bind=engine)
Base = declarative_base()

def get_db():
    db = SessionLocal()
    try:
        yield db
    finally:
        db.close()


@contextmanager
def immediate_transaction(db: Session):
    """
    Acquires SQLite RESERVED write lock immediately via BEGIN IMMEDIATE.
    Guarantees conflict checks and writes occur under an exclusive serialization lock.
    Safely handles SQLAlchemy autobegin on prior SELECT queries.
    Prevents nested transaction errors and protects unrelated caller transactions.
    """
    # 1. Check if this session is already in an active immediate_transaction
    is_nested = getattr(db, "_in_immediate_tx", False)

    # 2. Prevent committing or rolling back unrelated caller-owned modifications (outermost entry only)
    if not is_nested and (db.dirty or db.new or db.deleted):
        raise RuntimeError("Cannot start immediate_transaction: session has uncommitted caller modifications")

    if not is_nested:
        # Check underlying DBAPI transaction state rather than SQLAlchemy session-level autobegin
        conn = db.connection()
        dbapi_conn = conn.connection.dbapi_connection
        is_sqlite = db.bind.dialect.name == "sqlite" if db.bind else False

        if is_sqlite and not getattr(dbapi_conn, "in_transaction", False):
            db.execute(text("BEGIN IMMEDIATE"))

        # Expire cached ORM objects so queries inside the write lock see fresh state
        db.expire_all()
        db._in_immediate_tx = True

    try:
        yield db
        if not is_nested:
            db.commit()
    except Exception:
        if not is_nested:
            db.rollback()
        raise
    finally:
        if not is_nested:
            db._in_immediate_tx = False
