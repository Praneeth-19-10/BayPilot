"""
Unit tests for ParkSmart Secure Razorpay Webhook Infrastructure (Phase 2 - Step 6A Refinement).

Tests:
1. Fail-closed secret configuration:
   - Production startup rejects missing webhook secret.
   - Production startup rejects placeholder secrets.
   - Development test secret remains usable.
   - Secret is never leaked or logged.
2. Webhook processing status semantics:
   - Supported events are stored as RECEIVED (with processed_at=None).
   - Unknown valid events are stored as IGNORED (with processed_at=None).
   - Duplicate event delivery remains strictly idempotent.
   - Invalid and tampered signatures remain rejected.
   - Concurrent delivery handled safely.
   - Database failure rollback.
   - Unauthenticated public access (no JWT).
"""

import hmac
import hashlib
import json
import uuid
import pytest
from datetime import datetime, timezone
from fastapi.testclient import TestClient
from unittest.mock import patch
from pydantic import ValidationError
from sqlalchemy.exc import IntegrityError, OperationalError

from backend.app.main import app
from backend.app.core.config import Settings, settings, KNOWN_INSECURE_SECRETS, INSECURE_WEBHOOK_SECRET_PLACEHOLDERS
from backend.app.models.entities import PaymentWebhook, AuditLog
from backend.app.database.session import get_db
from backend.app.api.routes.payments import WebhookStatus

client = TestClient(app)

TEST_WEBHOOK_SECRET = "dev_test_webhook_secret_parksmart_local_5981"


@pytest.fixture(autouse=True)
def ensure_test_secret(monkeypatch):
    """Ensure a safe, explicit test secret is configured during webhook endpoint tests."""
    monkeypatch.setattr(settings, "RAZORPAY_WEBHOOK_SECRET", TEST_WEBHOOK_SECRET)


def compute_signature(payload_bytes: bytes, secret: str = None) -> str:
    """Helper to compute valid HMAC-SHA256 signature header for payload bytes."""
    sec = (secret or TEST_WEBHOOK_SECRET).encode("utf-8")
    return hmac.new(sec, payload_bytes, hashlib.sha256).hexdigest()


class TestWebhookSecretConfiguration:
    """
    Tests the fail-closed secret configuration invariants in config.py.
    Verifies all 8 required production secret validation scenarios.
    """

    def test_missing_production_secret_rejected(self, monkeypatch):
        """1. Missing production secret is rejected."""
        # A. None explicitly passed
        with pytest.raises(ValidationError) as exc_info1:
            Settings(ENVIRONMENT="production", RAZORPAY_WEBHOOK_SECRET=None)
        msg1 = exc_info1.value.errors()[0]["msg"]
        assert "RAZORPAY_WEBHOOK_SECRET is required from environment in production" in msg1

        # B. Unset environment variable without fallback
        monkeypatch.setenv("ENVIRONMENT", "production")
        monkeypatch.delenv("RAZORPAY_WEBHOOK_SECRET", raising=False)
        with pytest.raises(ValidationError) as exc_info2:
            Settings(_env_file=None)
        msg2 = exc_info2.value.errors()[0]["msg"]
        assert "RAZORPAY_WEBHOOK_SECRET is required from environment in production" in msg2

    def test_empty_production_secret_rejected(self):
        """2. Empty production secret is rejected."""
        # Empty string
        with pytest.raises(ValidationError) as exc_info1:
            Settings(ENVIRONMENT="production", RAZORPAY_WEBHOOK_SECRET="")
        msg1 = exc_info1.value.errors()[0]["msg"]
        assert "RAZORPAY_WEBHOOK_SECRET is required from environment in production" in msg1

        # Whitespace-only string
        with pytest.raises(ValidationError) as exc_info2:
            Settings(ENVIRONMENT="production", RAZORPAY_WEBHOOK_SECRET="    ")
        msg2 = exc_info2.value.errors()[0]["msg"]
        assert "RAZORPAY_WEBHOOK_SECRET is required from environment in production" in msg2

    def test_your_webhook_secret_here_rejected(self):
        """3. 'your_webhook_secret_here' is rejected in production."""
        target = "your_webhook_secret_here"
        with pytest.raises(ValidationError) as exc_info:
            Settings(ENVIRONMENT="production", RAZORPAY_WEBHOOK_SECRET=target)
        msg = exc_info.value.errors()[0]["msg"]
        assert "cannot use an insecure placeholder" in msg or "development marker" in msg
        # Never leak secret in error message
        assert target not in msg

    def test_dev_test_webhook_secret_parksmart_local_5981_rejected(self):
        """4. 'dev_test_webhook_secret_parksmart_local_5981' is rejected in production."""
        target = "dev_test_webhook_secret_parksmart_local_5981"
        with pytest.raises(ValidationError) as exc_info:
            Settings(ENVIRONMENT="production", RAZORPAY_WEBHOOK_SECRET=target)
        msg = exc_info.value.errors()[0]["msg"]
        assert "cannot use an insecure placeholder or development secret" in msg or "prohibited" in msg or "token markers" in msg
        # Never leak secret in error message
        assert target not in msg

    def test_test_secret_rejected(self):
        """5. 'test_secret' is rejected in production."""
        target = "test_secret"
        with pytest.raises(ValidationError) as exc_info:
            Settings(ENVIRONMENT="production", RAZORPAY_WEBHOOK_SECRET=target)
        msg = exc_info.value.errors()[0]["msg"]
        assert "cannot use an insecure placeholder or development secret" in msg or "token markers" in msg
        # Never leak secret in error message
        assert target not in msg

    def test_strong_production_secret_accepted(self):
        """6. A properly configured strong production secret is accepted."""
        strong_secret = "whsec_live_prod_k8s_9948271048591827401928"
        prod_settings = Settings(
            ENVIRONMENT="production",
            RAZORPAY_WEBHOOK_SECRET=strong_secret,
            RAZORPAY_KEY_ID="rzp_live_1234567890abcdef",
            RAZORPAY_KEY_SECRET="live_secret_key_prod_9948271048591827",
            RAZORPAY_MODE="live"
        )
        assert prod_settings.ENVIRONMENT == "production"
        assert prod_settings.RAZORPAY_WEBHOOK_SECRET == strong_secret

        # Also verify cryptographic hex secret from Razorpay dashboard is accepted
        hex_secret = "4f8c9b2a1e3d5e7f0b2a4c6e8d0f1a3b9c7e5d3a"
        prod_hex_settings = Settings(
            ENVIRONMENT="production",
            RAZORPAY_WEBHOOK_SECRET=hex_secret,
            RAZORPAY_KEY_ID="rzp_live_1234567890abcdef",
            RAZORPAY_KEY_SECRET="live_secret_key_prod_9948271048591827",
            RAZORPAY_MODE="live"
        )
        assert prod_hex_settings.ENVIRONMENT == "production"
        assert prod_hex_settings.RAZORPAY_WEBHOOK_SECRET == hex_secret

    def test_development_test_secret_remains_usable_in_development(self):
        """7. Development test secret remains usable in development."""
        dev_secret = "dev_test_webhook_secret_parksmart_local_5981"
        dev_settings = Settings(
            ENVIRONMENT="development",
            RAZORPAY_WEBHOOK_SECRET=dev_secret
        )
        assert dev_settings.ENVIRONMENT == "development"
        assert dev_settings.RAZORPAY_WEBHOOK_SECRET == dev_secret

        # Verify webhook HMAC verification works with this dev secret
        event_id = f"evt_dev_test_{uuid.uuid4().hex[:12]}"
        payload = {"id": event_id, "event": "payment.captured", "payload": {}}
        body_bytes = json.dumps(payload).encode("utf-8")
        sig = compute_signature(body_bytes, secret=dev_secret)

        res = client.post(
            "/api/payments/webhook",
            content=body_bytes,
            headers={"Content-Type": "application/json", "X-Razorpay-Signature": sig}
        )
        assert res.status_code == 200
        assert res.json()["status"] == "ok"
        assert res.json()["processing_status"] == WebhookStatus.RECEIVED

    def test_production_mode_cannot_silently_fallback_to_env_dev_secret(self, monkeypatch):
        """8. Production mode cannot silently fall back to a development secret loaded from .env."""
        # In the project workspace, .env contains RAZORPAY_WEBHOOK_SECRET=dev_test_webhook_secret_parksmart_local_5981.
        # When ENVIRONMENT=production is set without an explicit production secret, Settings attempts
        # to load the dev secret from .env and MUST reject it immediately on startup.
        monkeypatch.setenv("ENVIRONMENT", "production")
        monkeypatch.delenv("RAZORPAY_WEBHOOK_SECRET", raising=False)

        with pytest.raises(ValidationError) as exc_info:
            Settings()  # Reads .env with dev secret
        msg = exc_info.value.errors()[0]["msg"]
        assert "cannot use an insecure placeholder or development secret in production" in msg or "development marker" in msg or "token markers" in msg

        # Invariant: Setting an explicit, strong production secret in environment overrides .env and succeeds
        strong_prod_secret = "whsec_live_prod_k8s_9948271048591827401928"
        monkeypatch.setenv("RAZORPAY_WEBHOOK_SECRET", strong_prod_secret)
        monkeypatch.setenv("RAZORPAY_KEY_ID", "rzp_live_1234567890abcdef")
        monkeypatch.setenv("RAZORPAY_KEY_SECRET", "live_secret_key_prod_9948271048591827")
        monkeypatch.setenv("RAZORPAY_MODE", "live")
        active_prod_settings = Settings()
        assert active_prod_settings.ENVIRONMENT == "production"
        assert active_prod_settings.RAZORPAY_WEBHOOK_SECRET == strong_prod_secret


class TestRazorpayWebhookSecurityAndIdempotency:
    """Tests webhook processing status semantics, signature verification, and idempotency."""

    @pytest.mark.parametrize("event_type", ["payment.captured", "payment.failed", "refund.processed"])
    def test_supported_events_stored_as_received(self, event_type):
        """4. Supported events are stored as RECEIVED (not PROCESSED) with processed_at=None."""
        event_id = f"evt_sup_{uuid.uuid4().hex[:12]}"
        payload = {
            "entity": "event",
            "account_id": "acc_test123",
            "event": event_type,
            "contains": ["payment"],
            "payload": {
                "payment": {
                    "entity": {
                        "id": "pay_test_001",
                        "amount": 5000,
                        "currency": "INR",
                        "status": "captured"
                    }
                }
            },
            "created_at": 1731150000,
            "id": event_id
        }
        body_bytes = json.dumps(payload).encode("utf-8")
        sig = compute_signature(body_bytes)

        res = client.post(
            "/api/payments/webhook",
            content=body_bytes,
            headers={"Content-Type": "application/json", "X-Razorpay-Signature": sig}
        )
        assert res.status_code == 200
        data = res.json()
        assert data["status"] == "ok"
        assert data["event_id"] == event_id
        assert data["event_type"] == event_type
        assert data["processing_status"] == WebhookStatus.RECEIVED

        # Verify database record
        override_gen = app.dependency_overrides.get(get_db, get_db)
        db = next(override_gen())
        try:
            record = db.query(PaymentWebhook).filter(PaymentWebhook.event_id == event_id).first()
            assert record is not None
            assert record.gateway == "RAZORPAY"
            assert record.event_type == event_type
            assert record.status == WebhookStatus.RECEIVED
            assert record.processed_at is None  # Reserved for Step 7
            assert record.error_message is None

            # Verify audit log
            audit = db.query(AuditLog).filter(
                AuditLog.entity_id == event_id,
                AuditLog.action == "WEBHOOK_RECEIVED"
            ).first()
            assert audit is not None
            assert "RECEIVED" in audit.details
        finally:
            db.close()

    def test_unknown_valid_events_stored_as_ignored(self):
        """5. Unknown valid events are stored as IGNORED with processed_at=None."""
        event_id = f"evt_unsupp_{uuid.uuid4().hex[:12]}"
        payload = {"id": event_id, "event": "order.paid", "payload": {}}
        body_bytes = json.dumps(payload).encode("utf-8")
        sig = compute_signature(body_bytes)

        res = client.post(
            "/api/payments/webhook",
            content=body_bytes,
            headers={"Content-Type": "application/json", "X-Razorpay-Signature": sig}
        )
        assert res.status_code == 200
        data = res.json()
        assert data["status"] == "ok"
        assert data["event_id"] == event_id
        assert data["event_type"] == "order.paid"
        assert data["processing_status"] == WebhookStatus.IGNORED

        override_gen = app.dependency_overrides.get(get_db, get_db)
        db = next(override_gen())
        try:
            record = db.query(PaymentWebhook).filter(PaymentWebhook.event_id == event_id).first()
            assert record is not None
            assert record.status == WebhookStatus.IGNORED
            assert record.processed_at is None

            audit = db.query(AuditLog).filter(
                AuditLog.entity_id == event_id,
                AuditLog.action == "WEBHOOK_IGNORED"
            ).first()
            assert audit is not None
            assert "IGNORED" in audit.details
        finally:
            db.close()

    def test_duplicate_event_delivery_remains_idempotent(self):
        """6. Duplicate event delivery remains strictly idempotent (HTTP 200 already_processed)."""
        event_id = f"evt_dup_{uuid.uuid4().hex[:12]}"
        payload = {"id": event_id, "event": "payment.captured", "payload": {}}
        body_bytes = json.dumps(payload).encode("utf-8")
        sig = compute_signature(body_bytes)

        # 1st delivery
        res1 = client.post(
            "/api/payments/webhook",
            content=body_bytes,
            headers={"Content-Type": "application/json", "X-Razorpay-Signature": sig}
        )
        assert res1.status_code == 200
        assert res1.json()["status"] == "ok"
        assert res1.json()["processing_status"] == WebhookStatus.RECEIVED

        # 2nd delivery (identical event_id)
        res2 = client.post(
            "/api/payments/webhook",
            content=body_bytes,
            headers={"Content-Type": "application/json", "X-Razorpay-Signature": sig}
        )
        assert res2.status_code == 200
        assert res2.json()["status"] == "already_processed"
        assert res2.json()["event_id"] == event_id

        # 3rd delivery
        res3 = client.post(
            "/api/payments/webhook",
            content=body_bytes,
            headers={"Content-Type": "application/json", "X-Razorpay-Signature": sig}
        )
        assert res3.status_code == 200
        assert res3.json()["status"] == "already_processed"

        # Verify database has exactly 1 row and status remains RECEIVED
        override_gen = app.dependency_overrides.get(get_db, get_db)
        db = next(override_gen())
        try:
            records = db.query(PaymentWebhook).filter(PaymentWebhook.event_id == event_id).all()
            assert len(records) == 1
            assert records[0].status == WebhookStatus.RECEIVED
        finally:
            db.close()

    def test_invalid_signatures_remain_rejected(self):
        """7. Invalid signatures remain rejected with HTTP 400."""
        event_id = f"evt_inv_{uuid.uuid4().hex[:12]}"
        payload = {"id": event_id, "event": "payment.captured", "payload": {}}
        body_bytes = json.dumps(payload).encode("utf-8")

        # A. Bogus signature
        res_bogus = client.post(
            "/api/payments/webhook",
            content=body_bytes,
            headers={"Content-Type": "application/json", "X-Razorpay-Signature": "f" * 64}
        )
        assert res_bogus.status_code == 400
        assert "Invalid webhook signature" in res_bogus.json()["detail"]

        # B. Missing signature header
        res_missing = client.post(
            "/api/payments/webhook",
            content=body_bytes,
            headers={"Content-Type": "application/json"}
        )
        assert res_missing.status_code == 400
        assert "Missing X-Razorpay-Signature header" in res_missing.json()["detail"]

        # C. Tampered payload
        orig_sig = compute_signature(body_bytes)
        tampered_bytes = json.dumps({"id": event_id, "event": "payment.captured", "amount": 999999}).encode("utf-8")
        res_tampered = client.post(
            "/api/payments/webhook",
            content=tampered_bytes,
            headers={"Content-Type": "application/json", "X-Razorpay-Signature": orig_sig}
        )
        assert res_tampered.status_code == 400
        assert "Invalid webhook signature" in res_tampered.json()["detail"]

        # D. Empty payload
        res_empty = client.post(
            "/api/payments/webhook",
            content=b"",
            headers={"Content-Type": "application/json", "X-Razorpay-Signature": orig_sig}
        )
        assert res_empty.status_code == 400
        assert "Empty webhook request body" in res_empty.json()["detail"]

        # Confirm no record was persisted for invalid deliveries
        override_gen = app.dependency_overrides.get(get_db, get_db)
        db = next(override_gen())
        try:
            record = db.query(PaymentWebhook).filter(PaymentWebhook.event_id == event_id).first()
            assert record is None
        finally:
            db.close()

    def test_concurrent_duplicate_delivery_handled_safely(self):
        """Concurrent duplicate delivery handled safely by database uniqueness constraint."""
        event_id = f"evt_race_{uuid.uuid4().hex[:12]}"
        payload = {"id": event_id, "event": "payment.failed", "payload": {}}
        body_bytes = json.dumps(payload).encode("utf-8")
        sig = compute_signature(body_bytes)

        # Simulate concurrent collision where db.commit() raises IntegrityError
        with patch("sqlalchemy.orm.Session.commit", side_effect=[IntegrityError("UNIQUE constraint failed", params=None, orig=None), None]):
            res = client.post(
                "/api/payments/webhook",
                content=body_bytes,
                headers={"Content-Type": "application/json", "X-Razorpay-Signature": sig}
            )
            assert res.status_code == 200
            assert res.json()["status"] == "already_processed"
            assert res.json()["event_id"] == event_id

    def test_database_failure_rolls_back_cleanly(self):
        """Database failure raises HTTP 500 and rolls back cleanly."""
        event_id = f"evt_err_{uuid.uuid4().hex[:12]}"
        payload = {"id": event_id, "event": "payment.captured", "payload": {}}
        body_bytes = json.dumps(payload).encode("utf-8")
        sig = compute_signature(body_bytes)

        with patch("sqlalchemy.orm.Session.commit", side_effect=OperationalError("disk I/O error", params=None, orig=None)):
            res = client.post(
                "/api/payments/webhook",
                content=body_bytes,
                headers={"Content-Type": "application/json", "X-Razorpay-Signature": sig}
            )
            assert res.status_code == 500
            assert "Failed to record webhook event" in res.json()["detail"]

    def test_webhook_route_works_without_jwt_auth(self):
        """Webhook route works without JWT authentication (no Authorization header)."""
        event_id = f"evt_no_jwt_{uuid.uuid4().hex[:12]}"
        payload = {"id": event_id, "event": "refund.processed", "payload": {}}
        body_bytes = json.dumps(payload).encode("utf-8")
        sig = compute_signature(body_bytes)

        headers = {
            "Content-Type": "application/json",
            "X-Razorpay-Signature": sig
        }
        res = client.post("/api/payments/webhook", content=body_bytes, headers=headers)
        assert res.status_code == 200
        assert res.json()["status"] == "ok"
        assert res.json()["event_type"] == "refund.processed"
        assert res.json()["processing_status"] == WebhookStatus.RECEIVED

    def test_unconfigured_server_secret_fails_closed(self, monkeypatch):
        """If server secret is unconfigured, endpoint returns HTTP 500 without leaking secrets."""
        monkeypatch.setattr(settings, "RAZORPAY_WEBHOOK_SECRET", "")
        payload = {"id": "evt_no_secret", "event": "payment.captured"}
        body_bytes = json.dumps(payload).encode("utf-8")

        res = client.post(
            "/api/payments/webhook",
            content=body_bytes,
            headers={"Content-Type": "application/json", "X-Razorpay-Signature": "dummy"}
        )
        assert res.status_code == 500
        assert "Server payment webhook secret is not configured" in res.json()["detail"]
