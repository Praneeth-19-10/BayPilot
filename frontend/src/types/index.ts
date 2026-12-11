export interface User {
  id: number;
  email: string;
  full_name: string;
  phone?: string;
  role: 'customer' | 'admin';
  created_at: string;
}

export interface AuthResponse {
  access_token: string;
  token_type: string;
  user: User;
}

export interface Vehicle {
  id: number;
  license_plate: string;
  vehicle_type: string;
  make?: string;
  model?: string;
  color?: string;
  is_default: boolean;
}

export interface FloorSummary {
  id: number;
  floor_code: string;
  name: string;
  floor_level: number;
  total_slots: number;
  available_slots: number;
  occupied_slots: number;
  reserved_slots: number;
  maintenance_slots: number;
  ev_slots: number;
  accessible_slots: number;
  is_active: boolean;
}

export interface Mall {
  id: number;
  name: string;
  slug: string;
  address: string;
  city: string;
  latitude?: number;
  longitude?: number;
  image_url?: string;
  description?: string;
  total_floors: number;
  ev_charging_available: boolean;
  accessible_parking_available: boolean;
  base_hourly_rate: number;
  contact_number?: string;
  total_capacity: number;
  available_count: number;
  is_active: boolean;
  floors?: FloorSummary[];
}

export type PhysicalStatus = 'AVAILABLE' | 'OCCUPIED' | 'UNKNOWN' | 'MAINTENANCE';
export type BayType = 'standard' | 'ev' | 'accessible' | 'compact';

export interface ParkingSlot {
  id: number;
  floor_id: number;
  zone_id?: number;
  slot_code: string;
  bay_type: BayType;
  physical_status: PhysicalStatus;
  is_reserved: boolean;
  active_reservation_id?: number;
  distance_to_entrance: number;
  x_pos: number;
  y_pos: number;
  width: number;
  height: number;
  rotation: number;
  is_active: boolean;
}

export interface RecommendedSlot {
  slot: ParkingSlot;
  score: number;
  distance: number;
  reasons: string[];
}

export interface RecommendationResponse {
  recommended_slot: RecommendedSlot | null;
  alternative_slots: RecommendedSlot[];
  total_available_evaluated: number;
}

export interface Reservation {
  id: number;
  reservation_code: string;
  user_id: number;
  slot_id: number;
  slot_code: string;
  floor_code: string;
  mall_name: string;
  vehicle_id?: number;
  vehicle_plate?: string;
  start_time: string;
  end_time: string;
  status: 'PENDING' | 'CONFIRMED' | 'CHECKED_IN' | 'COMPLETED' | 'CANCELLED' | 'EXPIRED';
  qr_token: string;
  total_amount: number;
  created_at: string;
}

export interface ParkingSession {
  id: number;
  session_code: string;
  reservation_id?: number;
  slot_id: number;
  slot_code: string;
  floor_code: string;
  mall_name: string;
  user_id: number;
  entry_time: string;
  exit_time?: string;
  status: 'ACTIVE' | 'COMPLETED';
  total_duration_minutes: number;
  total_fee: number;
  payment_status: string;
  booked_end_time?: string | null;
  scheduled_start_time?: string | null;
  server_current_time?: string;
  grace_period_minutes?: number;
  overstay_penalty_rate?: number | string;
  overstay_interval_minutes?: number;
  base_hourly_rate?: number;
  is_late_departure?: boolean;
  is_within_grace?: boolean;
  is_overstay?: boolean;
  overstay_raw_minutes?: number;
  grace_period_applied_minutes?: number;
  chargeable_overstay_minutes?: number;
  overstay_penalty_fee?: number | string;
  checkout_payment_status?: string;
  exit_barrier_status?: string;
  actual_exit_time?: string | null;
}

export interface CheckOutResponse {
  success: boolean;
  message: string;
  session_id: number;
  duration_minutes: number;
  total_fee: number;
  payment_status: string;
  exit_time: string;
  is_late_departure?: boolean;
  is_within_grace?: boolean;
  is_overstay?: boolean;
  overstay_penalty_fee?: number | string;
}

export interface AdminStats {
  total_capacity: number;
  total_available: number;
  total_occupied: number;
  total_reserved: number;
  total_maintenance: number;
  total_unknown?: number;
  occupancy_rate_percentage: number;
  active_reservations: number;
  active_sessions: number;
  overstay_sessions?: number;
  total_cameras: number;
  online_cameras: number;
  offline_cameras?: number;
  today_estimated_revenue: number;
  verified_collected_revenue?: number;
  prepaid_reservation_revenue?: number;
  pending_penalty_revenue?: number;
  simulated_revenue?: number;
  selected_mall_id?: number | null;
  selected_mall_name?: string | null;
}

export interface AdminAnalytics {
  stats: AdminStats;
  hourly_occupancy: { hour: string; occupancy: number; reservations: number }[];
  floor_breakdown: {
    floor_id: number;
    floor_code: string;
    name: string;
    total: number;
    available: number;
    occupied: number;
    occupancy_rate: number;
  }[];
  bay_type_distribution: { type: string; count: number }[];
  recent_events: {
    id: number;
    slot_code: string;
    camera_code: string;
    previous_status: string;
    new_status: string;
    confidence: number;
    timestamp: string;
  }[];
}

export interface AdminMallSummary {
  id: number;
  name: string;
  slug: string;
  city: string;
  address: string;
  base_hourly_rate: number;
  grace_period_minutes: number;
  overstay_penalty_rate: number;
  currency: string;
  total_floors: number;
  total_capacity: number;
  available_count: number;
  occupied_count: number;
  maintenance_count: number;
  reserved_count?: number;
  unknown_count?: number;
  utilization_percentage: number;
  total_cameras: number;
  online_cameras: number;
  active_sessions: number;
  status: string;
  is_active?: boolean;
}

export interface AdminFloorDetail {
  id: number;
  mall_id: number;
  mall_name: string;
  floor_code: string;
  name: string;
  floor_level: number;
  total_slots: number;
  available_slots: number;
  bookable_available_slots?: number;
  reserved_slots?: number;
  active_reservations?: number;
  occupied_slots: number;
  maintenance_slots: number;
  unknown_slots?: number;
  is_active: boolean;
}

export interface SlotTransitionLog {
  id: number;
  previous_status: string;
  new_status: string;
  confidence: number;
  detection_source: string;
  camera_code?: string | null;
  triggered_at?: string | null;
}

export interface AdminSlotDetail {
  id: number;
  mall_id?: number | null;
  mall_name?: string | null;
  floor_id: number;
  floor_code?: string | null;
  floor_name?: string | null;
  zone_id?: number | null;
  zone_code?: string | null;
  zone_name?: string | null;
  slot_code: string;
  bay_type: BayType;
  physical_status: PhysicalStatus;
  operational_status?: 'AVAILABLE' | 'RESERVED' | 'OCCUPIED' | 'MAINTENANCE' | 'UNKNOWN';
  is_reserved: boolean;
  has_active_session: boolean;
  active_reservation_id?: number | null;
  active_reservation_code?: string | null;
  reservation_status?: string | null;
  reservation_start_time?: string | null;
  reservation_end_time?: string | null;
  active_session_id?: number | null;
  active_session_code?: string | null;
  session_status?: string | null;
  session_entry_time?: string | null;
  customer_name?: string | null;
  vehicle_plate?: string | null;
  camera_id?: number | null;
  camera_code?: string | null;
  camera_name?: string | null;
  camera_status?: string | null;
  camera_last_heartbeat?: string | null;
  distance_to_entrance?: number | null;
  x_pos: number;
  y_pos: number;
  width: number;
  height: number;
  rotation: number;
  is_active?: boolean;
  last_status_change?: string | null;
  recent_logs?: SlotTransitionLog[];
}

export interface CameraMapping {
  id: number;
  slot_id: number;
  slot_code: string;
  polygon: number[][];
}

export interface AdminCameraDetail {
  id: number;
  camera_code: string;
  name: string;
  mall_id: number;
  mall_name: string;
  floor_id: number;
  floor_code: string;
  source_type: string;
  status: 'ONLINE' | 'OFFLINE';
  last_heartbeat: string | null;
  heartbeat_age_seconds: number;
  is_heartbeat_fresh: boolean;
  confidence_threshold: number;
  detection_mode: string;
  mapped_slots_count: number;
  mappings: CameraMapping[];
  stream_url: string | null;
}

export interface AdminSessionDetail {
  id: number;
  session_code: string;
  reservation_code?: string | null;
  customer_name: string;
  customer_email: string;
  license_plate: string;
  mall_name: string;
  floor_code: string;
  slot_code: string;
  entry_time: string;
  exit_time?: string | null;
  scheduled_start_time?: string | null;
  scheduled_end_time?: string | null;
  status: 'ACTIVE' | 'COMPLETED';
  total_duration_minutes: number;
  total_fee: number;
  payment_status: string;
  checkout_payment_status?: string | null;
  is_overstay: boolean;
  is_within_grace: boolean;
  overstay_raw_minutes: number;
  grace_period_applied_minutes: number;
  chargeable_overstay_minutes: number;
  overstay_penalty_fee: number;
  exit_barrier_status?: string | null;
}

export interface FinancialLedgerItem {
  id: number;
  payment_reference: string;
  session_id?: number | null;
  reservation_id?: number | null;
  user_id: number;
  amount: number;
  currency: string;
  status: string;
  payment_purpose?: string;
  gateway?: string;
  failure_reason?: string | null;
  payment_time: string;
}

export interface AdminFinancials {
  verified_collected_revenue: number;
  prepaid_reservation_revenue: number;
  outstanding_penalties: number;
  failed_payments_amount: number;
  simulated_pending_amount: number;
  currency: string;
  gateway_status: string;
  ledger_items: FinancialLedgerItem[];
}

export interface AdminAlert {
  id: string;
  severity: 'CRITICAL' | 'WARNING' | 'INFO';
  category: string;
  title: string;
  message: string;
  mall_id?: number;
  floor_id?: number;
  timestamp: string;
  status: 'OPEN' | 'RESOLVED';
}

export interface GateAttempt {
  id: number;
  gate_id: string;
  action: string;
  reservation_code: string;
  authorized: boolean;
  details: string;
  timestamp: string;
}

export interface AdminGateStatus {
  gate_id: string;
  gate_name: string;
  operator: string;
  barrier_simulation_mode: string;
  disclaimer: string;
  recent_attempts: GateAttempt[];
}

export interface SubsystemHealth {
  status: string;
  [key: string]: any;
}

export interface AdminSystemHealth {
  timestamp: string;
  overall_status: 'HEALTHY' | 'DEGRADED';
  subsystems: {
    fastapi: SubsystemHealth;
    sqlite_database: SubsystemHealth;
    websocket_hub: SubsystemHealth;
    ai_camera_service: SubsystemHealth;
    facility_scheduler: SubsystemHealth;
    camera_heartbeat_reaper: SubsystemHealth;
  };
  disclaimer: string;
}

export interface AdminAuditLog {
  id: number;
  user_id?: number | null;
  actor: string;
  role: string;
  action: string;
  entity_type: string;
  entity_id?: string | null;
  details: string;
  timestamp: string;
}

export interface AdminUserDetail {
  id: number;
  email: string;
  full_name: string;
  role: string;
  phone?: string | null;
  vehicle_count: number;
  reservation_count: number;
  created_at: string;
}

export interface AdminReservationDetail {
  id: number;
  reservation_code: string;
  user_id: number;
  customer_name: string;
  customer_email: string;
  slot_code: string;
  floor_code: string;
  mall_name: string;
  vehicle_plate: string;
  start_time: string;
  end_time: string;
  status: string;
  payment_status: string;
  total_amount: number;
  qr_token: string;
  created_at: string;
}
