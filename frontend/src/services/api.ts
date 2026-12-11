import {
  AuthResponse, User, Mall, FloorSummary, ParkingSlot,
  RecommendationResponse, Reservation, ParkingSession, CheckOutResponse,
  AdminStats, AdminAnalytics, AdminMallSummary, AdminFloorDetail,
  AdminSlotDetail, AdminCameraDetail, AdminSessionDetail,
  AdminFinancials, AdminAlert, AdminGateStatus, AdminSystemHealth,
  AdminAuditLog, AdminUserDetail, AdminReservationDetail
} from '../types';

const API_BASE = 'http://127.0.0.1:8000/api';

function getHeaders(isJson = true): HeadersInit {
  const headers: Record<string, string> = {};
  if (isJson) headers['Content-Type'] = 'application/json';
  const token = localStorage.getItem('parksmart_token');
  if (token) {
    headers['Authorization'] = `Bearer ${token}`;
  }
  return headers;
}

async function handleResponse<T>(res: Response): Promise<T> {
  if (!res.ok) {
    const errorData = await res.json().catch(() => ({ detail: res.statusText }));
    throw new Error(errorData.detail || `Request failed with status ${res.status}`);
  }
  return res.json();
}

export const api = {
  // Auth
  async login(email: string, password: string): Promise<AuthResponse> {
    const res = await fetch(`${API_BASE}/auth/login`, {
      method: 'POST',
      headers: getHeaders(),
      body: JSON.stringify({ email, password }),
    });
    return handleResponse<AuthResponse>(res);
  },

  async register(data: { email: string; password: string; full_name: string; phone?: string; role?: string }): Promise<AuthResponse> {
    const res = await fetch(`${API_BASE}/auth/register`, {
      method: 'POST',
      headers: getHeaders(),
      body: JSON.stringify(data),
    });
    return handleResponse<AuthResponse>(res);
  },

  async getMe(): Promise<User> {
    const res = await fetch(`${API_BASE}/auth/me`, {
      headers: getHeaders(),
    });
    return handleResponse<User>(res);
  },

  // Malls & Floors
  async getMalls(): Promise<Mall[]> {
    const res = await fetch(`${API_BASE}/malls`, {
      headers: getHeaders(),
    });
    return handleResponse<Mall[]>(res);
  },

  async getMall(mallId: number): Promise<Mall> {
    const res = await fetch(`${API_BASE}/malls/${mallId}`, {
      headers: getHeaders(),
    });
    return handleResponse<Mall>(res);
  },

  async getMallFloors(mallId: number): Promise<FloorSummary[]> {
    const res = await fetch(`${API_BASE}/malls/${mallId}/floors`, {
      headers: getHeaders(),
    });
    return handleResponse<FloorSummary[]>(res);
  },

  async getFloorSlots(floorId: number, signal?: AbortSignal): Promise<{ floor: FloorSummary; slots: ParkingSlot[] }> {
    const res = await fetch(`${API_BASE}/floors/${floorId}/slots`, {
      headers: getHeaders(),
      signal,
    });
    return handleResponse<{ floor: FloorSummary; slots: ParkingSlot[] }>(res);
  },

  // Smart Recommendations
  async getRecommendations(params: {
    floor_id: number;
    vehicle_type?: string;
    need_ev?: boolean;
    need_accessible?: boolean;
  }): Promise<RecommendationResponse> {
    const q = new URLSearchParams({
      floor_id: String(params.floor_id),
      vehicle_type: params.vehicle_type || 'car',
      need_ev: String(params.need_ev || false),
      need_accessible: String(params.need_accessible || false),
    });
    const res = await fetch(`${API_BASE}/parking/recommendations?${q.toString()}`, {
      headers: getHeaders(),
    });
    return handleResponse<RecommendationResponse>(res);
  },

  // Reservations
  async createReservation(data: {
    slot_id: number;
    duration_hours: number;
    license_plate?: string;
    vehicle_id?: number;
  }): Promise<Reservation> {
    const res = await fetch(`${API_BASE}/reservations`, {
      method: 'POST',
      headers: getHeaders(),
      body: JSON.stringify(data),
    });
    return handleResponse<Reservation>(res);
  },

  async getMyReservations(): Promise<Reservation[]> {
    const res = await fetch(`${API_BASE}/reservations`, {
      headers: getHeaders(),
    });
    return handleResponse<Reservation[]>(res);
  },

  async cancelReservation(id: number): Promise<Reservation> {
    const res = await fetch(`${API_BASE}/reservations/${id}/cancel`, {
      method: 'POST',
      headers: getHeaders(),
    });
    return handleResponse<Reservation>(res);
  },

  // Parking Sessions & QR Check-in
  async checkInWithQR(qr_token: string, gate_id = 'MAIN_GATE_01') {
    const res = await fetch(`${API_BASE}/parking/check-in`, {
      method: 'POST',
      headers: getHeaders(),
      body: JSON.stringify({ qr_token, gate_id }),
    });
    return handleResponse<{
      success: boolean;
      message: string;
      barrier_open: boolean;
      session_id: number;
      session_code: string;
      slot_code: string;
      floor_code: string;
      mall_name: string;
      entry_time: string;
    }>(res);
  },

  async checkOut(sessionId?: number, slotCode?: string): Promise<CheckOutResponse> {
    const res = await fetch(`${API_BASE}/parking/check-out`, {
      method: 'POST',
      headers: getHeaders(),
      body: JSON.stringify({ session_id: sessionId, slot_code: slotCode }),
    });
    return handleResponse<CheckOutResponse>(res);
  },

  async getActiveSession(): Promise<ParkingSession | null> {
    const res = await fetch(`${API_BASE}/parking/sessions/active`, {
      headers: getHeaders(),
    });
    return handleResponse<ParkingSession | null>(res);
  },

  async getMySessions(): Promise<ParkingSession[]> {
    const res = await fetch(`${API_BASE}/parking/sessions`, {
      headers: getHeaders(),
    });
    return handleResponse<ParkingSession[]>(res);
  },

  // Admin Endpoints (Phase 3 Multi-Facility & Real-Time Analytics)
  async getAdminStats(mallId?: number, signal?: AbortSignal): Promise<AdminStats> {
    const q = mallId ? `?mall_id=${mallId}` : '';
    const res = await fetch(`${API_BASE}/admin/dashboard${q}`, {
      headers: getHeaders(),
      signal,
    });
    return handleResponse<AdminStats>(res);
  },

  async getAdminAnalytics(mallId?: number, signal?: AbortSignal): Promise<AdminAnalytics> {
    const q = mallId ? `?mall_id=${mallId}` : '';
    const res = await fetch(`${API_BASE}/admin/analytics${q}`, {
      headers: getHeaders(),
      signal,
    });
    return handleResponse<AdminAnalytics>(res);
  },

  async getAdminMalls(signal?: AbortSignal): Promise<AdminMallSummary[]> {
    const res = await fetch(`${API_BASE}/admin/malls`, {
      headers: getHeaders(),
      signal,
    });
    return handleResponse<AdminMallSummary[]>(res);
  },

  async getAdminMallDetail(mallId: number, signal?: AbortSignal): Promise<AdminMallSummary> {
    const res = await fetch(`${API_BASE}/admin/malls/${mallId}`, {
      headers: getHeaders(),
      signal,
    });
    return handleResponse<AdminMallSummary>(res);
  },

  async getAdminFloors(mallId?: number, signal?: AbortSignal): Promise<AdminFloorDetail[]> {
    const q = mallId ? `?mall_id=${mallId}` : '';
    const res = await fetch(`${API_BASE}/admin/floors${q}`, {
      headers: getHeaders(),
      signal,
    });
    return handleResponse<AdminFloorDetail[]>(res);
  },

  async getAdminSlots(floorId?: number, mallId?: number, signal?: AbortSignal): Promise<AdminSlotDetail[]> {
    const params = new URLSearchParams();
    if (floorId) params.append('floor_id', String(floorId));
    if (mallId) params.append('mall_id', String(mallId));
    const qs = params.toString() ? `?${params.toString()}` : '';
    const res = await fetch(`${API_BASE}/admin/slots${qs}`, {
      headers: getHeaders(),
      signal,
    });
    return handleResponse<AdminSlotDetail[]>(res);
  },

  async getAdminSlotDetail(slotId: number, mallId?: number, floorId?: number, signal?: AbortSignal): Promise<AdminSlotDetail> {
    const params = new URLSearchParams();
    if (mallId !== undefined) params.append('mall_id', String(mallId));
    if (floorId !== undefined) params.append('floor_id', String(floorId));
    const qs = params.toString() ? `?${params.toString()}` : '';
    const res = await fetch(`${API_BASE}/admin/slots/${slotId}${qs}`, {
      headers: getHeaders(),
      signal,
    });
    return handleResponse<AdminSlotDetail>(res);
  },

  async overrideSlotStatus(
    slotId: number,
    status: string,
    options?: { mallId?: number; floorId?: number; reason?: string }
  ) {
    const params = new URLSearchParams({ status_in: status });
    if (options?.mallId !== undefined) params.append('mall_id', String(options.mallId));
    if (options?.floorId !== undefined) params.append('floor_id', String(options.floorId));
    if (options?.reason && options.reason.trim()) params.append('reason', options.reason.trim());
    const res = await fetch(`${API_BASE}/admin/slots/${slotId}/status?${params.toString()}`, {
      method: 'PUT',
      headers: getHeaders(),
    });
    return handleResponse<{
      status: string;
      slot_id?: number;
      slot_code: string;
      floor_id?: number;
      mall_id?: number;
      previous_status?: string;
      new_status: string;
      last_status_change?: string | null;
      slot?: AdminSlotDetail;
    }>(res);
  },

  async getAdminSessions(mallId?: number, statusIn?: string, signal?: AbortSignal): Promise<AdminSessionDetail[]> {
    const params = new URLSearchParams();
    if (mallId) params.append('mall_id', String(mallId));
    if (statusIn) params.append('status_in', statusIn);
    const qs = params.toString() ? `?${params.toString()}` : '';
    const res = await fetch(`${API_BASE}/admin/sessions${qs}`, {
      headers: getHeaders(),
      signal,
    });
    return handleResponse<AdminSessionDetail[]>(res);
  },

  async getAdminCameras(mallId?: number, signal?: AbortSignal): Promise<AdminCameraDetail[]> {
    const q = mallId ? `?mall_id=${mallId}` : '';
    const res = await fetch(`${API_BASE}/admin/cameras${q}`, {
      headers: getHeaders(),
      signal,
    });
    return handleResponse<AdminCameraDetail[]>(res);
  },

  async reapCameraHeartbeats(cameraId: number): Promise<{ status: string; result: any }> {
    const res = await fetch(`${API_BASE}/admin/cameras/${cameraId}/reap`, {
      method: 'POST',
      headers: getHeaders(),
    });
    return handleResponse<{ status: string; result: any }>(res);
  },

  async getAdminFinancials(mallId?: number, signal?: AbortSignal): Promise<AdminFinancials> {
    const q = mallId ? `?mall_id=${mallId}` : '';
    const res = await fetch(`${API_BASE}/admin/financials${q}`, {
      headers: getHeaders(),
      signal,
    });
    return handleResponse<AdminFinancials>(res);
  },

  async getAdminAlerts(mallId?: number, signal?: AbortSignal): Promise<AdminAlert[]> {
    const q = mallId ? `?mall_id=${mallId}` : '';
    const res = await fetch(`${API_BASE}/admin/alerts${q}`, {
      headers: getHeaders(),
      signal,
    });
    return handleResponse<AdminAlert[]>(res);
  },

  async acknowledgeAlert(alertId: string): Promise<{ status: string; alert_id: string }> {
    const res = await fetch(`${API_BASE}/admin/alerts/${alertId}/acknowledge`, {
      method: 'POST',
      headers: getHeaders(),
    });
    return handleResponse<{ status: string; alert_id: string }>(res);
  },

  async getAdminGates(signal?: AbortSignal): Promise<AdminGateStatus> {
    const res = await fetch(`${API_BASE}/admin/gates`, {
      headers: getHeaders(),
      signal,
    });
    return handleResponse<AdminGateStatus>(res);
  },

  async getSystemHealth(signal?: AbortSignal): Promise<AdminSystemHealth> {
    const res = await fetch(`${API_BASE}/admin/system-health`, {
      headers: getHeaders(),
      signal,
    });
    return handleResponse<AdminSystemHealth>(res);
  },

  async getAdminReservations(mallId?: number, statusIn?: string, signal?: AbortSignal): Promise<AdminReservationDetail[]> {
    const params = new URLSearchParams();
    if (mallId) params.append('mall_id', String(mallId));
    if (statusIn) params.append('status_in', statusIn);
    const qs = params.toString() ? `?${params.toString()}` : '';
    const res = await fetch(`${API_BASE}/admin/reservations${qs}`, {
      headers: getHeaders(),
      signal,
    });
    return handleResponse<AdminReservationDetail[]>(res);
  },

  async getAdminAuditLogs(limit = 50, signal?: AbortSignal): Promise<AdminAuditLog[]> {
    const res = await fetch(`${API_BASE}/admin/audit-logs?limit=${limit}`, {
      headers: getHeaders(),
      signal,
    });
    return handleResponse<AdminAuditLog[]>(res);
  },

  async getAdminUsers(signal?: AbortSignal): Promise<AdminUserDetail[]> {
    const res = await fetch(`${API_BASE}/admin/users`, {
      headers: getHeaders(),
      signal,
    });
    return handleResponse<AdminUserDetail[]>(res);
  },
};
