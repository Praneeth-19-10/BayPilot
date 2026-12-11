import enum
from datetime import datetime, timezone
from decimal import Decimal
import json
from sqlalchemy import (
    Column, Integer, String, Float, Numeric, Boolean, DateTime, ForeignKey, 
    Text, Enum as SQLEnum, Index, UniqueConstraint
)
from sqlalchemy.orm import relationship
from backend.app.database.session import Base

# Enums
class UserRole(str, enum.Enum):
    CUSTOMER = "customer"
    ADMIN = "admin"

class PhysicalStatus(str, enum.Enum):
    AVAILABLE = "AVAILABLE"
    OCCUPIED = "OCCUPIED"
    UNKNOWN = "UNKNOWN"
    MAINTENANCE = "MAINTENANCE"

class ReservationStatus(str, enum.Enum):
    PENDING = "PENDING"
    CONFIRMED = "CONFIRMED"
    CHECKED_IN = "CHECKED_IN"
    COMPLETED = "COMPLETED"
    CANCELLED = "CANCELLED"
    EXPIRED = "EXPIRED"

class SessionStatus(str, enum.Enum):
    ACTIVE = "ACTIVE"
    COMPLETED = "COMPLETED"

class BayType(str, enum.Enum):
    STANDARD = "standard"
    EV = "ev"
    ACCESSIBLE = "accessible"
    COMPACT = "compact"

class CameraSourceType(str, enum.Enum):
    WEBCAM = "WEBCAM"
    RTSP = "RTSP"
    VIDEO_FILE = "VIDEO_FILE"
    DEMO = "DEMO"

class CameraStatus(str, enum.Enum):
    ONLINE = "ONLINE"
    OFFLINE = "OFFLINE"
    ERROR = "ERROR"

class PaymentStatus(str, enum.Enum):
    PENDING = "PENDING"
    PAID = "PAID"
    FAILED = "FAILED"

# --- Models ---

class User(Base):
    __tablename__ = "users"

    id = Column(Integer, primary_key=True, index=True)
    email = Column(String(255), unique=True, index=True, nullable=False)
    hashed_password = Column(String(255), nullable=False)
    full_name = Column(String(255), nullable=False)
    phone = Column(String(50), nullable=True)
    role = Column(String(50), default=UserRole.CUSTOMER.value, nullable=False)
    created_at = Column(DateTime, default=lambda: datetime.now(timezone.utc))
    updated_at = Column(DateTime, default=lambda: datetime.now(timezone.utc), onupdate=lambda: datetime.now(timezone.utc))

    vehicles = relationship("Vehicle", back_populates="user", cascade="all, delete-orphan")
    reservations = relationship("Reservation", back_populates="user", cascade="all, delete-orphan")
    parking_sessions = relationship("ParkingSession", back_populates="user")
    notifications = relationship("Notification", back_populates="user", cascade="all, delete-orphan")
    audit_logs = relationship("AuditLog", back_populates="user")


class Mall(Base):
    __tablename__ = "malls"

    id = Column(Integer, primary_key=True, index=True)
    name = Column(String(255), nullable=False)
    slug = Column(String(255), unique=True, index=True, nullable=False)
    address = Column(String(500), nullable=False)
    city = Column(String(100), nullable=False, default="Bangalore")
    latitude = Column(Float, nullable=True)
    longitude = Column(Float, nullable=True)
    image_url = Column(Text, nullable=True)
    description = Column(Text, nullable=True)
    total_floors = Column(Integer, default=3)
    ev_charging_available = Column(Boolean, default=True)
    accessible_parking_available = Column(Boolean, default=True)
    base_hourly_rate = Column(Float, default=40.0)  # Currency per hour
    contact_number = Column(String(50), nullable=True)
    is_active = Column(Boolean, default=True)
    created_at = Column(DateTime, default=lambda: datetime.now(timezone.utc))

    # Pricing & Overstay Penalty Configuration (Phase 2)
    grace_period_minutes = Column(Integer, default=15, nullable=False)
    overstay_penalty_rate = Column(Numeric(10, 2), default=Decimal("30.00"), nullable=False)
    overstay_interval_minutes = Column(Integer, default=15, nullable=False)
    currency = Column(String(10), default="INR", nullable=False)
    full_refund_cutoff_minutes = Column(Integer, default=60, nullable=False)
    partial_refund_cutoff_minutes = Column(Integer, default=15, nullable=False)
    partial_refund_percentage = Column(Numeric(5, 2), default=Decimal("50.00"), nullable=False)

    floors = relationship("Floor", back_populates="mall", cascade="all, delete-orphan")
    cameras = relationship("Camera", back_populates="mall", cascade="all, delete-orphan")


class Floor(Base):
    __tablename__ = "floors"

    id = Column(Integer, primary_key=True, index=True)
    mall_id = Column(Integer, ForeignKey("malls.id", ondelete="CASCADE"), nullable=False, index=True)
    floor_code = Column(String(50), nullable=False)  # e.g. "B1", "B2", "B3"
    name = Column(String(100), nullable=False)        # e.g. "Basement 1"
    floor_level = Column(Integer, default=1)
    total_slots = Column(Integer, default=0)
    ev_slots = Column(Integer, default=0)
    accessible_slots = Column(Integer, default=0)
    is_active = Column(Boolean, default=True)
    created_at = Column(DateTime, default=lambda: datetime.now(timezone.utc))

    mall = relationship("Mall", back_populates="floors")
    zones = relationship("ParkingZone", back_populates="floor", cascade="all, delete-orphan")
    slots = relationship("ParkingSlot", back_populates="floor", cascade="all, delete-orphan")
    cameras = relationship("Camera", back_populates="floor")

    __table_args__ = (
        UniqueConstraint("mall_id", "floor_code", name="uq_mall_floor_code"),
    )


class ParkingZone(Base):
    __tablename__ = "parking_zones"

    id = Column(Integer, primary_key=True, index=True)
    floor_id = Column(Integer, ForeignKey("floors.id", ondelete="CASCADE"), nullable=False, index=True)
    code = Column(String(50), nullable=False)  # Zone A, Zone B
    name = Column(String(100), nullable=False)
    zone_type = Column(String(50), default="standard")
    created_at = Column(DateTime, default=lambda: datetime.now(timezone.utc))

    floor = relationship("Floor", back_populates="zones")
    slots = relationship("ParkingSlot", back_populates="zone", cascade="all, delete-orphan")


class ParkingSlot(Base):
    __tablename__ = "parking_slots"

    id = Column(Integer, primary_key=True, index=True)
    floor_id = Column(Integer, ForeignKey("floors.id", ondelete="CASCADE"), nullable=False, index=True)
    zone_id = Column(Integer, ForeignKey("parking_zones.id", ondelete="SET NULL"), nullable=True, index=True)
    slot_code = Column(String(50), nullable=False, index=True)  # e.g. "B1-A01"
    bay_type = Column(String(50), default=BayType.STANDARD.value, nullable=False)
    physical_status = Column(String(50), default=PhysicalStatus.AVAILABLE.value, nullable=False)
    
    # 2D visual layout coordinates (for interactive map)
    x_pos = Column(Float, default=0.0)
    y_pos = Column(Float, default=0.0)
    width = Column(Float, default=45.0)
    height = Column(Float, default=85.0)
    rotation = Column(Float, default=0.0)
    
    # Proximity metrics for recommendations (meters to entrance elevator)
    distance_to_entrance = Column(Float, default=20.0)
    
    is_active = Column(Boolean, default=True)
    last_status_change = Column(DateTime, default=lambda: datetime.now(timezone.utc))
    created_at = Column(DateTime, default=lambda: datetime.now(timezone.utc))

    floor = relationship("Floor", back_populates="slots")
    zone = relationship("ParkingZone", back_populates="slots")
    camera_mappings = relationship("CameraSlotMapping", back_populates="slot", cascade="all, delete-orphan")
    reservations = relationship("Reservation", back_populates="slot")
    parking_sessions = relationship("ParkingSession", back_populates="slot")
    occupancy_logs = relationship("OccupancyLog", back_populates="slot")

    __table_args__ = (
        UniqueConstraint("floor_id", "slot_code", name="uq_floor_slot_code"),
    )


class Camera(Base):
    __tablename__ = "cameras"

    id = Column(Integer, primary_key=True, index=True)
    mall_id = Column(Integer, ForeignKey("malls.id", ondelete="CASCADE"), nullable=False, index=True)
    floor_id = Column(Integer, ForeignKey("floors.id", ondelete="CASCADE"), nullable=False, index=True)
    camera_code = Column(String(50), unique=True, index=True, nullable=False)
    name = Column(String(100), nullable=False)
    source_type = Column(String(50), default=CameraSourceType.DEMO.value, nullable=False)
    source_url = Column(Text, nullable=True)  # Private, never directly leaked to public customer API
    status = Column(String(50), default=CameraStatus.ONLINE.value, nullable=False)
    last_heartbeat = Column(DateTime, default=lambda: datetime.now(timezone.utc))
    confidence_threshold = Column(Float, default=0.35)
    created_at = Column(DateTime, default=lambda: datetime.now(timezone.utc))

    mall = relationship("Mall", back_populates="cameras")
    floor = relationship("Floor", back_populates="cameras")
    mappings = relationship("CameraSlotMapping", back_populates="camera", cascade="all, delete-orphan")
    occupancy_logs = relationship("OccupancyLog", back_populates="camera")


class CameraSlotMapping(Base):
    __tablename__ = "camera_slot_mappings"

    id = Column(Integer, primary_key=True, index=True)
    camera_id = Column(Integer, ForeignKey("cameras.id", ondelete="CASCADE"), nullable=False, index=True)
    slot_id = Column(Integer, ForeignKey("parking_slots.id", ondelete="CASCADE"), nullable=False, index=True)
    polygon_coordinates = Column(Text, nullable=False)  # JSON string of normalized points [[x1, y1], [x2, y2], ...]
    created_at = Column(DateTime, default=lambda: datetime.now(timezone.utc))

    camera = relationship("Camera", back_populates="mappings")
    slot = relationship("ParkingSlot", back_populates="camera_mappings")

    __table_args__ = (
        UniqueConstraint("camera_id", "slot_id", name="uq_camera_slot"),
    )


class Vehicle(Base):
    __tablename__ = "vehicles"

    id = Column(Integer, primary_key=True, index=True)
    user_id = Column(Integer, ForeignKey("users.id", ondelete="CASCADE"), nullable=False, index=True)
    license_plate = Column(String(50), nullable=False, index=True)
    vehicle_type = Column(String(50), default="car", nullable=False)  # car, motorcycle, ev, suv
    make = Column(String(100), nullable=True)
    model = Column(String(100), nullable=True)
    color = Column(String(50), nullable=True)
    is_default = Column(Boolean, default=False)
    created_at = Column(DateTime, default=lambda: datetime.now(timezone.utc))

    user = relationship("User", back_populates="vehicles")
    reservations = relationship("Reservation", back_populates="vehicle")
    parking_sessions = relationship("ParkingSession", back_populates="vehicle")


class Reservation(Base):
    __tablename__ = "reservations"

    id = Column(Integer, primary_key=True, index=True)
    reservation_code = Column(String(50), unique=True, index=True, nullable=False)
    user_id = Column(Integer, ForeignKey("users.id", ondelete="CASCADE"), nullable=False, index=True)
    slot_id = Column(Integer, ForeignKey("parking_slots.id", ondelete="CASCADE"), nullable=False, index=True)
    vehicle_id = Column(Integer, ForeignKey("vehicles.id", ondelete="SET NULL"), nullable=True, index=True)
    start_time = Column(DateTime, nullable=False)
    end_time = Column(DateTime, nullable=False)
    status = Column(String(50), default=ReservationStatus.CONFIRMED.value, nullable=False, index=True)
    qr_token = Column(String(255), unique=True, index=True, nullable=False)
    total_amount = Column(Float, default=0.0)
    created_at = Column(DateTime, default=lambda: datetime.now(timezone.utc))
    updated_at = Column(DateTime, default=lambda: datetime.now(timezone.utc), onupdate=lambda: datetime.now(timezone.utc))

    # Phase 2 Additions (Step 3)
    gateway_order_id = Column(String(100), unique=True, index=True, nullable=True)
    payment_status = Column(String(50), default="UNKNOWN", index=True, nullable=False)
    cancellation_reason = Column(String(255), nullable=True)
    refund_amount = Column(Numeric(10, 2), default=Decimal("0.00"), nullable=False)

    user = relationship("User", back_populates="reservations")
    slot = relationship("ParkingSlot", back_populates="reservations")
    vehicle = relationship("Vehicle", back_populates="reservations")
    parking_sessions = relationship("ParkingSession", back_populates="reservation")
    payments = relationship("Payment", back_populates="reservation")

    __table_args__ = (
        Index("idx_reservation_slot_time", "slot_id", "start_time", "end_time", "status"),
    )


class ParkingSession(Base):
    __tablename__ = "parking_sessions"

    id = Column(Integer, primary_key=True, index=True)
    session_code = Column(String(50), unique=True, index=True, nullable=False)
    reservation_id = Column(Integer, ForeignKey("reservations.id", ondelete="SET NULL"), nullable=True, index=True)
    slot_id = Column(Integer, ForeignKey("parking_slots.id", ondelete="CASCADE"), nullable=False, index=True)
    user_id = Column(Integer, ForeignKey("users.id", ondelete="CASCADE"), nullable=False, index=True)
    vehicle_id = Column(Integer, ForeignKey("vehicles.id", ondelete="SET NULL"), nullable=True)
    entry_time = Column(DateTime, default=lambda: datetime.now(timezone.utc), nullable=False)
    exit_time = Column(DateTime, nullable=True)
    status = Column(String(50), default=SessionStatus.ACTIVE.value, nullable=False, index=True)
    total_duration_minutes = Column(Integer, default=0)
    total_fee = Column(Float, default=0.0)
    payment_status = Column(String(50), default=PaymentStatus.PENDING.value, nullable=False)
    created_at = Column(DateTime, default=lambda: datetime.now(timezone.utc))

    # Phase 2 Additions (Step 3)
    scheduled_start_time = Column(DateTime, nullable=True)
    scheduled_end_time = Column(DateTime, nullable=True)
    actual_exit_time = Column(DateTime, nullable=True)
    overstay_raw_minutes = Column(Integer, default=0, nullable=False)
    grace_period_applied_minutes = Column(Integer, default=0, nullable=False)
    chargeable_overstay_minutes = Column(Integer, default=0, nullable=False)
    overstay_penalty_fee = Column(Numeric(10, 2), default=Decimal("0.00"), nullable=False)
    checkout_payment_status = Column(String(50), default="NOT_REQUIRED", nullable=False)
    exit_barrier_status = Column(String(50), default="LOCKED", nullable=False)

    reservation = relationship("Reservation", back_populates="parking_sessions")
    slot = relationship("ParkingSlot", back_populates="parking_sessions")
    user = relationship("User", back_populates="parking_sessions")
    vehicle = relationship("Vehicle", back_populates="parking_sessions")
    payment = relationship("Payment", back_populates="session", uselist=False)
    payments = relationship("Payment", back_populates="session", overlaps="payment")


class Payment(Base):
    __tablename__ = "payments"

    id = Column(Integer, primary_key=True, index=True)
    session_id = Column(Integer, ForeignKey("parking_sessions.id", ondelete="CASCADE"), nullable=True, index=True)
    reservation_id = Column(Integer, ForeignKey("reservations.id", ondelete="SET NULL"), nullable=True, index=True)
    user_id = Column(Integer, ForeignKey("users.id", ondelete="CASCADE"), nullable=False, index=True)
    amount = Column(Float, nullable=False)
    currency = Column(String(10), default="INR")
    payment_method = Column(String(50), default="UPI/Card")
    transaction_reference = Column(String(100), unique=True, nullable=False)
    status = Column(String(50), default="SUCCESS")
    payment_time = Column(DateTime, default=lambda: datetime.now(timezone.utc))

    # Phase 2 Additions (Step 3)
    payment_reference = Column(String(100), unique=True, index=True, nullable=False)
    payment_purpose = Column(String(50), default="LEGACY_CHECKOUT", nullable=False)
    gateway = Column(String(50), default="SIMULATED", nullable=False)
    gateway_order_id = Column(String(100), index=True, nullable=True)
    gateway_payment_id = Column(String(100), nullable=True)
    failure_reason = Column(Text, nullable=True)
    metadata_json = Column("metadata", Text, nullable=True)

    session = relationship("ParkingSession", back_populates="payments")
    reservation = relationship("Reservation", back_populates="payments")


class PaymentWebhook(Base):
    __tablename__ = "payment_webhooks"

    event_id = Column(String(100), primary_key=True)
    gateway = Column(String(50), default="RAZORPAY", nullable=False)
    event_type = Column(String(100), nullable=False)
    payload = Column(Text, nullable=False)
    status = Column(String(20), default="RECEIVED", nullable=False)
    received_at = Column(DateTime, default=lambda: datetime.now(timezone.utc), nullable=False)
    processed_at = Column(DateTime, nullable=True)
    error_message = Column(Text, nullable=True)


class OccupancyLog(Base):
    __tablename__ = "occupancy_logs"

    id = Column(Integer, primary_key=True, index=True)
    slot_id = Column(Integer, ForeignKey("parking_slots.id", ondelete="CASCADE"), nullable=False, index=True)
    camera_id = Column(Integer, ForeignKey("cameras.id", ondelete="SET NULL"), nullable=True, index=True)
    previous_status = Column(String(50), nullable=False)
    new_status = Column(String(50), nullable=False)
    confidence = Column(Float, default=1.0)
    detection_source = Column(String(50), default="AI_YOLO")  # AI_YOLO, MANUAL_OVERRIDE, SYSTEM
    triggered_at = Column(DateTime, default=lambda: datetime.now(timezone.utc), index=True)

    slot = relationship("ParkingSlot", back_populates="occupancy_logs")
    camera = relationship("Camera", back_populates="occupancy_logs")


class Notification(Base):
    __tablename__ = "notifications"

    id = Column(Integer, primary_key=True, index=True)
    user_id = Column(Integer, ForeignKey("users.id", ondelete="CASCADE"), nullable=False, index=True)
    title = Column(String(255), nullable=False)
    message = Column(Text, nullable=False)
    notification_type = Column(String(50), default="info")  # reservation, session, alert, system
    is_read = Column(Boolean, default=False)
    created_at = Column(DateTime, default=lambda: datetime.now(timezone.utc), index=True)

    user = relationship("User", back_populates="notifications")


class AuditLog(Base):
    __tablename__ = "audit_logs"

    id = Column(Integer, primary_key=True, index=True)
    user_id = Column(Integer, ForeignKey("users.id", ondelete="SET NULL"), nullable=True, index=True)
    action = Column(String(100), nullable=False)
    entity_type = Column(String(100), nullable=False)
    entity_id = Column(String(100), nullable=True)
    details = Column(Text, nullable=True)
    ip_address = Column(String(50), nullable=True)
    timestamp = Column(DateTime, default=lambda: datetime.now(timezone.utc), index=True)

    user = relationship("User", back_populates="audit_logs")
