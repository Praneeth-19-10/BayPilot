import hashlib
import os
import pytest

import ai.mapping_loader as mapping_loader_module

ORIGINAL_DB_PATH = "parksmart.db"


def _sha256_file(path: str):
    if not os.path.exists(path):
        return None
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()


@pytest.fixture(scope="session", autouse=True)
def guard_original_db_in_ai_tests():
    before = {
        "db": _sha256_file(ORIGINAL_DB_PATH),
        "wal": _sha256_file(f"{ORIGINAL_DB_PATH}-wal"),
    }

    orig_default_ro = mapping_loader_module._default_readonly_session

    def _forbid_uninjected_prod_db():
        raise AssertionError(
            "AI tests must inject an isolated scratch/in-memory db_session_factory instead of opening parksmart.db"
        )

    mapping_loader_module._default_readonly_session = _forbid_uninjected_prod_db
    try:
        yield
    finally:
        mapping_loader_module._default_readonly_session = orig_default_ro
        after = {
            "db": _sha256_file(ORIGINAL_DB_PATH),
            "wal": _sha256_file(f"{ORIGINAL_DB_PATH}-wal"),
        }
        assert after == before, f"Original parksmart.db changed during ai/tests run! Before={before}, After={after}"
