import os
import re
from typing import List, Set, Optional
from pydantic import model_validator, Field
from pydantic_settings import BaseSettings, SettingsConfigDict

# List of known insecure placeholder tokens and development secrets that must never be permitted in production
KNOWN_INSECURE_SECRETS: Set[str] = {
    "",
    "placeholder",
    "your_webhook_secret_here",
    "placeholder_razorpay_webhook_secret_for_dev_mode",
    "webhook_secret_placeholder",
    "change_me",
    "secret",
    "test",
    "test_secret",
    "test_webhook_secret",
    "dev_test_webhook_secret_parksmart_local_5981",
    "parksmart_dev_secret",
    "dev_secret",
    "local_secret",
}
INSECURE_WEBHOOK_SECRET_PLACEHOLDERS = KNOWN_INSECURE_SECRETS

# Known multi-word development phrases (never appear in random production secrets)
INSECURE_PHRASES: List[str] = [
    "dev_test",
    "dev-test",
    "your_webhook",
    "placeholder",
    "change_me",
]

# Delimited development marker tokens (matched against words separated by _, -, ., or whitespace)
DEV_TOKEN_MARKERS: Set[str] = {
    "dev",
    "test",
    "local",
    "dummy",
    "mock",
    "sample",
    "example",
    "parksmart",
}


class Settings(BaseSettings):
    APP_NAME: str = "ParkSmart"
    ENVIRONMENT: str = "development"
    DEBUG: bool = True
    
    SECRET_KEY: str = "parksmart_super_secret_jwt_key_for_development_mode_only_change_in_prod_123456"
    ALGORITHM: str = "HS256"
    ACCESS_TOKEN_EXPIRE_MINUTES: int = 60 * 24  # 24 hours
    
    # AI Service API Key — loaded from PARKSMART_AI_API_KEY env var. No insecure default.
    # Fail-closed: if unset or empty, the AI occupancy endpoint will reject all requests.
    AI_SERVICE_API_KEY: str = Field(default="", validation_alias="PARKSMART_AI_API_KEY")
    
    # AI event timestamp validation thresholds (seconds)
    AI_EVENT_MAX_AGE_SECONDS: int = Field(default=10, validation_alias="PARKSMART_AI_EVENT_MAX_AGE_SECONDS")
    AI_EVENT_FUTURE_TOLERANCE_SECONDS: int = Field(default=5, validation_alias="PARKSMART_AI_EVENT_FUTURE_TOLERANCE_SECONDS")
    
    # Razorpay Webhook Configuration (Step 6A - Fail-Closed Secret Infrastructure)
    # No insecure default secret is hardcoded. Development / test environments may configure
    # an explicit test secret. In production, a secure, non-placeholder secret is strictly required.
    RAZORPAY_WEBHOOK_SECRET: Optional[str] = ""

    # Razorpay Gateway Configuration (Step 7 - Checkpoint 1)
    RAZORPAY_KEY_ID: str = ""
    RAZORPAY_KEY_SECRET: Optional[str] = ""
    RAZORPAY_MODE: str = "test"  # "test" or "live"
    RESERVATION_PAYMENT_WINDOW_MINUTES: int = 15

    # Authoritative Time-Slot Booking Rules (Phase 3)
    BOOKING_TIME_SLOT_INTERVAL_MINUTES: int = 15
    BOOKING_MIN_DURATION_MINUTES: int = 60
    BOOKING_MAX_DURATION_MINUTES: int = 1440
    BOOKING_DURATION_STEP_MINUTES: int = 30
    BOOKING_ADVANCE_DAYS_MAX: int = 90
    BOOKING_IS_24_HOURS: bool = True
    BOOKING_OPENING_TIME: str = "00:00"
    BOOKING_CLOSING_TIME: str = "23:59"
    BOOKING_TIMEZONE: str = "Asia/Kolkata"
    
    DATABASE_URL: str = "sqlite:///./parksmart.db"
    
    FRONTEND_URL: str = "http://localhost:5173"
    CORS_ORIGINS: List[str] = [
        "http://localhost:5173",
        "http://127.0.0.1:5173",
        "http://localhost:3000",
        "http://127.0.0.1:3000"
    ]
    
    YOLO_MODEL_PATH: str = "yolov8n.pt"
    CAMERA_CONFIDENCE_THRESHOLD: float = 0.35
    MULTI_FRAME_CONFIRMATION_FRAMES: int = 3
    CAMERA_HEARTBEAT_TIMEOUT_SECONDS: int = Field(
        default=60,
        ge=1,
        validation_alias="PARKSMART_CAMERA_HEARTBEAT_TIMEOUT_SECONDS",
    )
    # Manual verification freshness TTL (seconds); aligns by default with the 15-minute
    # operational window (RESERVATION_PAYMENT_WINDOW_MINUTES * 60 = 900s). Unconfirmed
    # MANUAL_OVERRIDE statuses revert to UNKNOWN after this window expires.
    MANUAL_VERIFICATION_FRESHNESS_SECONDS: int = Field(
        default=900,
        ge=1,
        validation_alias="PARKSMART_MANUAL_VERIFICATION_FRESHNESS_SECONDS",
    )

    # Background facility scheduler control (enabled by default; set false in local fixture environments to avoid mutating seeded baseline records)
    ENABLE_BACKGROUND_OVERSTAY_MONITOR: bool = True

    # Offline AI Space Discovery upload, job lifecycle, and draft storage configuration
    DISCOVERY_STORAGE_DIR: str = Field(
        default="backend/storage/space_discovery",
        validation_alias="PARKSMART_DISCOVERY_STORAGE_DIR",
    )
    DISCOVERY_MAX_UPLOAD_MB: int = Field(
        default=100,
        ge=1,
        le=2048,
        validation_alias="PARKSMART_DISCOVERY_MAX_UPLOAD_MB",
    )
    DISCOVERY_MAX_DURATION_SECONDS: float = Field(
        default=300.0,
        ge=1.0,
        le=3600.0,
        validation_alias="PARKSMART_DISCOVERY_MAX_DURATION_SECONDS",
    )
    DISCOVERY_MAX_CONCURRENT_JOBS: int = Field(
        default=2,
        ge=1,
        le=8,
        validation_alias="PARKSMART_DISCOVERY_MAX_CONCURRENT_JOBS",
    )
    DISCOVERY_MAX_QUEUED_JOBS: int = Field(
        default=8,
        ge=1,
        le=64,
        validation_alias="PARKSMART_DISCOVERY_MAX_QUEUED_JOBS",
    )
    DISCOVERY_RETENTION_HOURS: int = Field(
        default=72,
        ge=1,
        validation_alias="PARKSMART_DISCOVERY_RETENTION_HOURS",
    )

    model_config = SettingsConfigDict(
        env_file=".env",
        extra="allow"
    )

    @model_validator(mode="after")
    def validate_environment_and_secrets(self) -> "Settings":
        env = (self.ENVIRONMENT or "development").lower().strip()
        secret = (self.RAZORPAY_WEBHOOK_SECRET or "").strip()
        
        if env in ("production", "prod"):
            # 1. Missing or empty check
            if not secret:
                raise ValueError(
                    "Production configuration error: RAZORPAY_WEBHOOK_SECRET is required from environment "
                    "in production, but was missing or empty. Application startup aborted."
                )
            
            secret_lower = secret.lower()

            # 2. Exact match against known placeholder and dev secrets
            if secret_lower in KNOWN_INSECURE_SECRETS:
                raise ValueError(
                    "Production configuration error: RAZORPAY_WEBHOOK_SECRET cannot use an insecure "
                    "placeholder or development secret in production. Application startup aborted."
                )

            # 3. Check for multi-word development phrases
            for phrase in INSECURE_PHRASES:
                if phrase in secret_lower:
                    raise ValueError(
                        "Production configuration error: RAZORPAY_WEBHOOK_SECRET contains prohibited "
                        "development marker in production. Application startup aborted."
                    )

            # 4. Delimited token inspection (checks tokens separated by _, -, ., or spaces)
            tokens = set(re.split(r"[-_.\s]+", secret_lower))
            if tokens.intersection(DEV_TOKEN_MARKERS):
                raise ValueError(
                    "Production configuration error: RAZORPAY_WEBHOOK_SECRET contains development "
                    "token markers in production. Application startup aborted."
                )

            # 5. Cryptographic length check (minimum 16 chars for production HMAC)
            if len(secret) < 16:
                raise ValueError(
                    "Production configuration error: RAZORPAY_WEBHOOK_SECRET must be at least 16 characters in production. Application startup aborted."
                )

            # 6. Predictable purely numeric check
            if secret.isdigit():
                raise ValueError(
                    "Production configuration error: RAZORPAY_WEBHOOK_SECRET cannot be purely numeric in production. Application startup aborted."
                )

            # 7. Low character diversity / repetition check
            if len(set(secret)) < 8:
                raise ValueError(
                    "Production configuration error: RAZORPAY_WEBHOOK_SECRET exhibits low character diversity / predictable structure in production. Application startup aborted."
                )

            # --- RAZORPAY_KEY_ID Validation in Production ---
            key_id = (self.RAZORPAY_KEY_ID or "").strip()
            if not key_id:
                raise ValueError(
                    "Production configuration error: RAZORPAY_KEY_ID is required from environment "
                    "in production, but was missing or empty. Application startup aborted."
                )
            key_id_lower = key_id.lower()
            if (
                key_id_lower in KNOWN_INSECURE_SECRETS
                or "placeholder" in key_id_lower
                or "change_me" in key_id_lower
                or "your_key" in key_id_lower
            ):
                raise ValueError(
                    "Production configuration error: RAZORPAY_KEY_ID cannot use an insecure "
                    "placeholder in production. Application startup aborted."
                )
            if key_id_lower.startswith("rzp_test_") or "test" in re.split(r"[-_.\s]+", key_id_lower):
                raise ValueError(
                    "Production configuration error: RAZORPAY_KEY_ID cannot use a test key (rzp_test_*) "
                    "in production. Application startup aborted."
                )

            # --- RAZORPAY_KEY_SECRET Validation in Production ---
            key_secret = (self.RAZORPAY_KEY_SECRET or "").strip()
            if not key_secret:
                raise ValueError(
                    "Production configuration error: RAZORPAY_KEY_SECRET is required from environment "
                    "in production, but was missing or empty. Application startup aborted."
                )
            key_secret_lower = key_secret.lower()
            if key_secret_lower in KNOWN_INSECURE_SECRETS:
                raise ValueError(
                    "Production configuration error: RAZORPAY_KEY_SECRET cannot use an insecure "
                    "placeholder or development secret in production. Application startup aborted."
                )
            for phrase in INSECURE_PHRASES:
                if phrase in key_secret_lower:
                    raise ValueError(
                        "Production configuration error: RAZORPAY_KEY_SECRET contains prohibited "
                        "development marker in production. Application startup aborted."
                    )
            tokens_ks = set(re.split(r"[-_.\s]+", key_secret_lower))
            if tokens_ks.intersection(DEV_TOKEN_MARKERS):
                raise ValueError(
                    "Production configuration error: RAZORPAY_KEY_SECRET contains development "
                    "token markers in production. Application startup aborted."
                )
            if len(key_secret) < 16:
                raise ValueError(
                    "Production configuration error: RAZORPAY_KEY_SECRET must be at least 16 characters in production. Application startup aborted."
                )
            if key_secret.isdigit():
                raise ValueError(
                    "Production configuration error: RAZORPAY_KEY_SECRET cannot be purely numeric in production. Application startup aborted."
                )
            if len(set(key_secret)) < 8:
                raise ValueError(
                    "Production configuration error: RAZORPAY_KEY_SECRET exhibits low character diversity / predictable structure in production. Application startup aborted."
                )

            # --- RAZORPAY_MODE Validation in Production ---
            if (self.RAZORPAY_MODE or "").lower().strip() != "live":
                raise ValueError(
                    "Production configuration error: RAZORPAY_MODE must be set to 'live' in production environment. Application startup aborted."
                )

        return self


settings = Settings()
