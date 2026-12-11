import React, { useState, useEffect, useRef } from 'react';
import { useLocation, useNavigate, useSearchParams } from 'react-router-dom';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useAuth } from '../../context/AuthContext';
import { api } from '../../services/api';
import { adminQueryKeys, MallScope } from '../../services/adminQueryKeys';
import { useAdminWebSocket, AdminWSMessage } from '../../hooks/useAdminWebSocket';

// Subcomponents
import { FacilitySelector } from '../../components/admin/FacilitySelector';
import { ExecutiveOverviewView } from '../../components/admin/ExecutiveOverviewView';
import { MultiMallView } from '../../components/admin/MultiMallView';
import { FloorBayLayoutView } from '../../components/admin/FloorBayLayoutView';
import { CCTVCameraCenterView } from '../../components/admin/CCTVCameraCenterView';
import { ReservationManagementView } from '../../components/admin/ReservationManagementView';
import { ActiveSessionsView } from '../../components/admin/ActiveSessionsView';
import { FinancialAnalyticsView } from '../../components/admin/FinancialAnalyticsView';
import { CustomerVehicleView } from '../../components/admin/CustomerVehicleView';
import { GateOperationsView } from '../../components/admin/GateOperationsView';
import { AlertsCenterView } from '../../components/admin/AlertsCenterView';
import { AuditTrailView } from '../../components/admin/AuditTrailView';
import { SystemHealthView } from '../../components/admin/SystemHealthView';
import { SpaceDiscoveryView } from '../../components/admin/SpaceDiscoveryView';

import {
  LayoutDashboard, Building2, Layers, Video, Calendar,
  Car, DollarSign, Users, Radio, Bell, ShieldCheck, Activity,
  RefreshCw, CheckCircle2, Clock, ShieldAlert, Sparkles,
  ChevronLeft, ChevronRight, LogOut, ExternalLink, AlertTriangle
} from 'lucide-react';

type AdminTab =
  | 'overview'
  | 'malls'
  | 'floors'
  | 'cctv'
  | 'space-discovery'
  | 'reservations'
  | 'sessions'
  | 'financials'
  | 'users'
  | 'gates'
  | 'alerts'
  | 'audit'
  | 'health';

export const AdminDashboardPage: React.FC = () => {
  const location = useLocation();
  const navigate = useNavigate();
  const [searchParams, setSearchParams] = useSearchParams();
  const queryClient = useQueryClient();
  const { user, logout } = useAuth();

  // Navigation mapping derived from React Router location
  const getTabFromPath = (pathname: string): AdminTab => {
    if (pathname.includes('/malls')) return 'malls';
    if (pathname.includes('/floors') || pathname.includes('/parking-management')) return 'floors';
    if (pathname.includes('/space-discovery')) return 'space-discovery';
    if (pathname.includes('/cctv') || pathname.includes('/cameras')) return 'cctv';
    if (pathname.includes('/reservations')) return 'reservations';
    if (pathname.includes('/sessions')) return 'sessions';
    if (pathname.includes('/financials') || pathname.includes('/analytics')) return 'financials';
    if (pathname.includes('/users')) return 'users';
    if (pathname.includes('/gates')) return 'gates';
    if (pathname.includes('/alerts')) return 'alerts';
    if (pathname.includes('/audit')) return 'audit';
    if (pathname.includes('/health')) return 'health';
    return 'overview';
  };

  const activeTab = getTabFromPath(location.pathname);

  // Parse facility ID from URL query params
  const mallIdParam = searchParams.get('mall_id');
  const selectedMallId =
    mallIdParam !== null && mallIdParam !== '' && !isNaN(Number(mallIdParam))
      ? Number(mallIdParam)
      : null;

  // Preserve search parameters across tab transitions
  const handleNavigateTab = (tab: AdminTab) => {
    const routeMap: Record<AdminTab, string> = {
      overview: '/admin',
      malls: '/admin/malls',
      floors: '/admin/floors',
      cctv: '/admin/cctv',
      'space-discovery': '/admin/space-discovery',
      reservations: '/admin/reservations',
      sessions: '/admin/sessions',
      financials: '/admin/financials',
      users: '/admin/users',
      gates: '/admin/gates',
      alerts: '/admin/alerts',
      audit: '/admin/audit',
      health: '/admin/health',
    };
    const qs = searchParams.toString();
    navigate({
      pathname: routeMap[tab],
      search: qs ? `?${qs}` : '',
    });
  };

  // Facility selection updates URL parameter
  const handleSelectMall = (mallId: number | null) => {
    const nextParams = new URLSearchParams(searchParams);
    if (mallId === null) {
      nextParams.delete('mall_id');
    } else {
      nextParams.set('mall_id', String(mallId));
    }
    setSearchParams(nextParams);
  };

  // UI state
  const [selectedFloorId, setSelectedFloorId] = useState<number>(1);
  const [isSidebarCollapsed, setIsSidebarCollapsed] = useState<boolean>(false);
  const [notificationMsg, setNotificationMsg] = useState<string | null>(null);
  const [feedUrl, setFeedUrl] = useState<string>('http://127.0.0.1:8000/api/ai/live-feed');
  const [streamError, setStreamError] = useState<boolean>(false);
  const [currentTime, setCurrentTime] = useState<string>(new Date().toLocaleTimeString());

  useEffect(() => {
    const t = setInterval(() => {
      setCurrentTime(new Date().toLocaleTimeString());
    }, 1000);
    return () => clearInterval(t);
  }, []);

  // --------------------------------------------------------------------------
  // TanStack React Query Hooks with Facility Scoping and AbortSignal Cancellation
  // --------------------------------------------------------------------------

  const activeMallScope: MallScope = selectedMallId ?? 'all';
  const prevMallScopeRef = useRef<MallScope>(activeMallScope);

  useEffect(() => {
    const prevScope = prevMallScopeRef.current;
    if (prevScope !== activeMallScope) {
      // Cancel in-flight requests from the previous facility so AbortSignal aborts stale fetches cleanly
      const queriesToCancel = [
        adminQueryKeys.dashboard(prevScope),
        adminQueryKeys.analytics(prevScope),
        adminQueryKeys.floors(prevScope),
        adminQueryKeys.slotsPrefix(prevScope),
        adminQueryKeys.slotDetailPrefix(prevScope),
        adminQueryKeys.floorSlotsPrefix(prevScope),
        adminQueryKeys.cameras(prevScope),
        adminQueryKeys.sessions(prevScope),
        adminQueryKeys.reservations(prevScope),
        adminQueryKeys.financials(prevScope),
        adminQueryKeys.alerts(prevScope),
      ];
      queriesToCancel.forEach((queryKey) => {
        queryClient.cancelQueries({ queryKey }, { silent: true });
      });
      prevMallScopeRef.current = activeMallScope;
    }
  }, [activeMallScope, queryClient]);

  // 1. Malls Overview
  const { data: malls = [], isLoading: isMallsLoading } = useQuery({
    queryKey: adminQueryKeys.malls,
    queryFn: ({ signal }) => api.getAdminMalls(signal),
    staleTime: 5000,
  });

  // Facility validation check
  const isInvalidMall =
    selectedMallId !== null &&
    !isMallsLoading &&
    malls.length > 0 &&
    !malls.some((m) => m.id === selectedMallId);

  // 2. Stats
  const { data: stats = null, isLoading: isStatsLoading } = useQuery({
    queryKey: adminQueryKeys.dashboard(activeMallScope),
    queryFn: ({ signal }) => api.getAdminStats(selectedMallId || undefined, signal),
    enabled: !isInvalidMall,
    staleTime: 5000,
  });

  // 3. Analytics
  const { data: analytics = null } = useQuery({
    queryKey: adminQueryKeys.analytics(activeMallScope),
    queryFn: ({ signal }) => api.getAdminAnalytics(selectedMallId || undefined, signal),
    enabled: !isInvalidMall,
    staleTime: 5000,
  });

  // 4. Floors
  const { data: floors = [], isLoading: isFloorsLoading } = useQuery({
    queryKey: adminQueryKeys.floors(activeMallScope),
    queryFn: ({ signal }) => api.getAdminFloors(selectedMallId || undefined, signal),
    enabled: !isInvalidMall,
    staleTime: 5000,
  });

  // Synchronously validate selected floor against the currently selected mall's floors
  // so switching malls never queries or displays a floor from the previous facility.
  const effectiveFloorId = floors.some((f) => f.id === selectedFloorId)
    ? selectedFloorId
    : floors[0]?.id ?? 0;

  useEffect(() => {
    if (!isFloorsLoading && selectedFloorId !== effectiveFloorId) {
      setSelectedFloorId(effectiveFloorId);
    }
  }, [isFloorsLoading, selectedFloorId, effectiveFloorId]);

  // 5. Granular Floor Slots (mall scope always precedes floor scope)
  const {
    data: slots = [],
    isLoading: isSlotsLoading,
    isFetching: isSlotsFetching,
    error: slotsError,
    refetch: refetchSlots,
  } = useQuery({
    queryKey: adminQueryKeys.slots(activeMallScope, effectiveFloorId),
    queryFn: ({ signal }) => api.getAdminSlots(effectiveFloorId, selectedMallId || undefined, signal),
    enabled: effectiveFloorId > 0 && !isInvalidMall && !isFloorsLoading,
    staleTime: 5000,
  });

  // 6. Floor Slots for Overview Grid (explicitly partitioned by mallScope + validated floorId)
  const { data: floorSlotsData } = useQuery({
    queryKey: adminQueryKeys.floorSlots(activeMallScope, effectiveFloorId),
    queryFn: ({ signal }) => api.getFloorSlots(effectiveFloorId, signal),
    enabled: effectiveFloorId > 0 && !isInvalidMall && !isFloorsLoading,
    staleTime: 5000,
  });
  const floorSlots = floorSlotsData?.slots || [];

  // 7. Cameras
  const { data: cameras = [] } = useQuery({
    queryKey: adminQueryKeys.cameras(activeMallScope),
    queryFn: ({ signal }) => api.getAdminCameras(selectedMallId || undefined, signal),
    enabled: !isInvalidMall,
    staleTime: 5000,
  });

  // 8. Sessions
  const { data: sessions = [] } = useQuery({
    queryKey: adminQueryKeys.sessions(activeMallScope),
    queryFn: ({ signal }) => api.getAdminSessions(selectedMallId || undefined, undefined, signal),
    enabled: !isInvalidMall,
    staleTime: 5000,
  });

  // 9. Reservations
  const { data: reservations = [] } = useQuery({
    queryKey: adminQueryKeys.reservations(activeMallScope),
    queryFn: ({ signal }) => api.getAdminReservations(selectedMallId || undefined, undefined, signal),
    enabled: !isInvalidMall,
    staleTime: 5000,
  });

  // 10. Financials
  const { data: financials = null } = useQuery({
    queryKey: adminQueryKeys.financials(activeMallScope),
    queryFn: ({ signal }) => api.getAdminFinancials(selectedMallId || undefined, signal),
    enabled: !isInvalidMall,
    staleTime: 5000,
  });

  // 11. Alerts
  const { data: alerts = [] } = useQuery({
    queryKey: adminQueryKeys.alerts(activeMallScope),
    queryFn: ({ signal }) => api.getAdminAlerts(selectedMallId || undefined, signal),
    enabled: !isInvalidMall,
    staleTime: 5000,
  });

  // 12. Gates
  const { data: gateStatus = null } = useQuery({
    queryKey: adminQueryKeys.gates,
    queryFn: ({ signal }) => api.getAdminGates(signal),
    staleTime: 5000,
  });

  // 13. Audit Logs
  const { data: auditLogs = [] } = useQuery({
    queryKey: adminQueryKeys.auditLogs,
    queryFn: ({ signal }) => api.getAdminAuditLogs(50, signal),
    staleTime: 5000,
  });

  // 14. Users
  const { data: users = [] } = useQuery({
    queryKey: adminQueryKeys.users,
    queryFn: ({ signal }) => api.getAdminUsers(signal),
    staleTime: 5000,
  });

  // 15. System Health
  const { data: systemHealth = null } = useQuery({
    queryKey: adminQueryKeys.systemHealth,
    queryFn: ({ signal }) => api.getSystemHealth(signal),
    staleTime: 5000,
  });

  // Refresh all active queries
  const refreshAllData = () => {
    queryClient.invalidateQueries({ queryKey: adminQueryKeys.all });
  };

  // WebSocket Live Updates with Server-Side Facility Isolation and Targeted Cache Invalidation
  const { status: wsStatus, scopeLabel: wsScopeLabel } = useAdminWebSocket(
    selectedMallId,
    (msg: AdminWSMessage) => {
      const eventType = msg.event_type || msg.type;
      if (!eventType || eventType === 'CONNECTION_ESTABLISHED' || eventType === 'ERROR') {
        return;
      }

      const eventMallId = msg.mall_id ?? null;

      // Secondary defense-in-depth client check (backend already isolates before sending):
      if (selectedMallId !== null && (eventMallId === null || eventMallId !== selectedMallId)) {
        return;
      }

      if (eventType === 'PARKING_SLOT_UPDATED' || eventType === 'SLOT_OCCUPANCY_CHANGED') {
        if (eventMallId !== null) {
          queryClient.invalidateQueries({ queryKey: adminQueryKeys.dashboard(eventMallId) });
          queryClient.invalidateQueries({ queryKey: adminQueryKeys.analytics(eventMallId) });
          queryClient.invalidateQueries({ queryKey: adminQueryKeys.floors(eventMallId) });
          if (msg.floor_id !== undefined && msg.floor_id !== null) {
            queryClient.invalidateQueries({ queryKey: adminQueryKeys.slots(eventMallId, msg.floor_id) });
            queryClient.invalidateQueries({ queryKey: adminQueryKeys.floorSlots(eventMallId, msg.floor_id) });
          } else {
            queryClient.invalidateQueries({ queryKey: adminQueryKeys.slotsPrefix(eventMallId) });
            queryClient.invalidateQueries({ queryKey: adminQueryKeys.floorSlotsPrefix(eventMallId) });
          }
          queryClient.invalidateQueries({ queryKey: adminQueryKeys.slotDetailPrefix(eventMallId) });
          if (
            msg.legacy_type === 'RESERVATION_CREATED' ||
            msg.legacy_type === 'RESERVATION_CANCELLED' ||
            msg.reservation_id !== undefined
          ) {
            queryClient.invalidateQueries({ queryKey: adminQueryKeys.reservations(eventMallId) });
            queryClient.invalidateQueries({ queryKey: adminQueryKeys.reservations('all') });
          }
        }
        // Only update portfolio queries if not isolating an unrelated facility
        if (selectedMallId === null) {
          queryClient.invalidateQueries({ queryKey: adminQueryKeys.dashboard('all') });
          queryClient.invalidateQueries({ queryKey: adminQueryKeys.analytics('all') });
          queryClient.invalidateQueries({ queryKey: adminQueryKeys.floors('all') });
          if (msg.floor_id !== undefined && msg.floor_id !== null) {
            queryClient.invalidateQueries({ queryKey: adminQueryKeys.slots('all', msg.floor_id) });
            queryClient.invalidateQueries({ queryKey: adminQueryKeys.floorSlots('all', msg.floor_id) });
          }
          queryClient.invalidateQueries({ queryKey: adminQueryKeys.slotDetailPrefix('all') });
        }
        queryClient.invalidateQueries({ queryKey: adminQueryKeys.malls });
      } else if (
        eventType === 'PARKING_SESSION_STARTED' ||
        eventType === 'PARKING_SESSION_COMPLETED' ||
        eventType === 'SIMULATED_BARRIER_EVENT'
      ) {
        if (eventMallId !== null) {
          queryClient.invalidateQueries({ queryKey: adminQueryKeys.sessions(eventMallId) });
          queryClient.invalidateQueries({ queryKey: adminQueryKeys.dashboard(eventMallId) });
          queryClient.invalidateQueries({ queryKey: adminQueryKeys.floors(eventMallId) });
          queryClient.invalidateQueries({ queryKey: adminQueryKeys.reservations(eventMallId) });
          queryClient.invalidateQueries({ queryKey: adminQueryKeys.slotsPrefix(eventMallId) });
          queryClient.invalidateQueries({ queryKey: adminQueryKeys.slotDetailPrefix(eventMallId) });
          queryClient.invalidateQueries({ queryKey: adminQueryKeys.floorSlotsPrefix(eventMallId) });
        }
        if (selectedMallId === null) {
          queryClient.invalidateQueries({ queryKey: adminQueryKeys.sessions('all') });
          queryClient.invalidateQueries({ queryKey: adminQueryKeys.dashboard('all') });
          queryClient.invalidateQueries({ queryKey: adminQueryKeys.floors('all') });
          queryClient.invalidateQueries({ queryKey: adminQueryKeys.reservations('all') });
          queryClient.invalidateQueries({ queryKey: adminQueryKeys.slotsPrefix('all') });
          queryClient.invalidateQueries({ queryKey: adminQueryKeys.slotDetailPrefix('all') });
          queryClient.invalidateQueries({ queryKey: adminQueryKeys.floorSlotsPrefix('all') });
        }
        queryClient.invalidateQueries({ queryKey: adminQueryKeys.gates });
        queryClient.invalidateQueries({ queryKey: adminQueryKeys.malls });
      } else if (eventType === 'CAMERA_HEALTH_TELEMETRY') {
        queryClient.invalidateQueries({ queryKey: adminQueryKeys.cameras(activeMallScope) });
        queryClient.invalidateQueries({ queryKey: adminQueryKeys.cameras('all') });
        queryClient.invalidateQueries({ queryKey: adminQueryKeys.slotsPrefix(activeMallScope) });
        queryClient.invalidateQueries({ queryKey: adminQueryKeys.slotDetailPrefix(activeMallScope) });
        queryClient.invalidateQueries({ queryKey: adminQueryKeys.systemHealth });
        queryClient.invalidateQueries({ queryKey: adminQueryKeys.alerts(activeMallScope) });
        queryClient.invalidateQueries({ queryKey: adminQueryKeys.alerts('all') });
      } else if (eventType === 'OVERSTAY_MONITOR_UPDATE') {
        queryClient.invalidateQueries({ queryKey: adminQueryKeys.sessions('all') });
        queryClient.invalidateQueries({ queryKey: adminQueryKeys.alerts('all') });
      } else if (eventMallId !== null) {
        queryClient.invalidateQueries({ queryKey: adminQueryKeys.dashboard(eventMallId) });
      }
    },
    (reconnectedMallId) => {
      // Restore fresh authoritative REST snapshot for active scope after WS reconnection
      const scope: MallScope = reconnectedMallId ?? 'all';
      queryClient.invalidateQueries({ queryKey: adminQueryKeys.dashboard(scope) });
      queryClient.invalidateQueries({ queryKey: adminQueryKeys.floors(scope) });
      queryClient.invalidateQueries({ queryKey: adminQueryKeys.slotsPrefix(scope) });
      queryClient.invalidateQueries({ queryKey: adminQueryKeys.slotDetailPrefix(scope) });
      queryClient.invalidateQueries({ queryKey: adminQueryKeys.floorSlotsPrefix(scope) });
      queryClient.invalidateQueries({ queryKey: adminQueryKeys.sessions(scope) });
      queryClient.invalidateQueries({ queryKey: adminQueryKeys.reservations(scope) });
      queryClient.invalidateQueries({ queryKey: adminQueryKeys.alerts(scope) });
      queryClient.invalidateQueries({ queryKey: adminQueryKeys.malls });
    }
  );

  const handleFloorPlanOverrideStatus = async (
    slotId: number,
    status: string,
    options?: { mallId?: number; floorId?: number; reason?: string }
  ) => {
    const res = await api.overrideSlotStatus(slotId, status, options);
    setNotificationMsg(`Bay ${res.slot_code} updated to ${res.new_status}`);
    setTimeout(() => setNotificationMsg(null), 4000);
    await Promise.all([
      queryClient.invalidateQueries({ queryKey: adminQueryKeys.slotsPrefix(activeMallScope) }),
      queryClient.invalidateQueries({ queryKey: adminQueryKeys.slotDetail(activeMallScope, slotId) }),
      queryClient.invalidateQueries({ queryKey: adminQueryKeys.floorSlotsPrefix(activeMallScope) }),
      queryClient.invalidateQueries({ queryKey: adminQueryKeys.dashboard(activeMallScope) }),
      queryClient.invalidateQueries({ queryKey: adminQueryKeys.floors(activeMallScope) }),
      queryClient.invalidateQueries({ queryKey: adminQueryKeys.dashboard('all') }),
      queryClient.invalidateQueries({ queryKey: adminQueryKeys.auditLogs }),
      queryClient.invalidateQueries({ queryKey: adminQueryKeys.malls }),
    ]);
    return res;
  };

  const handleOverrideStatus = async (slotId: number, status: string) => {
    try {
      const res = await api.overrideSlotStatus(slotId, status, {
        mallId: selectedMallId ?? undefined,
        floorId: effectiveFloorId || undefined,
      });
      setNotificationMsg(`Slot ${res.slot_code} successfully changed to ${res.new_status}`);
      setTimeout(() => setNotificationMsg(null), 3500);
      queryClient.invalidateQueries({ queryKey: adminQueryKeys.slotsPrefix(activeMallScope) });
      queryClient.invalidateQueries({ queryKey: adminQueryKeys.slotDetailPrefix(activeMallScope) });
      queryClient.invalidateQueries({ queryKey: adminQueryKeys.floorSlotsPrefix(activeMallScope) });
      queryClient.invalidateQueries({ queryKey: adminQueryKeys.dashboard(activeMallScope) });
      queryClient.invalidateQueries({ queryKey: adminQueryKeys.floors(activeMallScope) });
      queryClient.invalidateQueries({ queryKey: adminQueryKeys.dashboard('all') });
      queryClient.invalidateQueries({ queryKey: adminQueryKeys.malls });
    } catch (e: any) {
      alert(e.message || 'Status override failed');
    }
  };

  const handleTriggerReaper = async (cameraId: number) => {
    try {
      await api.reapCameraHeartbeats(cameraId);
      setNotificationMsg('Camera heartbeat evaluation complete.');
      setTimeout(() => setNotificationMsg(null), 3500);
      queryClient.invalidateQueries({ queryKey: adminQueryKeys.cameras(activeMallScope) });
      queryClient.invalidateQueries({ queryKey: adminQueryKeys.dashboard(activeMallScope) });
      queryClient.invalidateQueries({ queryKey: adminQueryKeys.systemHealth });
    } catch (e: any) {
      alert(e.message || 'Failed to trigger reaper');
    }
  };

  const handleAcknowledgeAlert = async (alertId: string) => {
    try {
      await api.acknowledgeAlert(alertId);
      queryClient.invalidateQueries({ queryKey: adminQueryKeys.alerts(activeMallScope) });
    } catch (e: any) {
      alert(e.message || 'Failed to acknowledge alert');
    }
  };

  const handleStreamError = () => {
    if (feedUrl.includes(':8000')) {
      setFeedUrl('http://127.0.0.1:8001/video_feed');
    } else {
      setStreamError(true);
    }
  };

  const handleRetryStream = () => {
    setStreamError(false);
    setFeedUrl('http://127.0.0.1:8000/api/ai/live-feed');
  };

  const selectedMall = malls.find((m) => m.id === selectedMallId);
  const selectedMallName = selectedMall
    ? selectedMall.name
    : 'All Facilities (Bangalore Portfolio)';

  const activeAlertCount = alerts.filter(
    (a) => a.severity === 'CRITICAL' && a.status === 'OPEN'
  ).length;

  const navItems: { id: AdminTab; label: string; icon: any; badge?: number | string }[] = [
    { id: 'overview', label: 'Executive Overview', icon: LayoutDashboard },
    { id: 'malls', label: 'Multi-Mall Facilities', icon: Building2, badge: malls.length || 2 },
    { id: 'floors', label: 'Floor Bay Layout', icon: Layers },
    {
      id: 'cctv',
      label: 'AI CCTV Control',
      icon: Video,
      badge: `${stats?.online_cameras ?? 0}/${stats?.total_cameras ?? 0}`,
    },
    { id: 'space-discovery', label: 'AI Parking Space Discovery', icon: Sparkles },
    { id: 'reservations', label: 'Reservations', icon: Calendar, badge: stats?.active_reservations },
    { id: 'sessions', label: 'Active Sessions', icon: Car, badge: stats?.active_sessions },
    { id: 'financials', label: 'Financial Analytics', icon: DollarSign },
    { id: 'users', label: 'Customers & Vehicles', icon: Users },
    { id: 'gates', label: 'Gate Operations', icon: Radio },
    { id: 'alerts', label: 'Alerts & Incidents', icon: Bell, badge: activeAlertCount || undefined },
    { id: 'audit', label: 'Audit Trail', icon: ShieldCheck },
    { id: 'health', label: 'System Health', icon: Activity },
  ];

  return (
    <div className="min-h-screen bg-[#0B0F17] text-white flex flex-col font-sans">
      {/* Global Top Navigation Header */}
      <header className="sticky top-0 z-40 bg-[#101722]/95 backdrop-blur-md border-b border-[#1F2937] px-4 sm:px-6 py-3 flex items-center justify-between shadow-soft-sm">
        {/* Left: Branding & Functional Facility Selector */}
        <div className="flex items-center gap-4">
          {/* Sidebar Toggle for Desktop */}
          <button
            onClick={() => setIsSidebarCollapsed(!isSidebarCollapsed)}
            className="hidden md:flex p-1.5 rounded-lg text-[#94A3B8] hover:text-white hover:bg-[#182232] transition-colors"
            title={isSidebarCollapsed ? 'Expand Sidebar' : 'Collapse Sidebar'}
          >
            {isSidebarCollapsed ? (
              <ChevronRight className="w-4 h-4" />
            ) : (
              <ChevronLeft className="w-4 h-4" />
            )}
          </button>

          {/* ParkSmart Branding */}
          <div
            onClick={() => handleNavigateTab('overview')}
            className="flex items-center gap-2.5 cursor-pointer group"
          >
            <div className="w-9 h-9 rounded-xl bg-gradient-to-br from-[#0F766E] to-[#14B8A6] flex items-center justify-center text-white shadow-soft-md border border-[#14B8A6]/40 group-hover:scale-105 transition-transform">
              <span className="font-extrabold text-lg tracking-tighter">P</span>
            </div>
            <div>
              <div className="flex items-center gap-2">
                <span className="text-xs font-black tracking-widest text-[#14B8A6] uppercase">
                  PARKSMART ENTERPRISE
                </span>
                <span className="w-2 h-2 rounded-full bg-emerald-400 animate-pulse"></span>
              </div>
              <h1 className="text-sm font-extrabold text-white leading-none tracking-tight">
                Facility Command & Operations Platform
              </h1>
            </div>
          </div>

          <div className="hidden lg:block h-6 w-px bg-[#1F2937]" />

          {/* Functional Global Facility Selector Dropdown */}
          <div className="hidden sm:block">
            <FacilitySelector
              malls={malls}
              selectedMallId={selectedMallId}
              onSelectMall={handleSelectMall}
              isLoading={isMallsLoading}
            />
          </div>
        </div>

        {/* Right: Telemetry, Notifications, Health, and Administrator Profile */}
        <div className="flex items-center gap-3">
          {/* Live IST Clock */}
          <div className="hidden md:flex items-center gap-1.5 px-3 py-1.5 rounded-xl bg-[#131A26] border border-[#1F2937] text-xs font-mono text-[#94A3B8]">
            <Clock className="w-3.5 h-3.5 text-[#14B8A6]" />
            <span>{currentTime} IST</span>
          </div>

          {/* System Health Indicator Badge */}
          <div
            onClick={() => handleNavigateTab('health')}
            className={`cursor-pointer hidden sm:flex items-center gap-1.5 px-3 py-1.5 rounded-xl border text-xs font-bold transition-all hover:scale-105 ${
              systemHealth?.overall_status === 'HEALTHY'
                ? 'bg-emerald-950/60 border-emerald-500/30 text-emerald-300'
                : 'bg-amber-950/60 border-amber-500/30 text-amber-300'
            }`}
            title="Inspect Platform System Health"
          >
            <span
              className={`w-2 h-2 rounded-full ${
                systemHealth?.overall_status === 'HEALTHY' ? 'bg-emerald-400' : 'bg-amber-400'
              } animate-pulse`}
            ></span>
            <span>SYSTEM: {systemHealth?.overall_status || 'HEALTHY'}</span>
          </div>

          {/* Real-Time WebSocket Scope Telemetry Badge */}
          <div
            data-testid="admin-ws-status-badge"
            className={`hidden sm:flex items-center gap-1.5 px-3 py-1.5 rounded-xl border text-xs font-bold transition-all ${
              wsStatus === 'connected'
                ? 'bg-cyan-950/60 border-cyan-500/30 text-cyan-300'
                : wsStatus === 'connecting'
                ? 'bg-amber-950/60 border-amber-500/30 text-amber-300'
                : 'bg-red-950/60 border-red-500/30 text-red-400'
            }`}
            title={`WebSocket Facility Scope: ${wsScopeLabel} (${wsStatus})`}
          >
            <span
              className={`w-2 h-2 rounded-full ${
                wsStatus === 'connected'
                  ? 'bg-cyan-400 animate-pulse'
                  : wsStatus === 'connecting'
                  ? 'bg-amber-400 animate-pulse'
                  : 'bg-red-400'
              }`}
            ></span>
            <span className="uppercase font-mono text-[11px]">
              WS: {wsStatus === 'connected' ? wsScopeLabel : wsStatus}
            </span>
          </div>

          {/* Notification Indicator Bell */}
          <button
            onClick={() => handleNavigateTab('alerts')}
            className="relative p-2 rounded-xl bg-[#131A26] hover:bg-[#182232] border border-[#1F2937] text-white transition-colors"
            title="Incident Notifications & Alerts"
          >
            <Bell className="w-4 h-4 text-[#94A3B8] hover:text-white" />
            {activeAlertCount > 0 && (
              <span className="absolute -top-1 -right-1 w-4 h-4 bg-red-500 text-white rounded-full text-[10px] font-bold flex items-center justify-center animate-pulse">
                {activeAlertCount}
              </span>
            )}
          </button>

          {/* Refresh Action */}
          <button
            onClick={refreshAllData}
            title="Refresh All Real-Time Metrics via TanStack Query"
            className="p-2 rounded-xl bg-[#131A26] hover:bg-[#182232] border border-[#1F2937] text-white transition-colors"
          >
            <RefreshCw
              className={`w-4 h-4 text-[#14B8A6] ${isStatsLoading ? 'animate-spin' : ''}`}
            />
          </button>

          {/* Customer Portal Shortcut */}
          <button
            onClick={() => navigate('/')}
            className="hidden lg:flex items-center gap-1 px-2.5 py-1.5 rounded-xl bg-[#182232] hover:bg-[#1F2937] border border-[#1F2937] text-[11px] font-semibold text-[#94A3B8] hover:text-white transition-colors"
            title="View Public Customer Portal"
          >
            <span>Customer View</span>
            <ExternalLink className="w-3 h-3 text-[#14B8A6]" />
          </button>

          {/* Current Administrator Profile Badge */}
          <div className="flex items-center gap-2.5 pl-2 border-l border-[#1F2937]">
            <div className="w-8 h-8 rounded-full bg-[#14B8A6]/20 border border-[#14B8A6]/40 flex items-center justify-center text-xs font-black text-[#2DD4BF] shadow-sm">
              {user?.full_name ? user.full_name.charAt(0).toUpperCase() : 'A'}
            </div>
            <div className="hidden sm:block text-left">
              <div className="text-[11px] font-bold text-white leading-none">
                {user?.full_name || 'Chief Parking Administrator'}
              </div>
              <div className="text-[10px] text-[#14B8A6] font-mono mt-0.5">
                {user?.email || 'admin@parksmart.com'}
              </div>
            </div>

            {/* Logout Action */}
            <button
              onClick={() => {
                logout();
                navigate('/');
              }}
              title="Sign Out of Admin Console"
              className="p-1.5 hover:bg-red-950/40 hover:text-red-400 rounded-lg text-[#64748B] transition-colors"
            >
              <LogOut className="w-4 h-4" />
            </button>
          </div>
        </div>
      </header>

      {/* Mandatory Disclaimer Banner */}
      <div className="bg-[#0F1622] border-b border-[#1F2937] px-4 sm:px-6 py-2 flex items-center justify-between text-[11px] text-[#94A3B8]">
        <div className="flex items-center gap-2">
          <ShieldAlert className="w-3.5 h-3.5 text-amber-400 shrink-0" />
          <span>
            <strong className="text-white">NOTICE: </strong>
            SOFTWARE SIMULATION ONLY — No physical boom barrier or on-site hardware has been activated.
          </span>
        </div>
        <div className="hidden sm:flex items-center gap-3 font-mono text-[10px]">
          <span>Alembic: b74c19e83f21</span>
          <span>•</span>
          <span className="text-emerald-400">Razorpay: Paused</span>
          <span>•</span>
          <span className="text-[#14B8A6]">Mode: OPENCV_FALLBACK</span>
        </div>
      </div>

      {notificationMsg && (
        <div className="mx-6 mt-4 p-4 bg-emerald-950/60 border border-emerald-500/40 rounded-2xl text-xs font-bold text-emerald-300 flex items-center gap-2 animate-fade-in shadow-xl">
          <CheckCircle2 className="w-4 h-4 text-emerald-400 shrink-0" />
          <span>{notificationMsg}</span>
        </div>
      )}

      {/* Main Container with Sidebar + Content */}
      <div className="flex-1 flex overflow-hidden">
        {/* Premium Dark Enterprise Sidebar */}
        <aside
          className={`${
            isSidebarCollapsed ? 'w-20' : 'w-64'
          } bg-[#101722] border-r border-[#1F2937] p-3 flex flex-col justify-between shrink-0 hidden md:flex overflow-y-auto transition-all duration-200 select-none`}
        >
          <div className="space-y-1">
            <div className="px-3 py-2 text-[10px] font-bold text-[#64748B] uppercase tracking-wider">
              {isSidebarCollapsed ? 'OPS' : 'Enterprise Control Domains'}
            </div>

            {navItems.map((item) => {
              const isActive = activeTab === item.id;
              const Icon = item.icon;
              return (
                <button
                  key={item.id}
                  onClick={() => handleNavigateTab(item.id)}
                  title={isSidebarCollapsed ? item.label : undefined}
                  className={`w-full py-2.5 px-3 rounded-xl text-xs font-bold flex items-center ${
                    isSidebarCollapsed ? 'justify-center' : 'justify-between'
                  } transition-all ${
                    isActive
                      ? 'bg-[#14B8A6] text-white shadow-lg shadow-teal-500/20'
                      : 'text-[#94A3B8] hover:bg-[#182232] hover:text-white'
                  }`}
                >
                  <div className="flex items-center gap-2.5">
                    <Icon
                      className={`w-4 h-4 shrink-0 ${isActive ? 'text-white' : 'text-[#64748B]'}`}
                    />
                    {!isSidebarCollapsed && <span>{item.label}</span>}
                  </div>

                  {!isSidebarCollapsed && item.badge !== undefined && (
                    <span
                      className={`text-[10px] font-mono px-2 py-0.5 rounded-full ${
                        isActive
                          ? 'bg-black/30 text-white'
                          : typeof item.badge === 'number' && item.badge > 0 && item.id === 'alerts'
                          ? 'bg-red-500 text-white'
                          : 'bg-[#182232] text-[#94A3B8]'
                      }`}
                    >
                      {item.badge}
                    </span>
                  )}
                </button>
              );
            })}
          </div>

          {/* Sidebar Footer Info */}
          {!isSidebarCollapsed ? (
            <div className="pt-4 border-t border-[#1F2937] text-[11px] text-[#64748B] space-y-1">
              <div className="font-bold text-[#94A3B8]">ParkSmart System v3.0</div>
              <div className="truncate">Facility: {selectedMallName}</div>
              <div className="text-emerald-400 font-mono text-[10px]">Zero Migrations Enforced</div>
            </div>
          ) : (
            <div className="pt-4 border-t border-[#1F2937] flex justify-center text-[10px] text-emerald-400 font-mono">
              v3.0
            </div>
          )}
        </aside>

        {/* Mobile Navigation Bar */}
        <div className="md:hidden flex overflow-x-auto bg-[#101722] border-b border-[#1F2937] p-2 gap-1 shrink-0 w-full">
          {navItems.map((item) => {
            const isActive = activeTab === item.id;
            return (
              <button
                key={item.id}
                onClick={() => handleNavigateTab(item.id)}
                className={`px-3 py-1.5 rounded-lg text-xs font-bold whitespace-nowrap flex items-center gap-1.5 ${
                  isActive ? 'bg-[#14B8A6] text-white' : 'text-[#94A3B8] bg-[#182232]'
                }`}
              >
                <item.icon className="w-3.5 h-3.5" />
                <span>{item.label}</span>
              </button>
            );
          })}
        </div>

        {/* Active Content Area */}
        <main className="flex-1 overflow-y-auto p-4 sm:p-6 lg:p-8 bg-[#0B0F17]">
          {/* Invalid Facility Error State Handler */}
          {isInvalidMall ? (
            <div className="p-8 max-w-2xl mx-auto my-12 bg-red-950/40 border border-red-500/40 rounded-3xl text-center space-y-4 shadow-2xl animate-fade-in">
              <div className="w-16 h-16 rounded-2xl bg-red-500/20 border border-red-500/40 flex items-center justify-center text-red-400 mx-auto">
                <AlertTriangle className="w-8 h-8" />
              </div>
              <div>
                <span className="px-2.5 py-0.5 rounded-full text-[10px] font-mono font-bold bg-red-900/60 text-red-300 border border-red-500/30 uppercase">
                  HTTP 404 — Facility Not Found
                </span>
                <h2 className="text-xl font-bold text-white mt-2">
                  Facility #{selectedMallId} Not Found
                </h2>
                <p className="text-xs text-red-200/80 mt-1 max-w-md mx-auto">
                  The requested facility identifier does not exist in the ParkSmart Enterprise directory or has been deactivated.
                </p>
              </div>
              <div className="pt-2">
                <button
                  onClick={() => handleSelectMall(null)}
                  className="px-5 py-2.5 rounded-xl bg-[#14B8A6] hover:bg-[#0D9488] text-white text-xs font-bold transition-all shadow-lg shadow-teal-500/20"
                >
                  Return to All Facilities (Bangalore Portfolio)
                </button>
              </div>
            </div>
          ) : (
            <>
              {activeTab === 'overview' && (
                <ExecutiveOverviewView
                  stats={stats}
                  analytics={analytics}
                  selectedMallName={selectedMallName}
                  floors={floors}
                  floorSlots={floorSlots}
                  selectedFloorId={effectiveFloorId}
                  onSelectFloor={(fId) => setSelectedFloorId(fId)}
                  onOverrideStatus={handleOverrideStatus}
                  feedUrl={feedUrl}
                  streamError={streamError}
                  onStreamError={handleStreamError}
                  onRetryStream={handleRetryStream}
                />
              )}

              {activeTab === 'malls' && (
                <MultiMallView
                  malls={malls}
                  selectedMallId={selectedMallId}
                  onSelectMall={handleSelectMall}
                />
              )}

              {activeTab === 'floors' && (
                <FloorBayLayoutView
                  selectedMallId={selectedMallId}
                  selectedMallName={selectedMallName}
                  malls={malls}
                  onSelectMall={handleSelectMall}
                  floors={floors}
                  slots={slots}
                  selectedFloorId={effectiveFloorId}
                  onSelectFloor={(fId) => setSelectedFloorId(fId)}
                  isLoading={isFloorsLoading || isSlotsLoading}
                  isFetching={isSlotsFetching}
                  error={slotsError as Error | null}
                  onRefresh={() => {
                    queryClient.invalidateQueries({ queryKey: adminQueryKeys.floors(activeMallScope) });
                    refetchSlots();
                  }}
                  wsStatus={wsStatus}
                  wsScopeLabel={wsScopeLabel}
                  onOverrideStatus={handleFloorPlanOverrideStatus}
                />
              )}

              {activeTab === 'cctv' && (
                <CCTVCameraCenterView
                  cameras={cameras}
                  onTriggerReaper={handleTriggerReaper}
                />
              )}

              {activeTab === 'space-discovery' && (
                <SpaceDiscoveryView
                  malls={malls}
                  floors={floors}
                  selectedMallId={selectedMallId}
                  selectedMallName={selectedMallName}
                  defaultFloorId={effectiveFloorId}
                  onSessionExpired={() => {
                    logout();
                    navigate('/');
                  }}
                />
              )}

              {activeTab === 'reservations' && (
                <ReservationManagementView reservations={reservations} />
              )}

              {activeTab === 'sessions' && (
                <ActiveSessionsView sessions={sessions} />
              )}

              {activeTab === 'financials' && (
                <FinancialAnalyticsView financials={financials} />
              )}

              {activeTab === 'users' && (
                <CustomerVehicleView users={users} />
              )}

              {activeTab === 'gates' && (
                <GateOperationsView gateStatus={gateStatus} />
              )}

              {activeTab === 'alerts' && (
                <AlertsCenterView
                  alerts={alerts}
                  onAcknowledgeAlert={handleAcknowledgeAlert}
                />
              )}

              {activeTab === 'audit' && (
                <AuditTrailView logs={auditLogs} />
              )}

              {activeTab === 'health' && (
                <SystemHealthView
                  health={systemHealth}
                  onRefresh={refreshAllData}
                />
              )}
            </>
          )}
        </main>
      </div>
    </div>
  );
};
