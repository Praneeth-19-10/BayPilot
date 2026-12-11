import math
from datetime import datetime, timedelta
from decimal import Decimal
from typing import List, Optional, Any, Dict
from pydantic import BaseModel, EmailStr, Field, field_validator, model_validator

# --- User & Auth Schemas ---

class UserRegister(BaseModel):
    email: EmailStr
    password: str = Field(min_length=6)
    full_name: str
    phone: Optional[str] = None
    role: Optional[str] = "customer"

class UserLogin(BaseModel):
    email: EmailStr
    password: str

class UserResponse(BaseModel):
    id: int
    email: EmailStr
    full_name: str
    phone: Optional[str]
    role: str
    created_at: datetime

    class Config:
        from_attributes = True

class UserUpdate(BaseModel):
    full_name: Optional[str] = Field(None, min_length=2, max_length=100)
    phone: Optional[str] = Field(None, max_length=20)

class Token(BaseModel):
    access_token: str
    token_type: str = "bearer"
    user: UserResponse

class TokenPayload(BaseModel):
    sub: Optional[str] = None
    role: Optional[str] = None
    exp: Optional[int] = None

# --- Vehicle Schemas ---

class VehicleCreate(BaseModel):
    license_plate: str
    vehicle_type: str = "car"  # car, motorcycle, ev, suv
    make: Optional[str] = None
    model: Optional[str] = None
    color: Optional[str] = None
    is_default: Optional[bool] = False

class VehicleResponse(BaseModel):
    id: int
    license_plate: str
    vehicle_type: str
    make: Optional[str]
    model: Optional[str]
    color: Optional[str]
    is_default: bool
    created_at: datetime

    class Config:
        from_attributes = True

class VehicleUpdate(BaseModel):
    make: Optional[str] = None
    model: Optional[str] = None
    color: Optional[str] = None
    vehicle_type: Optional[str] = None
    is_default: Optional[bool] = None

# --- Notification Schemas ---

class NotificationResponse(BaseModel):
    id: int
    user_id: int
    title: str
    message: str
    notification_type: str = "info"
    is_read: bool = False
    created_at: datetime

    class Config:
        from_attributes = True

class NotificationReadUpdate(BaseModel):
    is_read: bool = True

# --- Mall & Floor Schemas ---

class MallResponse(BaseModel):
    id: int
    name: str
    slug: str
    address: str
    city: str
    latitude: Optional[float]
    longitude: Optional[float]
    image_url: Optional[str]
    description: Optional[str]
    total_floors: int
    ev_charging_available: bool
    accessible_parking_available: bool
    base_hourly_rate: float
    contact_number: Optional[str]
    total_capacity: int = 0
    available_count: int = 0
    is_active: bool
    grace_period_minutes: int = 15
    overstay_penalty_rate: Decimal = Decimal("30.00")
    overstay_interval_minutes: int = 15
    currency: str = "INR"
    full_refund_cutoff_minutes: int = 60
    partial_refund_cutoff_minutes: int = 15
    partial_refund_percentage: Decimal = Decimal("50.00")

    class Config:
        from_attributes = True

class FloorSummary(BaseModel):
    id: int
    floor_code: str
    name: str
    floor_level: int
    total_slots: int
    available_slots: int = 0
    occupied_slots: int = 0
    reserved_slots: int = 0
    maintenance_slots: int = 0
    ev_slots: int
    accessible_slots: int
    is_active: bool

    class Config:
        from_attributes = True

class BookingPolicyResponse(BaseModel):
    mall_id: int
    base_hourly_rate: float
    currency: str = "INR"
    interval_minutes: int = 15
    min_duration_minutes: int = 60
    max_duration_minutes: int = 1440
    duration_step_minutes: int = 30
    advance_booking_days: int = 30
    is_24_hours: bool = True
    opening_time: str = "00:00"
    closing_time: str = "23:59"
    timezone: str = "Asia/Kolkata"

class MallDetailResponse(MallResponse):
    floors: List[FloorSummary] = []
    booking_policy: Optional[BookingPolicyResponse] = None

# --- Zone & Slot Schemas ---

class ParkingZoneResponse(BaseModel):
    id: int
    floor_id: int
    code: str
    name: str
    zone_type: str = "standard"

    class Config:
        from_attributes = True

class SlotTimeWindow(BaseModel):
    start_time: datetime
    end_time: datetime
    is_own_booking: bool = False
    reservation_code: Optional[str] = None

class ParkingSlotResponse(BaseModel):
    id: int
    floor_id: int
    zone_id: Optional[int]
    slot_code: str
    bay_type: str
    physical_status: str
    is_reserved: bool = False
    active_reservation_id: Optional[int] = None
    reserved_windows: List[SlotTimeWindow] = []
    distance_to_entrance: float
    x_pos: float
    y_pos: float
    width: float
    height: float
    rotation: float
    is_active: bool
    polygon_coordinates: Optional[List[List[float]]] = None

    class Config:
        from_attributes = True

class FloorSlotsResponse(BaseModel):
    floor: FloorSummary
    slots: List[ParkingSlotResponse]
    zones: List[ParkingZoneResponse] = []

class SlotAvailabilityResponse(BaseModel):
    slot_id: int
    slot_code: str
    floor_id: int
    mall_id: int
    physical_status: str
    is_available_for_interval: bool
    reason: Optional[str] = None
    start_time: datetime
    end_time: datetime
    duration_minutes: int
    hourly_rate: float
    estimated_amount: float
    currency: str = "INR"
    conflicting_intervals_count: int = 0
    reserved_windows: List[SlotTimeWindow] = []

# --- Recommendation Schemas ---

class RecommendationRequest(BaseModel):
    floor_id: int
    vehicle_type: Optional[str] = "car"
    need_ev: Optional[bool] = False
    need_accessible: Optional[bool] = False
    preferred_zone: Optional[str] = None

class RecommendedSlot(BaseModel):
    slot: ParkingSlotResponse
    score: float
    distance: float
    reasons: List[str]

class RecommendationResponse(BaseModel):
    recommended_slot: Optional[RecommendedSlot] = None
    alternative_slots: List[RecommendedSlot] = []
    total_available_evaluated: int = 0

# --- Reservation Schemas ---

class ReservationCreate(BaseModel):
    slot_id: int
    start_time: Optional[datetime] = None
    end_time: Optional[datetime] = None
    duration_hours: int = Field(default=2, ge=1, le=24)
    vehicle_id: Optional[int] = None
    license_plate: Optional[str] = None
    status: Optional[str] = None
    mall_id: Optional[int] = None
    floor_id: Optional[int] = None

class ReservationResponse(BaseModel):
    id: int
    reservation_code: str
    user_id: int
    slot_id: int
    slot_code: str
    floor_code: str
    mall_name: str
    vehicle_id: Optional[int]
    vehicle_plate: Optional[str]
    start_time: datetime
    end_time: datetime
    status: str
    payment_status: Optional[str] = "UNKNOWN"
    qr_token: Optional[str] = None
    total_amount: float
    created_at: datetime
    expires_at: Optional[datetime] = None
    hold_duration_minutes: Optional[int] = None

    class Config:
        from_attributes = True

    @model_validator(mode="after")
    def mask_unconfirmed_qr_token(self) -> "ReservationResponse":
        # Only expose qr_token when status == CONFIRMED and payment_status == PAID
        # Never expose qr_token for FAILED, CANCELLED, PENDING_PAYMENT, or CONFIRMED-but-unpaid
        # Never expose sentinel token starting with UNPAID_
        is_confirmed_and_paid = (
            self.status == "CONFIRMED"
            and (self.payment_status or "").upper() == "PAID"
            and not (self.qr_token and self.qr_token.startswith("UNPAID_"))
        )
        if not is_confirmed_and_paid:
            self.qr_token = None

        if self.status in ("PENDING_PAYMENT", "PENDING") and self.created_at and self.expires_at is None:
            from backend.app.core.config import settings
            self.expires_at = self.created_at + timedelta(minutes=settings.RESERVATION_PAYMENT_WINDOW_MINUTES)
            self.hold_duration_minutes = settings.RESERVATION_PAYMENT_WINDOW_MINUTES
        return self

# --- QR & Parking Session Schemas ---

class QRValidationRequest(BaseModel):
    qr_token: str

class EntranceValidationRequest(BaseModel):
    qr_token: str
    gate_id: Optional[str] = "MAIN_GATE_01"
    mall_id: Optional[int] = None

class EntranceValidationResponse(BaseModel):
    decision: str  # AUTHORIZED, PENDING_PAYMENT, RESERVATION_EXPIRED, RESERVATION_CANCELLED, INVALID_QR, DUPLICATE_SCAN, NOT_YET_VALID, EXPIRED_VALIDITY_WINDOW, WRONG_FACILITY, BOOKING_NOT_CONFIRMED
    authorized: bool
    barrier_action: str  # OPEN or KEEP_CLOSED
    reason: str
    reservation_code: Optional[str] = None
    slot_code: Optional[str] = None
    floor_code: Optional[str] = None
    mall_name: Optional[str] = None
    vehicle_plate: Optional[str] = None
    customer_name: Optional[str] = None
    valid_from: Optional[datetime] = None
    valid_until: Optional[datetime] = None
    server_timestamp: datetime
    disclaimer: str = "SOFTWARE SIMULATION ONLY — No physical boom barrier or on-site hardware has been activated."

class CheckInRequest(BaseModel):
    qr_token: str
    gate_id: Optional[str] = "MAIN_GATE_01"

class CheckInResponse(BaseModel):
    success: bool
    message: str
    barrier_open: bool = True  # Software simulation compatibility: does not indicate physical hardware activation
    session_id: int
    session_code: str
    slot_code: str
    floor_code: str
    mall_name: str
    entry_time: datetime
    disclaimer: str = "SOFTWARE SIMULATION ONLY — No physical boom barrier or on-site hardware has been activated."

class CheckOutRequest(BaseModel):
    session_id: Optional[int] = None
    session_code: Optional[str] = None
    slot_code: Optional[str] = None

class CheckOutResponse(BaseModel):
    success: bool
    message: str
    session_id: int
    duration_minutes: int
    total_fee: float
    payment_status: str
    exit_time: datetime
    # Step 5 API Contract Exposure
    is_late_departure: bool = False
    is_within_grace: bool = False
    is_overstay: bool = False
    overstay_penalty_fee: Decimal = Decimal("0.00")
    session_code: Optional[str] = None
    slot_code: Optional[str] = None
    base_fee: Optional[float] = 0.0
    checkout_payment_status: Optional[str] = "NOT_REQUIRED"
    exit_barrier_status: Optional[str] = "SIMULATED_OPENED"
    disclaimer: str = "SOFTWARE SIMULATION ONLY — No physical boom barrier or on-site hardware has been activated."

class ParkingSessionResponse(BaseModel):
    id: int
    session_code: str
    reservation_id: Optional[int]
    slot_id: int
    slot_code: str
    floor_code: str
    mall_name: str
    user_id: int
    entry_time: datetime
    exit_time: Optional[datetime]
    status: str
    total_duration_minutes: int
    total_fee: float
    payment_status: str

    # Step 3 & Step 5 Overstay Breakdown
    overstay_raw_minutes: int = 0
    grace_period_applied_minutes: int = 0
    chargeable_overstay_minutes: int = 0
    overstay_penalty_fee: Decimal = Decimal("0.00")
    checkout_payment_status: str = "NOT_REQUIRED"
    exit_barrier_status: str = "LOCKED"
    actual_exit_time: Optional[datetime] = None

    # Step 5 API Contract Exposure (Response Semantics)
    is_late_departure: bool = False
    is_within_grace: bool = False
    is_overstay: bool = False
    vehicle_plate: Optional[str] = None

    class Config:
        from_attributes = True

class ActiveSessionDetailResponse(ParkingSessionResponse):
    booked_end_time: Optional[datetime] = None
    scheduled_start_time: Optional[datetime] = None
    server_current_time: datetime
    grace_period_minutes: int = 15
    overstay_penalty_rate: Decimal = Decimal("30.00")
    overstay_interval_minutes: int = 15
    base_hourly_rate: float = 40.0

    class Config:
        from_attributes = True

# --- Camera & AI Schemas ---

class CameraSlotMappingCreate(BaseModel):
    slot_id: int
    polygon_coordinates: List[List[float]]  # list of [x, y] normalized points

class CameraSlotMappingResponse(BaseModel):
    id: int
    camera_id: int
    slot_id: int
    slot_code: str
    polygon_coordinates: List[List[float]]

class CameraCreate(BaseModel):
    mall_id: int
    floor_id: int
    camera_code: str
    name: str
    source_type: str = "DEMO"
    source_url: Optional[str] = None
    confidence_threshold: Optional[float] = 0.35

class CameraUpdate(BaseModel):
    name: Optional[str] = None
    source_type: Optional[str] = None
    source_url: Optional[str] = None
    confidence_threshold: Optional[float] = None
    status: Optional[str] = None

class CameraResponse(BaseModel):
    id: int
    mall_id: int
    floor_id: int
    camera_code: str
    name: str
    source_type: str
    status: str
    confidence_threshold: float
    last_heartbeat: Optional[datetime]
    mappings: List[CameraSlotMappingResponse] = []

    class Config:
        from_attributes = True

class OccupancyEventSchema(BaseModel):
    camera_code: str
    slot_code: str
    occupancy_state: str  # AVAILABLE, OCCUPIED, UNKNOWN
    confidence: float
    vehicle_class: Optional[str] = "car"
    frame_timestamp: datetime
    mall_id: Optional[int] = None
    floor_id: Optional[int] = None

    @field_validator("camera_code", "slot_code")
    @classmethod
    def validate_non_blank_code(cls, v: str) -> str:
        cleaned = v.strip()
        if not cleaned:
            raise ValueError("must not be blank")
        return cleaned

    @field_validator("confidence", mode="before")
    @classmethod
    def validate_confidence_range(cls, v: Any) -> float:
        if isinstance(v, bool) or not isinstance(v, (int, float)):
            raise ValueError("confidence must be a finite numeric value between 0.0 and 1.0")
        val = float(v)
        if not math.isfinite(val):
            # Reject non-finite floats cleanly before FastAPI's validation handler attempts
            # json.dumps on raw NaN/Infinity input values.
            from fastapi import HTTPException, status as http_status
            raise HTTPException(
                status_code=http_status.HTTP_422_UNPROCESSABLE_ENTITY,
                detail={
                    "status": "rejected",
                    "reason": "INVALID_CONFIDENCE",
                    "message": "Confidence must be a finite numeric value between 0.0 and 1.0",
                },
            )
        if val < 0.0 or val > 1.0:
            raise ValueError("confidence must be finite and within [0.0, 1.0]")
        return val

    @field_validator("occupancy_state")
    @classmethod
    def validate_supported_state(cls, v: str) -> str:
        normalized = v.strip().upper()
        if normalized not in {"AVAILABLE", "OCCUPIED", "UNKNOWN"}:
            raise ValueError(
                f"Unsupported occupancy_state '{v}'. Supported states: AVAILABLE, OCCUPIED, UNKNOWN"
            )
        return normalized

class OccupancyBatchEventSchema(BaseModel):
    camera_code: str
    events: List[OccupancyEventSchema]

# --- Admin Schemas ---

class AdminDashboardStats(BaseModel):
    total_capacity: int
    total_available: int
    total_occupied: int
    total_reserved: int
    total_maintenance: int
    total_unknown: Optional[int] = 0
    occupancy_rate_percentage: float
    active_reservations: int
    active_sessions: int
    overstay_sessions: Optional[int] = 0
    total_cameras: int
    online_cameras: int
    offline_cameras: Optional[int] = 0
    today_estimated_revenue: float
    verified_collected_revenue: Optional[float] = 0.0
    prepaid_reservation_revenue: Optional[float] = 0.0
    pending_penalty_revenue: Optional[float] = 0.0
    simulated_revenue: Optional[float] = 0.0
    selected_mall_id: Optional[int] = None
    selected_mall_name: Optional[str] = None

class AdminAnalyticsResponse(BaseModel):
    stats: AdminDashboardStats
    hourly_occupancy: List[Dict[str, Any]]
    floor_breakdown: List[Dict[str, Any]]
    bay_type_distribution: List[Dict[str, Any]]
    recent_events: List[Dict[str, Any]]

# --- Payment & Gateway Schemas (Step 7) ---

class PaymentInitiateRequest(BaseModel):
    reservation_id: int
    payment_purpose: str = "INITIAL_RESERVATION"

class PaymentInitiateResponse(BaseModel):
    order_id: str
    amount_paise: int
    amount_rupees: str
    currency: str = "INR"
    razorpay_key_id: str
    reservation_id: int
    reservation_code: str
    expires_at: datetime
    payment_reference: Optional[str] = None

class PaymentVerifyRequest(BaseModel):
    razorpay_order_id: str
    razorpay_payment_id: str
    razorpay_signature: str

class PaymentVerifyResponse(BaseModel):
    status: str
    payment_status: str
    reservation_id: int
    reservation_code: str
    qr_token: Optional[str] = None
    slot_code: str
    start_time: datetime
    end_time: datetime

class PaymentHistoryItem(BaseModel):
    id: int
    payment_reference: str
    payment_purpose: str
    amount: float
    currency: str = "INR"
    gateway: str
    gateway_order_id: Optional[str] = None
    gateway_payment_id: Optional[str] = None
    status: str
    payment_time: Optional[datetime] = None
    reservation_id: Optional[int] = None
    reservation_code: Optional[str] = None
    created_at: Optional[datetime] = None

    class Config:
        from_attributes = True

class PaymentHistoryResponse(BaseModel):
    items: List[PaymentHistoryItem]
    total: int


# --- Admin AI Space Discovery Schemas ---

class SpaceDiscoveryAnalyzeRequest(BaseModel):
    sample_count: int = Field(default=12, ge=4, le=24)


class SpaceDiscoveryValidatePolygonRequest(BaseModel):
    polygon_norm: List[List[Any]]
    other_polygons: Optional[List[List[List[Any]]]] = None


class SpaceDiscoveryDecisionInput(BaseModel):
    candidate_id: str = Field(..., min_length=1, max_length=64)
    decision: str = Field(..., min_length=1, max_length=32)
    corrected_polygon_norm: Optional[List[List[Any]]] = None
    slot_code: Optional[str] = Field(default=None, max_length=50)
    bay_type: Optional[str] = Field(default=None, max_length=32)
    zone_id: Optional[int] = None
    angle_deg: Optional[float] = None
    initial_status: Optional[str] = Field(default=None, max_length=32)
    note: Optional[str] = Field(default=None, max_length=500)


class SpaceDiscoveryManualBayInput(BaseModel):
    candidate_id: Optional[str] = Field(default=None, max_length=64)
    slot_code: str = Field(..., min_length=1, max_length=50)
    bay_type: Optional[str] = Field(default="standard", max_length=32)
    polygon_norm: List[List[Any]]
    zone_id: Optional[int] = None
    angle_deg: Optional[float] = None
    initial_status: Optional[str] = Field(default=None, max_length=32)
    note: Optional[str] = Field(default=None, max_length=500)


class SpaceDiscoveryDraftSaveRequest(BaseModel):
    mall_id: Optional[int] = None
    floor_id: Optional[int] = None
    camera_id: Optional[int] = None
    camera_code: Optional[str] = Field(default=None, max_length=64)
    reference_timestamp_seconds: Optional[float] = Field(default=None, ge=0.0)
    reject_overlaps: bool = False
    decisions: List[SpaceDiscoveryDecisionInput] = Field(default_factory=list)
    manual_bays: List[SpaceDiscoveryManualBayInput] = Field(default_factory=list)
    notes: Optional[str] = Field(default=None, max_length=1000)
    map_name: Optional[str] = Field(default=None, max_length=120)
    workflow_type: Optional[str] = Field(default=None, max_length=32)


class SpaceDiscoveryForkManualMapRequest(BaseModel):
    mall_id: Optional[int] = None
    floor_id: Optional[int] = None
    map_name: Optional[str] = Field(default=None, max_length=120)


class SpaceDiscoveryUploadInitRequest(BaseModel):
    filename: str = Field(..., min_length=1, max_length=255)
    total_bytes: int = Field(..., ge=1)
    sha256: str = Field(..., min_length=64, max_length=64)
    mall_id: Optional[int] = None
    floor_id: Optional[int] = None
    chunk_size: int = Field(default=1048576, ge=65536, le=4194304)
    allow_duplicate: bool = False
    workflow_type: Optional[str] = Field(default=None, max_length=32)
    map_name: Optional[str] = Field(default=None, max_length=120)


class SpaceDiscoveryUploadCompleteRequest(BaseModel):
    sha256: Optional[str] = Field(default=None, min_length=64, max_length=64)
    allow_duplicate: bool = False


class SpaceDiscoveryApproveRequest(BaseModel):
    mall_id: Optional[int] = None
    floor_id: Optional[int] = None


class SpaceDiscoveryPublishRequest(BaseModel):
    mall_id: Optional[int] = None
    floor_id: Optional[int] = None
    camera_id: Optional[int] = None
    camera_code: Optional[str] = Field(default=None, max_length=50)
    zone_id: Optional[int] = None


class ManualVehicleKeyframeInput(BaseModel):
    timestamp_seconds: float = Field(..., ge=0.0)
    norm_box: List[float] = Field(..., min_length=4, max_length=4)
    associated_space_id: Optional[str] = Field(default=None, max_length=64)


class ManualVehicleTrackInput(BaseModel):
    manual_track_id: str = Field(..., min_length=1, max_length=32)
    track_label: Optional[str] = Field(default=None, max_length=32)
    vehicle_class: str = Field(default="car")
    associated_space_id: Optional[str] = Field(default=None, max_length=64)
    replaces_track_id: Optional[int] = None
    exit_timestamp_seconds: Optional[float] = Field(default=None, ge=0.0)
    notes: Optional[str] = Field(default=None, max_length=255)
    keyframes: List[ManualVehicleKeyframeInput] = Field(..., min_length=1)


class ManualVehicleTracksSaveRequest(BaseModel):
    manual_tracks: List[ManualVehicleTrackInput] = Field(default_factory=list)


class OccupancyReplayStartRequest(BaseModel):
    processing_fps: float = Field(default=6.0, ge=1.0, le=15.0)
    processing_imgsz: Optional[int] = Field(default=None, ge=320, le=1280)
    confidence_threshold: float = Field(default=0.35, ge=0.1, le=0.95)
    confirmation_threshold: int = Field(default=3, ge=1, le=10)
    unknown_threshold: int = Field(default=5, ge=1, le=20)
    tracking_mode: str = Field(default="AUTOMATIC")
    manual_tracks: Optional[List[ManualVehicleTrackInput]] = None



