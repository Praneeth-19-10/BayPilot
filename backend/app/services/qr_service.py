import secrets
import hashlib
from datetime import datetime, timezone

def generate_secure_qr_token(reservation_code: str, user_id: int) -> str:
    """
    Generates a high-entropy, tamper-proof QR token for reservation validation.
    Does not expose sensitive personal information.
    """
    random_entropy = secrets.token_urlsafe(32)
    timestamp = int(datetime.now(timezone.utc).timestamp())
    raw_signature = f"{reservation_code}:{user_id}:{timestamp}:{random_entropy}"
    hash_digest = hashlib.sha256(raw_signature.encode()).hexdigest()[:16]
    return f"PKSM-{reservation_code}-{hash_digest}"
