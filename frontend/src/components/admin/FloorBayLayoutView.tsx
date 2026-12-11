import React, { useEffect, useMemo, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import {
  Accessibility,
  AlertTriangle,
  ArrowRight,
  Building2,
  Camera,
  Car,
  Check,
  CheckCircle2,
  Clock,
  HelpCircle,
  History,
  Info,
  Layers,
  LayoutGrid,
  Lock,
  Map as MapIcon,
  RefreshCw,
  Search,
  ShieldAlert,
  Unlock,
  Wifi,
  WifiOff,
  X,
  Zap,
  ZoomIn,
  ZoomOut,
} from 'lucide-react';
import {
  AdminFloorDetail,
  AdminMallSummary,
  AdminSlotDetail,
  BayType,
} from '../../types';
import { ConnectionStatus } from '../../hooks/useAdminWebSocket';
import { api } from '../../services/api';
import { adminQueryKeys } from '../../services/adminQueryKeys';

type OperationalBayStatus =
  | 'AVAILABLE'
  | 'RESERVED'
  | 'OCCUPIED'
  | 'MAINTENANCE'
  | 'UNKNOWN';

interface Props {
  selectedMallId?: number | null;
  selectedMallName?: string;
  malls?: AdminMallSummary[];
  onSelectMall?: (mallId: number | null) => void;
  floors: AdminFloorDetail[];
  slots: AdminSlotDetail[];
  selectedFloorId: number;
  onSelectFloor: (floorId: number) => void;
  isLoading?: boolean;
  isFetching?: boolean;
  error?: Error | null;
  onRefresh?: () => void;
  wsStatus?: ConnectionStatus;
  wsScopeLabel?: string;
  onOverrideStatus: (
    slotId: number,
    status: string,
    options?: { mallId?: number; floorId?: number; reason?: string }
  ) => Promise<any>;
}

const STATUS_STYLE: Record<
  OperationalBayStatus,
  {
    label: string;
    shortTag: string;
    tileBg: string;
    badgeBg: string;
    dotColor: string;
    textAccent: string;
    bumperColor: string;
  }
> = {
  AVAILABLE: {
    label: 'Available',
    shortTag: 'AVAIL',
    tileBg: 'bg-emerald-950/45 border-emerald-500/45 hover:border-emerald-400 text-emerald-100',
    badgeBg: 'bg-emerald-500/20 text-emerald-300 border-emerald-500/40',
    dotColor: 'bg-emerald-400',
    textAccent: 'text-emerald-300',
    bumperColor: 'bg-emerald-400/70',
  },
  RESERVED: {
    label: 'Reserved',
    shortTag: 'RESV',
    tileBg: 'bg-amber-950/45 border-amber-500/50 hover:border-amber-400 text-amber-100',
    badgeBg: 'bg-amber-500/20 text-amber-300 border-amber-500/40',
    dotColor: 'bg-amber-400',
    textAccent: 'text-amber-300',
    bumperColor: 'bg-amber-400/70',
  },
  OCCUPIED: {
    label: 'Occupied',
    shortTag: 'OCC',
    tileBg: 'bg-red-950/45 border-red-500/50 hover:border-red-400 text-rose-100',
    badgeBg: 'bg-red-500/20 text-red-300 border-red-500/40',
    dotColor: 'bg-red-400',
    textAccent: 'text-red-300',
    bumperColor: 'bg-red-400/75',
  },
  MAINTENANCE: {
    label: 'Maintenance',
    shortTag: 'MAINT',
    tileBg: 'bg-slate-800/75 border-slate-500/45 hover:border-slate-400 text-slate-200',
    badgeBg: 'bg-slate-500/20 text-slate-300 border-slate-500/40',
    dotColor: 'bg-slate-400',
    textAccent: 'text-slate-300',
    bumperColor: 'bg-slate-400/60',
  },
  UNKNOWN: {
    label: 'Unknown',
    shortTag: 'UNK',
    tileBg: 'bg-amber-950/25 border-dashed border-amber-400/45 hover:border-amber-300 text-amber-200',
    badgeBg: 'bg-amber-500/15 text-amber-200 border-amber-400/40',
    dotColor: 'bg-amber-300',
    textAccent: 'text-amber-200',
    bumperColor: 'bg-amber-300/60',
  },
};

function getOperationalStatus(slot: AdminSlotDetail): OperationalBayStatus {
  if (slot.physical_status === 'MAINTENANCE') return 'MAINTENANCE';
  if (slot.physical_status === 'UNKNOWN') return 'UNKNOWN';
  if (slot.physical_status === 'OCCUPIED') return 'OCCUPIED';
  if (slot.is_reserved) return 'RESERVED';
  return 'AVAILABLE';
}

function getTransitionBlockReason(
  slot: AdminSlotDetail,
  targetStatus: string,
  selectedMallId: number | null | undefined
): string | null {
  if (selectedMallId === null || selectedMallId === undefined) {
    return 'Select a specific facility before executing bay overrides.';
  }
  if (slot.has_active_session && targetStatus !== 'OCCUPIED') {
    return `Active session ${slot.active_session_code || ''} occupies this bay until customer checkout completes.`;
  }
  if (slot.is_reserved && targetStatus !== 'OCCUPIED') {
    return `Active ${slot.reservation_status || ''} reservation ${slot.active_reservation_code || ''} protects this bay against setting ${targetStatus}.`;
  }
  return null;
}

function formatTimestamp(ts?: string | null): string {
  if (!ts) return 'Not recorded';
  const normalized = /([zZ]|[+-]\d{2}:?\d{2})$/.test(ts) ? ts : `${ts.replace(' ', 'T')}Z`;
  const d = new Date(normalized);
  if (Number.isNaN(d.getTime())) return ts;
  return d.toLocaleString(undefined, {
    month: 'short',
    day: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
  });
}

function BayTypeIcon({ bayType }: { bayType: BayType | string }) {
  const normalized = (bayType || 'standard').toLowerCase();
  if (normalized === 'ev') {
    return (
      <span title="EV Fast Charge Bay" className="text-[#2DD4BF]">
        <Zap className="w-3.5 h-3.5" />
      </span>
    );
  }
  if (normalized === 'accessible') {
    return (
      <span title="Accessible / ADA Bay" className="text-sky-300">
        <Accessibility className="w-3.5 h-3.5" />
      </span>
    );
  }
  if (normalized === 'compact') {
    return (
      <span
        title="Compact / 2W Bay"
        className="text-[9px] font-extrabold px-1 py-0.5 rounded bg-black/40 text-slate-200 border border-white/10 leading-none"
      >
        CMP
      </span>
    );
  }
  return null;
}

export const FloorBayLayoutView: React.FC<Props> = ({
  selectedMallId = null,
  selectedMallName = 'All Facilities',
  malls = [],
  onSelectMall,
  floors,
  slots,
  selectedFloorId,
  onSelectFloor,
  isLoading = false,
  isFetching = false,
  error = null,
  onRefresh,
  wsStatus = 'connected',
  wsScopeLabel = 'Global Stream',
  onOverrideStatus,
}) => {
  const [selectedSlotId, setSelectedSlotId] = useState<number | null>(null);
  const [overrideTargetStatus, setOverrideTargetStatus] = useState<string>('MAINTENANCE');
  const [overrideReason, setOverrideReason] = useState<string>('');
  const [isConfirmingOverride, setIsConfirmingOverride] = useState<boolean>(false);
  const [isSubmitting, setIsSubmitting] = useState<boolean>(false);
  const [drawerError, setDrawerError] = useState<string | null>(null);
  const [drawerSuccess, setDrawerSuccess] = useState<string | null>(null);

  const [filterStatus, setFilterStatus] = useState<string>('ALL');
  const [filterBayType, setFilterBayType] = useState<string>('ALL');
  const [searchQuery, setSearchQuery] = useState<string>('');
  const [viewMode, setViewMode] = useState<'spatial' | 'grid'>('spatial');
  const [zoomScale, setZoomScale] = useState<number>(1);

  const currentFloor = useMemo(
    () => floors.find((f) => f.id === selectedFloorId) || null,
    [floors, selectedFloorId]
  );

  const listSelectedSlot = useMemo(
    () => slots.find((s) => s.id === selectedSlotId) || null,
    [slots, selectedSlotId]
  );

  // Fetch single-bay detail + recent audit logs when drawer is open
  const {
    data: detailSlot,
    isFetching: isDetailFetching,
    refetch: refetchSlotDetail,
  } = useQuery({
    queryKey: adminQueryKeys.slotDetail(selectedMallId ?? 'all', selectedSlotId ?? 0),
    queryFn: ({ signal }) =>
      api.getAdminSlotDetail(
        selectedSlotId as number,
        selectedMallId ?? undefined,
        selectedFloorId || undefined,
        signal
      ),
    enabled: selectedSlotId !== null && listSelectedSlot !== null,
    staleTime: 3000,
  });

  const activeDrawerSlot = listSelectedSlot ? detailSlot || listSelectedSlot : null;

  const openBayDrawer = (slot: AdminSlotDetail) => {
    setSelectedSlotId(slot.id);
    setDrawerError(null);
    setDrawerSuccess(null);
    setIsConfirmingOverride(false);
    setOverrideReason('');
    // Pick a safe non-conflicting default target status
    if (slot.has_active_session || slot.is_reserved) {
      setOverrideTargetStatus('OCCUPIED');
    } else if (slot.physical_status === 'AVAILABLE') {
      setOverrideTargetStatus('MAINTENANCE');
    } else {
      setOverrideTargetStatus('AVAILABLE');
    }
  };

  const closeBayDrawer = () => {
    setSelectedSlotId(null);
    setIsConfirmingOverride(false);
    setDrawerError(null);
    setDrawerSuccess(null);
  };

  // Escape closes open drawer
  useEffect(() => {
    if (selectedSlotId === null) return;
    const onKeyDown = (ev: KeyboardEvent) => {
      if (ev.key === 'Escape') {
        closeBayDrawer();
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [selectedSlotId]);

  // Metrics strictly computed from live slots response
  const metrics = useMemo(() => {
    const total = slots.length;
    let available = 0;
    let reserved = 0;
    let occupied = 0;
    let maintenance = 0;
    let unknown = 0;
    let activeSessions = 0;
    let activeReservations = 0;

    for (const s of slots) {
      const op = getOperationalStatus(s);
      if (op === 'AVAILABLE') available += 1;
      else if (op === 'RESERVED') reserved += 1;
      else if (op === 'OCCUPIED') occupied += 1;
      else if (op === 'MAINTENANCE') maintenance += 1;
      else unknown += 1;

      if (s.has_active_session) activeSessions += 1;
      if (s.is_reserved) activeReservations += 1;
    }

    const bookableCapacity = Math.max(0, total - maintenance - unknown);
    const occupancyPct =
      bookableCapacity > 0
        ? Math.round((occupied / bookableCapacity) * 1000) / 10
        : 0;

    return {
      total,
      available,
      reserved,
      occupied,
      maintenance,
      unknown,
      activeSessions,
      activeReservations,
      bookableCapacity,
      occupancyPct,
    };
  }, [slots]);

  const matchingSlotIds = useMemo(() => {
    const q = searchQuery.trim().toLowerCase();
    const matched = new Set<number>();

    for (const slot of slots) {
      const op = getOperationalStatus(slot);
      if (filterStatus !== 'ALL' && op !== filterStatus) continue;
      if (filterBayType !== 'ALL' && (slot.bay_type || '').toLowerCase() !== filterBayType) continue;
      if (q) {
        const haystack = [
          slot.slot_code,
          slot.bay_type,
          slot.zone_code,
          slot.zone_name,
          slot.customer_name,
          slot.vehicle_plate,
          slot.camera_code,
          slot.active_reservation_code,
          slot.active_session_code,
        ]
          .filter(Boolean)
          .join(' ')
          .toLowerCase();
        if (!haystack.includes(q)) continue;
      }
      matched.add(slot.id);
    }

    return matched;
  }, [slots, filterStatus, filterBayType, searchQuery]);

  const filteredSlots = useMemo(
    () => slots.filter((s) => matchingSlotIds.has(s.id)),
    [slots, matchingSlotIds]
  );

  // Spatial canvas geometry calculation from backend (x_pos, y_pos, width, height, rotation)
  const spatialModel = useMemo(() => {
    if (slots.length === 0) {
      return {
        hasValidCoords: false,
        canvasWidth: 880,
        canvasHeight: 380,
        minX: 0,
        minY: 0,
        padX: 36,
        padY: 44,
        aisleBand: null as { top: number; height: number } | null,
        zoneBoxes: [] as {
          key: string;
          label: string;
          left: number;
          top: number;
          width: number;
          height: number;
        }[],
      };
    }

    const coordPairs = new Set(slots.map((s) => `${s.x_pos}:${s.y_pos}`));
    const hasFiniteDims = slots.every(
      (s) =>
        Number.isFinite(s.x_pos) &&
        Number.isFinite(s.y_pos) &&
        Number.isFinite(s.width) &&
        Number.isFinite(s.height) &&
        s.width > 0 &&
        s.height > 0
    );
    const hasValidCoords = hasFiniteDims && coordPairs.size === slots.length;

    const minX = Math.min(...slots.map((s) => s.x_pos));
    const minY = Math.min(...slots.map((s) => s.y_pos));
    const maxX = Math.max(...slots.map((s) => s.x_pos + s.width));
    const maxY = Math.max(...slots.map((s) => s.y_pos + s.height));

    const padX = 40;
    const padY = 48;
    const canvasWidth = Math.max(760, maxX - minX + padX * 2);
    const canvasHeight = Math.max(360, maxY - minY + padY * 2);

    // Detect central driving corridor between upper row(s) and lower row(s)
    let aisleBand: { top: number; height: number } | null = null;
    const sortedYRanges = [...slots]
      .map((s) => ({ y1: s.y_pos, y2: s.y_pos + s.height }))
      .sort((a, b) => a.y1 - b.y1);

    let maxGap = 0;
    let currentBottom = sortedYRanges[0].y2;
    for (let i = 1; i < sortedYRanges.length; i += 1) {
      const gap = sortedYRanges[i].y1 - currentBottom;
      if (gap > maxGap && gap >= 50) {
        maxGap = gap;
        aisleBand = {
          top: currentBottom - minY + padY + 14,
          height: gap - 28,
        };
      }
      currentBottom = Math.max(currentBottom, sortedYRanges[i].y2);
    }

    // Group contiguous per-row zone segments so regions never overlap across aisles
    const zoneGroups = new Map<string, AdminSlotDetail[]>();
    for (const s of slots) {
      if (s.zone_code || s.zone_name) {
        const rowBucket = Math.round(s.y_pos / 60);
        const key = `${rowBucket}::${s.zone_code || ''}::${s.zone_name || ''}`;
        const list = zoneGroups.get(key) || [];
        list.push(s);
        zoneGroups.set(key, list);
      }
    }

    const zoneBoxes = Array.from(zoneGroups.entries()).map(([key, groupSlots]) => {
      const zx1 = Math.min(...groupSlots.map((s) => s.x_pos)) - minX + padX - 10;
      const zy1 = Math.min(...groupSlots.map((s) => s.y_pos)) - minY + padY - 22;
      const zx2 = Math.max(...groupSlots.map((s) => s.x_pos + s.width)) - minX + padX + 10;
      const zy2 = Math.max(...groupSlots.map((s) => s.y_pos + s.height)) - minY + padY + 10;
      const sample = groupSlots[0];
      const label = [sample.zone_code, sample.zone_name].filter(Boolean).join(' · ');
      return {
        key,
        label,
        left: zx1,
        top: zy1,
        width: zx2 - zx1,
        height: zy2 - zy1,
      };
    });

    return {
      hasValidCoords,
      canvasWidth,
      canvasHeight,
      minX,
      minY,
      padX,
      padY,
      aisleBand,
      zoneBoxes,
    };
  }, [slots]);

  const handleConfirmOverride = async () => {
    if (!activeDrawerSlot) return;
    const blockReason = getTransitionBlockReason(
      activeDrawerSlot,
      overrideTargetStatus,
      selectedMallId
    );
    if (blockReason) {
      setDrawerError(blockReason);
      setIsConfirmingOverride(false);
      return;
    }

    setIsSubmitting(true);
    setDrawerError(null);
    setDrawerSuccess(null);
    try {
      const res = await onOverrideStatus(activeDrawerSlot.id, overrideTargetStatus, {
        mallId: selectedMallId ?? undefined,
        floorId: activeDrawerSlot.floor_id,
        reason: overrideReason.trim() || undefined,
      });
      setIsConfirmingOverride(false);
      setOverrideReason('');
      setDrawerSuccess(
        `Committed: Bay ${res?.slot_code || activeDrawerSlot.slot_code} updated to ${res?.new_status || overrideTargetStatus}.`
      );
      await refetchSlotDetail();
    } catch (err: any) {
      setDrawerError(err?.message || 'Bay status override rejected by backend.');
      setIsConfirmingOverride(false);
    } finally {
      setIsSubmitting(false);
    }
  };

  const hasActiveFilters =
    filterStatus !== 'ALL' || filterBayType !== 'ALL' || searchQuery.trim().length > 0;

  return (
    <div className="space-y-5" data-testid="floor-bay-layout-view">
      {/* Header & Floor Selector */}
      <div className="p-5 rounded-2xl bg-gradient-to-r from-[#131A26] via-[#182232] to-[#131A26] border border-[#1F2937] flex flex-col xl:flex-row xl:items-center justify-between gap-4">
        <div>
          <div className="flex flex-wrap items-center gap-2.5">
            <Layers className="w-4 h-4 text-[#14B8A6]" />
            <span className="text-xs font-bold uppercase tracking-wider text-[#14B8A6]">
              Real-Time Floor Plan & Bay Control
            </span>
            <span className="text-[11px] px-2.5 py-0.5 rounded-full bg-[#0B0F17] border border-[#1F2937] text-[#94A3B8] font-semibold">
              {selectedMallId ? selectedMallName : 'All Facilities (Portfolio Scope)'}
            </span>
            <span
              className={`inline-flex items-center gap-1.5 text-[11px] font-bold px-2.5 py-0.5 rounded-full border ${
                wsStatus === 'connected'
                  ? 'bg-emerald-950/60 border-emerald-500/40 text-emerald-300'
                  : wsStatus === 'connecting'
                  ? 'bg-amber-950/60 border-amber-500/40 text-amber-300'
                  : 'bg-red-950/60 border-red-500/40 text-red-300'
              }`}
              data-testid="floorplan-sync-pill"
            >
              {wsStatus === 'connected' ? (
                <Wifi className="w-3 h-3" />
              ) : (
                <WifiOff className="w-3 h-3" />
              )}
              <span className="uppercase">{wsStatus}</span>
              <span className="opacity-70 font-normal hidden sm:inline">· {wsScopeLabel}</span>
            </span>
          </div>

          <h2 className="text-xl font-bold text-white mt-1.5">
            {currentFloor
              ? `${currentFloor.mall_name} — ${currentFloor.name} (${currentFloor.floor_code})`
              : 'Interactive Parking Floor Architecture'}
          </h2>
          <p className="text-xs text-[#94A3B8] mt-0.5">
            Live bay occupancy, reservation locks, camera linkage, and audited manual status overrides
          </p>
        </div>

        {/* Floor Pills & Manual Refresh */}
        <div className="flex flex-wrap items-center gap-2">
          {floors.map((fl) => {
            const isActiveFloor = selectedFloorId === fl.id;
            return (
              <button
                key={fl.id}
                type="button"
                data-testid={`floor-tab-${fl.id}`}
                onClick={() => {
                  closeBayDrawer();
                  onSelectFloor(fl.id);
                }}
                className={`py-2 px-3.5 rounded-xl text-xs font-bold transition-all flex items-center gap-2 ${
                  isActiveFloor
                    ? 'bg-[#14B8A6] text-[#0B0F17] shadow-lg shadow-teal-500/20'
                    : 'bg-[#182232] text-[#94A3B8] border border-[#1F2937] hover:bg-[#1F2937] hover:text-white'
                }`}
              >
                {selectedMallId === null && (
                  <span
                    className={`text-[10px] px-1.5 py-0.5 rounded font-semibold ${
                      isActiveFloor ? 'bg-black/20 text-[#0B0F17]' : 'bg-[#0B0F17] text-[#2DD4BF]'
                    }`}
                  >
                    {fl.mall_name.split(' ')[0]}
                  </span>
                )}
                <span>{fl.floor_code} · {fl.name}</span>
                <span
                  className={`text-[10px] px-1.5 py-0.5 rounded-full font-mono ${
                    isActiveFloor ? 'bg-black/25 text-[#0B0F17]' : 'bg-black/40 text-white'
                  }`}
                >
                  {fl.occupied_slots}/{fl.total_slots}
                </span>
              </button>
            );
          })}

          {onRefresh && (
            <button
              type="button"
              onClick={onRefresh}
              data-testid="refresh-floorplan-btn"
              title="Refresh authoritative REST snapshot"
              className="py-2 px-3 rounded-xl text-xs font-bold bg-[#101722] border border-[#1F2937] text-[#94A3B8] hover:text-white hover:border-[#14B8A6]/60 flex items-center gap-1.5 transition-all"
            >
              <RefreshCw className={`w-3.5 h-3.5 ${isFetching ? 'animate-spin text-[#14B8A6]' : ''}`} />
              <span>Sync</span>
            </button>
          )}
        </div>
      </div>

      {/* All-Facilities Read-Only Guard Banner */}
      {selectedMallId === null && (
        <div
          data-testid="all-facilities-bay-guard"
          className="p-4 rounded-2xl bg-amber-950/35 border border-amber-500/40 flex flex-col lg:flex-row lg:items-center justify-between gap-3"
        >
          <div className="flex items-start gap-3">
            <ShieldAlert className="w-5 h-5 text-amber-400 shrink-0 mt-0.5" />
            <div>
              <h3 className="text-xs font-bold uppercase tracking-wider text-amber-300">
                All Facilities Portfolio Mode — Read-Only Bay Control
              </h3>
              <p className="text-xs text-amber-100/85 mt-0.5">
                Cross-facility bay inspection is enabled. Select a specific facility scope below or in the header bar before committing bay status overrides.
              </p>
            </div>
          </div>

          {onSelectMall && malls.length > 0 && (
            <div className="flex flex-wrap items-center gap-2 shrink-0">
              {malls.map((m) => (
                <button
                  key={m.id}
                  type="button"
                  data-testid={`guard-select-mall-${m.id}`}
                  onClick={() => onSelectMall(m.id)}
                  className="px-3 py-1.5 rounded-xl bg-[#131A26] hover:bg-[#14B8A6] text-amber-200 hover:text-[#0B0F17] border border-amber-500/40 hover:border-[#14B8A6] text-xs font-bold transition-all flex items-center gap-1.5"
                >
                  <Building2 className="w-3.5 h-3.5" />
                  <span>Scope to {m.name}</span>
                </button>
              ))}
            </div>
          )}
        </div>
      )}

      {/* Degraded WebSocket Warning Banner */}
      {wsStatus !== 'connected' && (
        <div
          data-testid="floorplan-ws-degraded"
          className="px-4 py-2.5 rounded-xl bg-[#182232] border border-amber-500/35 flex items-center justify-between gap-3 text-xs text-amber-200"
        >
          <div className="flex items-center gap-2">
            <AlertTriangle className="w-4 h-4 text-amber-400 shrink-0" />
            <span>
              Live telemetry channel status: <strong className="uppercase">{wsStatus}</strong>. Automatic snapshot resync runs on reconnect; use Sync to refresh manually.
            </span>
          </div>
          {onRefresh && (
            <button
              type="button"
              onClick={onRefresh}
              className="px-2.5 py-1 rounded-lg bg-amber-500/20 border border-amber-500/40 text-amber-200 font-bold hover:bg-amber-500/30"
            >
              Refresh Snapshot
            </button>
          )}
        </div>
      )}

      {/* Floor-Level Live Metrics Bar (computed strictly from backend slots response) */}
      <div className="grid grid-cols-2 sm:grid-cols-4 xl:grid-cols-7 gap-3" data-testid="floor-metrics-bar">
        <div className="p-3.5 rounded-2xl bg-[#131A26] border border-[#1F2937]">
          <div className="text-[11px] font-semibold text-[#94A3B8] uppercase tracking-wider">Total Bays</div>
          <div className="text-2xl font-extrabold text-white mt-1 font-mono">{metrics.total}</div>
          <div className="text-[10px] text-[#64748B] mt-0.5">
            {currentFloor ? `${currentFloor.floor_code} configured` : 'Active floor'}
          </div>
        </div>

        <div className="p-3.5 rounded-2xl bg-[#131A26] border border-emerald-500/30">
          <div className="text-[11px] font-semibold text-emerald-300 uppercase tracking-wider">Bookable Free</div>
          <div className="text-2xl font-extrabold text-emerald-400 mt-1 font-mono">{metrics.available}</div>
          <div className="text-[10px] text-emerald-200/70 mt-0.5">Excludes reserved & locked</div>
        </div>

        <div className="p-3.5 rounded-2xl bg-[#131A26] border border-amber-500/30">
          <div className="text-[11px] font-semibold text-amber-300 uppercase tracking-wider">Reserved Hold</div>
          <div className="text-2xl font-extrabold text-amber-400 mt-1 font-mono">{metrics.reserved}</div>
          <div className="text-[10px] text-amber-200/70 mt-0.5">
            {metrics.activeReservations} total active res.
          </div>
        </div>

        <div className="p-3.5 rounded-2xl bg-[#131A26] border border-red-500/30">
          <div className="text-[11px] font-semibold text-red-300 uppercase tracking-wider">Occupied</div>
          <div className="text-2xl font-extrabold text-red-400 mt-1 font-mono">{metrics.occupied}</div>
          <div className="text-[10px] text-red-200/70 mt-0.5">
            {metrics.activeSessions} active session{metrics.activeSessions === 1 ? '' : 's'}
          </div>
        </div>

        <div className="p-3.5 rounded-2xl bg-[#131A26] border border-slate-600/40">
          <div className="text-[11px] font-semibold text-slate-300 uppercase tracking-wider">Maintenance</div>
          <div className="text-2xl font-extrabold text-slate-200 mt-1 font-mono">{metrics.maintenance}</div>
          <div className="text-[10px] text-slate-400 mt-0.5">Admin locked</div>
        </div>

        <div className="p-3.5 rounded-2xl bg-[#131A26] border border-amber-400/25">
          <div className="text-[11px] font-semibold text-amber-200 uppercase tracking-wider">Unknown</div>
          <div className="text-2xl font-extrabold text-amber-200 mt-1 font-mono">{metrics.unknown}</div>
          <div className="text-[10px] text-amber-200/60 mt-0.5">Sensor / offline</div>
        </div>

        <div className="p-3.5 rounded-2xl bg-[#131A26] border border-[#14B8A6]/35">
          <div className="text-[11px] font-semibold text-[#2DD4BF] uppercase tracking-wider">Occupancy Rate</div>
          <div className="text-2xl font-extrabold text-white mt-1 font-mono">{metrics.occupancyPct}%</div>
          <div className="text-[10px] text-[#94A3B8] mt-0.5">
            Over {metrics.bookableCapacity} operational bays
          </div>
        </div>
      </div>

      {/* Filter, Search & Map Controls Toolbar */}
      <div className="p-4 bg-[#131A26] rounded-2xl border border-[#1F2937] flex flex-wrap items-center justify-between gap-3">
        <div className="flex flex-wrap sm:flex-nowrap items-center gap-2.5 flex-1 min-w-[280px]">
          <div className="relative flex-1 min-w-[200px] max-w-xs">
            <Search className="w-4 h-4 absolute left-3 top-1/2 -translate-y-1/2 text-[#64748B]" />
            <input
              type="text"
              data-testid="bay-search-input"
              placeholder="Search bay, zone, plate, camera..."
              value={searchQuery}
              onChange={(e) => setSearchQuery(e.target.value)}
              className="w-full bg-[#0B0F17] border border-[#1F2937] rounded-xl pl-9 pr-3 py-2 text-xs text-white placeholder-[#64748B] focus:outline-none focus:border-[#14B8A6]"
            />
          </div>

          <select
            aria-label="Filter by bay type"
            data-testid="bay-type-filter"
            value={filterBayType}
            onChange={(e) => setFilterBayType(e.target.value)}
            className="bg-[#0B0F17] border border-[#1F2937] rounded-xl px-3 py-2 text-xs font-semibold text-white focus:outline-none focus:border-[#14B8A6]"
          >
            <option value="ALL">All Bay Types</option>
            <option value="standard">Standard</option>
            <option value="ev">EV Charging</option>
            <option value="accessible">Accessible (ADA)</option>
            <option value="compact">Compact / 2W</option>
          </select>
        </div>

        {/* Status Filter Pills */}
        <div className="flex flex-wrap items-center gap-1.5 text-xs">
          {(
            [
              { key: 'ALL', label: 'ALL', count: metrics.total },
              { key: 'AVAILABLE', label: 'AVAILABLE', count: metrics.available },
              { key: 'RESERVED', label: 'RESERVED', count: metrics.reserved },
              { key: 'OCCUPIED', label: 'OCCUPIED', count: metrics.occupied },
              { key: 'MAINTENANCE', label: 'MAINTENANCE', count: metrics.maintenance },
              { key: 'UNKNOWN', label: 'UNKNOWN', count: metrics.unknown },
            ] as const
          ).map((item) => (
            <button
              key={item.key}
              type="button"
              data-testid={`status-filter-${item.key}`}
              onClick={() => setFilterStatus(item.key)}
              className={`px-2.5 py-1.5 rounded-xl font-bold transition-all text-[11px] flex items-center gap-1.5 ${
                filterStatus === item.key
                  ? 'bg-[#14B8A6] text-[#0B0F17]'
                  : 'bg-[#182232] text-[#94A3B8] border border-[#1F2937] hover:text-white'
              }`}
            >
              <span>{item.label}</span>
              <span
                className={`text-[10px] font-mono px-1 rounded ${
                  filterStatus === item.key ? 'bg-black/20 text-[#0B0F17]' : 'bg-black/30 text-white'
                }`}
              >
                {item.count}
              </span>
            </button>
          ))}
        </div>

        {/* Layout Mode & Zoom Controls */}
        <div className="flex items-center gap-2 shrink-0">
          {viewMode === 'spatial' && (
            <div className="flex items-center bg-[#0B0F17] border border-[#1F2937] rounded-xl p-0.5">
              <button
                type="button"
                onClick={() => setZoomScale((z) => Math.max(0.75, +(z - 0.15).toFixed(2)))}
                title="Zoom Out"
                className="p-1.5 text-[#94A3B8] hover:text-white"
              >
                <ZoomOut className="w-3.5 h-3.5" />
              </button>
              <span className="px-1.5 text-[11px] font-mono text-white">
                {Math.round(zoomScale * 100)}%
              </span>
              <button
                type="button"
                onClick={() => setZoomScale((z) => Math.min(1.3, +(z + 0.15).toFixed(2)))}
                title="Zoom In"
                className="p-1.5 text-[#94A3B8] hover:text-white"
              >
                <ZoomIn className="w-3.5 h-3.5" />
              </button>
            </div>
          )}

          <div className="flex items-center bg-[#0B0F17] border border-[#1F2937] rounded-xl p-1">
            <button
              type="button"
              data-testid="view-mode-spatial"
              onClick={() => setViewMode('spatial')}
              className={`px-2.5 py-1 rounded-lg text-[11px] font-bold flex items-center gap-1.5 transition-all ${
                viewMode === 'spatial'
                  ? 'bg-[#14B8A6] text-[#0B0F17]'
                  : 'text-[#94A3B8] hover:text-white'
              }`}
            >
              <MapIcon className="w-3.5 h-3.5" />
              <span>2D Plan</span>
            </button>
            <button
              type="button"
              data-testid="view-mode-grid"
              onClick={() => setViewMode('grid')}
              className={`px-2.5 py-1 rounded-lg text-[11px] font-bold flex items-center gap-1.5 transition-all ${
                viewMode === 'grid'
                  ? 'bg-[#14B8A6] text-[#0B0F17]'
                  : 'text-[#94A3B8] hover:text-white'
              }`}
            >
              <LayoutGrid className="w-3.5 h-3.5" />
              <span>Matrix</span>
            </button>
          </div>
        </div>
      </div>

      {/* Main Floor Plan Viewport */}
      <div className="bg-[#131A26] rounded-3xl p-5 border border-[#1F2937] shadow-xl">
        {/* Status Legend */}
        <div className="flex flex-wrap items-center justify-between gap-3 pb-4 mb-4 border-b border-[#1F2937]">
          <div>
            <h3 className="font-extrabold text-sm text-white flex items-center gap-2">
              <span>{viewMode === 'spatial' ? '2D Spatial Coordinate Map' : 'Structured Bay Matrix'}</span>
              {hasActiveFilters && (
                <span className="text-[11px] px-2 py-0.5 rounded-full bg-[#14B8A6]/15 text-[#2DD4BF] border border-[#14B8A6]/30">
                  {filteredSlots.length} of {slots.length} matched
                </span>
              )}
            </h3>
            <p className="text-[11px] text-[#94A3B8] mt-0.5">
              {slots.length > 0 && spatialModel.hasValidCoords
                ? 'Positioned from backend floor geometry (x_pos, y_pos, width, height, rotation). Click any bay to inspect or override.'
                : 'Showing backend slot records for selected floor level.'}
            </p>
          </div>

          <div className="flex flex-wrap items-center gap-3 text-[11px]">
            {(Object.keys(STATUS_STYLE) as OperationalBayStatus[]).map((statusKey) => (
              <div key={statusKey} className="flex items-center gap-1.5">
                <span className={`w-2.5 h-2.5 rounded-full ${STATUS_STYLE[statusKey].dotColor}`} />
                <span className="text-[#94A3B8] font-medium">{STATUS_STYLE[statusKey].label}</span>
              </div>
            ))}
          </div>
        </div>

        {/* Loading State */}
        {isLoading && slots.length === 0 ? (
          <div className="p-14 text-center bg-[#0B0F17] rounded-2xl border border-[#1F2937]">
            <RefreshCw className="w-8 h-8 text-[#14B8A6] animate-spin mx-auto mb-3" />
            <p className="text-sm font-bold text-white">Loading Floor Telemetry & Bay Geometry...</p>
            <p className="text-xs text-[#64748B] mt-1">Synchronizing slots, camera links, and active reservations</p>
          </div>
        ) : error ? (
          /* API Error State */
          <div
            data-testid="floorplan-error-state"
            className="p-10 text-center bg-red-950/20 rounded-2xl border border-red-500/35"
          >
            <AlertTriangle className="w-9 h-9 text-red-400 mx-auto mb-2.5" />
            <h4 className="text-sm font-bold text-white">Failed to Load Floor Bay Data</h4>
            <p className="text-xs text-red-200/80 mt-1 max-w-md mx-auto">
              {error.message || 'Unable to retrieve floor plan slots from backend.'}
            </p>
            {onRefresh && (
              <button
                type="button"
                onClick={onRefresh}
                className="mt-4 px-4 py-2 rounded-xl bg-red-500/20 border border-red-500/40 text-red-200 text-xs font-bold hover:bg-red-500/30"
              >
                Retry Request
              </button>
            )}
          </div>
        ) : slots.length === 0 ? (
          /* Genuine Empty Facility / Empty Floor State */
          <div
            data-testid="empty-floor-state"
            className="p-12 text-center bg-[#0B0F17] rounded-2xl border border-dashed border-[#243247]"
          >
            <Building2 className="w-10 h-10 text-[#64748B] mx-auto mb-3" />
            <h4 className="text-sm font-bold text-white">
              Empty Floor Layout — 0 Configured Parking Bays
            </h4>
            <p className="text-xs text-[#94A3B8] mt-1.5 max-w-md mx-auto">
              {currentFloor
                ? `${currentFloor.mall_name} (${currentFloor.floor_code} · ${currentFloor.name}) currently has no provisioned parking bays in the database.`
                : 'No parking floors or bays are provisioned under this selection.'}
            </p>
          </div>
        ) : viewMode === 'spatial' && spatialModel.hasValidCoords ? (
          /* Interactive 2D Spatial Canvas */
          <div className="space-y-3">
            {filteredSlots.length === 0 && (
              <div className="px-4 py-2.5 rounded-xl bg-[#182232] border border-[#243247] flex items-center justify-between text-xs text-[#94A3B8]">
                <span>No bays match the current filter criteria. Matching bays are highlighted when filters clear.</span>
                <button
                  type="button"
                  onClick={() => {
                    setFilterStatus('ALL');
                    setFilterBayType('ALL');
                    setSearchQuery('');
                  }}
                  className="text-[#14B8A6] font-bold hover:underline"
                >
                  Clear Filters
                </button>
              </div>
            )}

            <div className="overflow-x-auto pb-2 rounded-2xl bg-[#0B0F17] border border-[#1F2937] p-4">
              {/* Entrance / Boom Barrier & Exit Strip */}
              <div className="min-w-[760px] flex items-center justify-between gap-3 mb-4 px-2">
                <div className="inline-flex items-center gap-2 bg-[#0F766E]/25 border border-[#14B8A6]/45 text-[#2DD4BF] px-3 py-1.5 rounded-xl text-[11px] font-bold">
                  <Lock className="w-3.5 h-3.5" />
                  <span>ENTRANCE BOOM BARRIER (SIMULATED)</span>
                  <ArrowRight className="w-3.5 h-3.5" />
                </div>

                <div className="text-[11px] text-[#64748B] font-mono">
                  {currentFloor?.floor_code} · {slots.length} BAYS · 2D COORDINATE CANVAS
                </div>

                <div className="inline-flex items-center gap-2 bg-[#182232] border border-[#243247] text-slate-300 px-3 py-1.5 rounded-xl text-[11px] font-bold">
                  <ArrowRight className="w-3.5 h-3.5" />
                  <span>EXIT RAMP</span>
                </div>
              </div>

              {/* Scaled Blueprint Canvas */}
              <div
                className="relative mx-auto rounded-2xl border border-[#1F2937] overflow-hidden"
                data-testid="spatial-floor-canvas"
                style={{
                  width: spatialModel.canvasWidth * zoomScale,
                  height: spatialModel.canvasHeight * zoomScale,
                  backgroundImage:
                    'radial-gradient(circle at 1px 1px, rgba(148,163,184,0.12) 1px, transparent 0)',
                  backgroundSize: `${24 * zoomScale}px ${24 * zoomScale}px`,
                  backgroundColor: '#0D131D',
                }}
              >
                {/* Zone Region Boundaries from Backend Zone Metadata */}
                {spatialModel.zoneBoxes.map((zb) => (
                  <div
                    key={zb.key}
                    style={{
                      left: zb.left * zoomScale,
                      top: zb.top * zoomScale,
                      width: zb.width * zoomScale,
                      height: zb.height * zoomScale,
                    }}
                    className="absolute rounded-xl border border-dashed border-[#14B8A6]/25 bg-[#14B8A6]/[0.02] pointer-events-none"
                  >
                    <span className="inline-block px-2 py-0.5 text-[10px] font-bold uppercase tracking-wider text-[#2DD4BF]/85 bg-[#0D131D] rounded-br-lg">
                      {zb.label}
                    </span>
                  </div>
                ))}

                {/* Central Driving Aisle */}
                {spatialModel.aisleBand && (
                  <div
                    style={{
                      left: 18 * zoomScale,
                      right: 18 * zoomScale,
                      top: spatialModel.aisleBand.top * zoomScale,
                      height: spatialModel.aisleBand.height * zoomScale,
                    }}
                    className="absolute rounded-xl border-y border-dashed border-[#243247] bg-[#131A26]/70 flex items-center justify-around pointer-events-none"
                  >
                    <div className="flex items-center gap-3 text-[11px] font-bold uppercase tracking-[0.2em] text-[#64748B]">
                      <ArrowRight className="w-4 h-4 text-[#14B8A6]/70" />
                      <span>Central Driving Aisle · 10 km/h Max</span>
                      <ArrowRight className="w-4 h-4 text-[#14B8A6]/70" />
                    </div>
                  </div>
                )}

                {/* Positioned Interactive Parking Bays */}
                {slots.map((slot) => {
                  const opStatus = getOperationalStatus(slot);
                  const style = STATUS_STYLE[opStatus];
                  const isSelected = selectedSlotId === slot.id;
                  const isMatch = matchingSlotIds.has(slot.id);
                  const isRotated180 = Math.abs((slot.rotation || 0) - 180) < 1;

                  const left = (slot.x_pos - spatialModel.minX + spatialModel.padX) * zoomScale;
                  const top = (slot.y_pos - spatialModel.minY + spatialModel.padY) * zoomScale;
                  const width = Math.max(52, slot.width * zoomScale);
                  const height = Math.max(88, slot.height * zoomScale);

                  return (
                    <button
                      key={slot.id}
                      type="button"
                      data-testid={`bay-tile-${slot.slot_code}`}
                      aria-label={`Bay ${slot.slot_code}, ${style.label}, type ${slot.bay_type}`}
                      onClick={() => openBayDrawer(slot)}
                      style={{ left, top, width, height }}
                      className={`absolute rounded-xl border-2 p-1.5 flex flex-col justify-between items-center text-center transition-all cursor-pointer select-none ${
                        style.tileBg
                      } ${
                        isSelected
                          ? 'ring-4 ring-[#14B8A6] shadow-lg shadow-teal-500/30 z-20 scale-[1.04]'
                          : 'z-10 hover:scale-[1.03]'
                      } ${isMatch ? 'opacity-100' : 'opacity-20'}`}
                    >
                      {/* Bumper bar indicating aisle orientation */}
                      <span
                        className={`w-8 h-1 rounded-full ${style.bumperColor} ${
                          isRotated180 ? 'order-last mt-0.5' : 'mb-0.5'
                        }`}
                      />

                      {/* Top metadata: Bay type & active session / camera dot */}
                      <div className="w-full flex items-center justify-between px-0.5">
                        <BayTypeIcon bayType={slot.bay_type} />
                        {!['ev', 'accessible', 'compact'].includes((slot.bay_type || '').toLowerCase()) && (
                          <span className="w-3" />
                        )}
                        <div className="flex items-center gap-0.5">
                          {slot.has_active_session && (
                            <span title="Active Parking Session">
                              <Car className="w-3 h-3 text-blue-300" />
                            </span>
                          )}
                          {slot.is_reserved && !slot.has_active_session && (
                            <span title="FastPass Reservation">
                              <Clock className="w-3 h-3 text-amber-300" />
                            </span>
                          )}
                          {slot.camera_code && (
                            <span
                              title={`Camera ${slot.camera_code} (${slot.camera_status || 'OFFLINE'})`}
                              className={`w-1.5 h-1.5 rounded-full ${
                                slot.camera_status === 'ONLINE' ? 'bg-emerald-400' : 'bg-amber-400/70'
                              }`}
                            />
                          )}
                        </div>
                      </div>

                      {/* Bay Code & Compact Status */}
                      <div className="my-auto">
                        <div className="text-[11px] font-extrabold text-white tracking-tight leading-tight">
                          {slot.slot_code}
                        </div>
                        <div className={`text-[9px] font-bold tracking-wider mt-0.5 ${style.textAccent}`}>
                          {style.shortTag}
                        </div>
                      </div>
                    </button>
                  );
                })}
              </div>
            </div>
          </div>
        ) : (
          /* Structured Bay Matrix Fallback / Toggle View */
          <div>
            {!spatialModel.hasValidCoords && viewMode === 'spatial' && (
              <div className="mb-3 px-4 py-2.5 rounded-xl bg-amber-950/30 border border-amber-500/30 text-xs text-amber-200 flex items-center gap-2">
                <Info className="w-4 h-4 text-amber-400 shrink-0" />
                <span>
                  Ordered Schematic Matrix — floor geometry coordinates are incomplete or overlapping for spatial canvas rendering.
                </span>
              </div>
            )}

            {filteredSlots.length === 0 ? (
              <div className="p-10 text-center bg-[#0B0F17] rounded-2xl border border-[#1F2937]">
                <Search className="w-8 h-8 text-[#64748B] mx-auto mb-2" />
                <h4 className="text-sm font-bold text-white">No Matching Bays</h4>
                <p className="text-xs text-[#64748B] mt-1">Adjust search terms or status filters.</p>
                <button
                  type="button"
                  onClick={() => {
                    setFilterStatus('ALL');
                    setFilterBayType('ALL');
                    setSearchQuery('');
                  }}
                  className="mt-3 px-4 py-1.5 rounded-xl bg-[#14B8A6] text-[#0B0F17] text-xs font-bold"
                >
                  Clear Filters
                </button>
              </div>
            ) : (
              <div
                data-testid="bay-matrix-grid"
                className="grid grid-cols-2 sm:grid-cols-3 md:grid-cols-4 lg:grid-cols-5 xl:grid-cols-6 gap-3 max-h-[620px] overflow-y-auto p-1"
              >
                {filteredSlots.map((slot) => {
                  const opStatus = getOperationalStatus(slot);
                  const style = STATUS_STYLE[opStatus];
                  const isSelected = selectedSlotId === slot.id;
                  return (
                    <button
                      key={slot.id}
                      type="button"
                      data-testid={`bay-card-${slot.slot_code}`}
                      onClick={() => openBayDrawer(slot)}
                      className={`p-3.5 rounded-2xl border text-xs text-left flex flex-col justify-between transition-all cursor-pointer ${
                        style.tileBg
                      } ${isSelected ? 'ring-2 ring-[#14B8A6]' : 'hover:scale-[1.02]'}`}
                    >
                      <div>
                        <div className="flex items-center justify-between gap-1">
                          <span className="font-extrabold text-sm text-white">{slot.slot_code}</span>
                          <span className="text-[10px] font-bold uppercase px-1.5 py-0.5 rounded bg-black/35 text-[#94A3B8]">
                            {slot.bay_type}
                          </span>
                        </div>

                        <div className={`mt-1.5 text-[11px] font-bold tracking-wide ${style.textAccent}`}>
                          {style.label}
                          {slot.physical_status !== opStatus && (
                            <span className="text-[10px] text-[#94A3B8] font-normal ml-1">
                              ({slot.physical_status})
                            </span>
                          )}
                        </div>

                        <div className="mt-2 space-y-1">
                          {slot.is_reserved && (
                            <div className="text-[10px] text-amber-300 font-semibold flex items-center gap-1">
                              <Clock className="w-3 h-3 shrink-0" />
                              <span>{slot.active_reservation_code || 'Reserved'}</span>
                            </div>
                          )}
                          {slot.has_active_session && (
                            <div className="text-[10px] text-blue-300 font-semibold flex items-center gap-1">
                              <Car className="w-3 h-3 shrink-0" />
                              <span>{slot.active_session_code || 'Active Session'}</span>
                            </div>
                          )}
                          {slot.camera_code && (
                            <div className="text-[10px] text-[#94A3B8] flex items-center gap-1">
                              <Camera className="w-3 h-3 text-[#14B8A6] shrink-0" />
                              <span>{slot.camera_code}</span>
                              <span
                                className={`ml-auto text-[9px] font-bold ${
                                  slot.camera_status === 'ONLINE' ? 'text-emerald-400' : 'text-amber-300'
                                }`}
                              >
                                {slot.camera_status}
                              </span>
                            </div>
                          )}
                        </div>
                      </div>

                      <div className="mt-3 pt-2 border-t border-white/10 flex items-center justify-between text-[10px] text-[#94A3B8]">
                        <span className="font-mono">({slot.x_pos}, {slot.y_pos})</span>
                        <span className="font-bold text-[#14B8A6]">Inspect →</span>
                      </div>
                    </button>
                  );
                })}
              </div>
            )}
          </div>
        )}
      </div>

      {/* Interactive Bay Details & Control Side Drawer */}
      {activeDrawerSlot && (
        <div
          className="fixed inset-0 z-50 flex justify-end bg-black/70 backdrop-blur-sm"
          role="dialog"
          aria-modal="true"
          aria-label={`Bay ${activeDrawerSlot.slot_code} details and administrative controls`}
          onClick={closeBayDrawer}
        >
          <div
            data-testid="bay-control-drawer"
            onClick={(e) => e.stopPropagation()}
            className="w-full max-w-lg h-full bg-[#131A26] border-l border-[#1F2937] shadow-2xl flex flex-col overflow-hidden"
          >
            {/* Drawer Header */}
            <div className="px-6 py-5 border-b border-[#1F2937] bg-[#101722] flex items-start justify-between gap-4">
              <div>
                <div className="flex items-center gap-2">
                  <span className="text-[10px] font-bold uppercase tracking-wider text-[#14B8A6]">
                    Bay Inspection & Control
                  </span>
                  <span
                    className={`text-[10px] font-bold px-2 py-0.5 rounded-full border ${
                      STATUS_STYLE[getOperationalStatus(activeDrawerSlot)].badgeBg
                    }`}
                  >
                    {STATUS_STYLE[getOperationalStatus(activeDrawerSlot)].label}
                  </span>
                  {isDetailFetching && (
                    <RefreshCw className="w-3 h-3 text-[#14B8A6] animate-spin" />
                  )}
                </div>
                <h3 className="text-2xl font-extrabold text-white mt-1">
                  Bay {activeDrawerSlot.slot_code}
                </h3>
                <p className="text-xs text-[#94A3B8] mt-0.5">
                  {activeDrawerSlot.mall_name || selectedMallName} ·{' '}
                  {activeDrawerSlot.floor_code || currentFloor?.floor_code}
                  {activeDrawerSlot.floor_name ? ` · ${activeDrawerSlot.floor_name}` : ''}
                </p>
              </div>

              <button
                type="button"
                data-testid="close-bay-drawer-btn"
                aria-label="Close bay control drawer"
                onClick={closeBayDrawer}
                className="w-8 h-8 rounded-full bg-[#182232] text-[#94A3B8] hover:text-white flex items-center justify-center border border-[#1F2937]"
              >
                <X className="w-4 h-4" />
              </button>
            </div>

            {/* Scrollable Body */}
            <div className="flex-1 overflow-y-auto p-6 space-y-5 text-xs">
              {/* Bay Identity & Spatial Specs */}
              <div className="p-4 rounded-2xl bg-[#0B0F17] border border-[#1F2937] space-y-2.5">
                <div className="text-[11px] font-bold uppercase tracking-wider text-[#94A3B8] mb-1">
                  Bay Metadata & Spatial Geometry
                </div>
                <div className="flex justify-between gap-3">
                  <span className="text-[#94A3B8]">Physical Sensor Status</span>
                  <span className="font-bold text-white font-mono">
                    {activeDrawerSlot.physical_status}
                  </span>
                </div>
                <div className="flex justify-between gap-3">
                  <span className="text-[#94A3B8]">Bay Type & Zone</span>
                  <span className="font-bold text-white uppercase">
                    {activeDrawerSlot.bay_type}
                    {activeDrawerSlot.zone_code ? ` · ${activeDrawerSlot.zone_code}` : ''}
                  </span>
                </div>
                {activeDrawerSlot.zone_name && (
                  <div className="flex justify-between gap-3">
                    <span className="text-[#94A3B8]">Zone Sector</span>
                    <span className="text-white font-medium">{activeDrawerSlot.zone_name}</span>
                  </div>
                )}
                <div className="flex justify-between gap-3">
                  <span className="text-[#94A3B8]">Spatial Coordinates</span>
                  <span className="font-mono text-white">
                    ({activeDrawerSlot.x_pos}, {activeDrawerSlot.y_pos}) ·{' '}
                    {activeDrawerSlot.width}×{activeDrawerSlot.height} · {activeDrawerSlot.rotation}°
                  </span>
                </div>
                {activeDrawerSlot.distance_to_entrance !== undefined &&
                  activeDrawerSlot.distance_to_entrance !== null && (
                    <div className="flex justify-between gap-3">
                      <span className="text-[#94A3B8]">Distance to Entrance</span>
                      <span className="text-white font-mono">
                        {activeDrawerSlot.distance_to_entrance}m
                      </span>
                    </div>
                  )}
                <div className="flex justify-between gap-3">
                  <span className="text-[#94A3B8]">Last Status Transition</span>
                  <span className="text-white">{formatTimestamp(activeDrawerSlot.last_status_change)}</span>
                </div>
              </div>

              {/* Active Reservation & Session Context */}
              <div
                data-testid="bay-reservation-session-card"
                className={`p-4 rounded-2xl border space-y-2 ${
                  activeDrawerSlot.has_active_session || activeDrawerSlot.is_reserved
                    ? 'bg-blue-950/25 border-blue-500/35'
                    : 'bg-[#0B0F17] border-[#1F2937]'
                }`}
              >
                <div className="flex items-center justify-between">
                  <span className="text-[11px] font-bold uppercase tracking-wider text-white flex items-center gap-1.5">
                    <Car className="w-3.5 h-3.5 text-[#14B8A6]" />
                    <span>Reservation & Active Session Context</span>
                  </span>
                  {(activeDrawerSlot.has_active_session || activeDrawerSlot.is_reserved) && (
                    <span className="text-[10px] font-bold px-2 py-0.5 rounded-full bg-amber-500/20 text-amber-300 border border-amber-500/40">
                      Protected
                    </span>
                  )}
                </div>

                {activeDrawerSlot.has_active_session || activeDrawerSlot.is_reserved ? (
                  <div className="space-y-2 pt-1">
                    {activeDrawerSlot.customer_name && (
                      <div className="flex justify-between">
                        <span className="text-[#94A3B8]">Driver / Customer</span>
                        <span className="font-bold text-white">{activeDrawerSlot.customer_name}</span>
                      </div>
                    )}
                    {activeDrawerSlot.vehicle_plate && (
                      <div className="flex justify-between">
                        <span className="text-[#94A3B8]">Vehicle Plate</span>
                        <span className="font-mono font-bold text-[#2DD4BF]">
                          {activeDrawerSlot.vehicle_plate}
                        </span>
                      </div>
                    )}
                    {activeDrawerSlot.active_reservation_code && (
                      <div className="flex justify-between">
                        <span className="text-[#94A3B8]">Reservation</span>
                        <span className="font-mono text-amber-300 font-bold">
                          {activeDrawerSlot.active_reservation_code} ({activeDrawerSlot.reservation_status})
                        </span>
                      </div>
                    )}
                    {activeDrawerSlot.active_session_code && (
                      <div className="flex justify-between">
                        <span className="text-[#94A3B8]">Active Session</span>
                        <span className="font-mono text-blue-300 font-bold">
                          {activeDrawerSlot.active_session_code} ({activeDrawerSlot.session_status})
                        </span>
                      </div>
                    )}
                    {activeDrawerSlot.session_entry_time && (
                      <div className="flex justify-between">
                        <span className="text-[#94A3B8]">Session Entry Time</span>
                        <span className="text-white">{formatTimestamp(activeDrawerSlot.session_entry_time)}</span>
                      </div>
                    )}
                    <div className="mt-2 p-2.5 rounded-xl bg-amber-950/40 border border-amber-500/35 text-[11px] text-amber-200 flex items-start gap-2">
                      <ShieldAlert className="w-4 h-4 text-amber-400 shrink-0 mt-0.5" />
                      <span>
                        Conflict Guard Active: This bay cannot be overridden to <strong>AVAILABLE</strong>, <strong>MAINTENANCE</strong>, or <strong>UNKNOWN</strong> while an active session or reservation is held.
                      </span>
                    </div>
                  </div>
                ) : (
                  <p className="text-[#64748B]">
                    No active customer reservation or parking session holds this bay.
                  </p>
                )}
              </div>

              {/* Camera Association & Sensor Status */}
              <div
                data-testid="bay-camera-card"
                className="p-4 rounded-2xl bg-[#0B0F17] border border-[#1F2937] space-y-2"
              >
                <div className="flex items-center justify-between">
                  <span className="text-[11px] font-bold uppercase tracking-wider text-white flex items-center gap-1.5">
                    <Camera className="w-3.5 h-3.5 text-[#14B8A6]" />
                    <span>CCTV Camera & Sensor Linkage</span>
                  </span>
                  <span
                    className={`text-[10px] font-bold px-2 py-0.5 rounded-full border ${
                      activeDrawerSlot.camera_status === 'ONLINE'
                        ? 'bg-emerald-500/15 text-emerald-300 border-emerald-500/40'
                        : activeDrawerSlot.camera_status === 'OFFLINE'
                        ? 'bg-red-500/15 text-red-300 border-red-500/40'
                        : 'bg-slate-700/40 text-slate-300 border-slate-600/40'
                    }`}
                  >
                    {activeDrawerSlot.camera_status || 'NO_CAMERA'}
                  </span>
                </div>
                {activeDrawerSlot.camera_code ? (
                  <>
                    <div className="flex justify-between">
                      <span className="text-[#94A3B8]">Camera Node</span>
                      <span className="font-bold text-[#2DD4BF]">{activeDrawerSlot.camera_code}</span>
                    </div>
                    {activeDrawerSlot.camera_name && (
                      <div className="flex justify-between gap-4">
                        <span className="text-[#94A3B8]">Zone Coverage</span>
                        <span className="text-right text-white">{activeDrawerSlot.camera_name}</span>
                      </div>
                    )}
                    <div className="flex justify-between">
                      <span className="text-[#94A3B8]">Last Heartbeat</span>
                      <span className="text-white">
                        {formatTimestamp(activeDrawerSlot.camera_last_heartbeat)}
                      </span>
                    </div>
                    {activeDrawerSlot.camera_status === 'OFFLINE' && (
                      <p className="text-[11px] text-amber-300 pt-1">
                        Camera stream is offline or heartbeat stale. Automated AI vision updates are paused for this lane; manual administrative overrides remain authoritative.
                      </p>
                    )}
                  </>
                ) : (
                  <p className="text-[#64748B]">
                    No dedicated camera polygon mapping is assigned to this bay yet.
                  </p>
                )}
              </div>

              {/* Administrative Status Override Panel */}
              <div
                data-testid="bay-override-panel"
                className="p-4 rounded-2xl bg-[#101722] border border-[#1F2937] space-y-3"
              >
                <div className="text-[11px] font-bold uppercase tracking-wider text-[#14B8A6]">
                  Backend-Authorized Bay Status Override
                </div>

                {selectedMallId === null ? (
                  <div className="p-3.5 rounded-xl bg-amber-950/35 border border-amber-500/40 space-y-2.5">
                    <p className="text-amber-200 text-xs">
                      Interactive bay control is disabled in <strong>All Facilities</strong> mode. Switch dashboard scope to{' '}
                      <strong>{activeDrawerSlot.mall_name || 'this facility'}</strong> to commit overrides.
                    </p>
                    {onSelectMall && activeDrawerSlot.mall_id && (
                      <button
                        type="button"
                        data-testid="drawer-scope-to-mall-btn"
                        onClick={() => onSelectMall(activeDrawerSlot.mall_id as number)}
                        className="w-full py-2 px-3 rounded-xl bg-[#14B8A6] text-[#0B0F17] font-bold text-xs hover:bg-[#0D9488] transition-all flex items-center justify-center gap-1.5"
                      >
                        <Building2 className="w-3.5 h-3.5" />
                        <span>Scope to {activeDrawerSlot.mall_name}</span>
                      </button>
                    )}
                  </div>
                ) : (
                  <>
                    <div className="grid grid-cols-2 gap-2">
                      {[
                        {
                          val: 'MAINTENANCE',
                          label: 'Maintenance Lock',
                          icon: Lock,
                          color: 'text-slate-300',
                        },
                        {
                          val: 'AVAILABLE',
                          label: 'Force Available',
                          icon: Unlock,
                          color: 'text-emerald-400',
                        },
                        {
                          val: 'OCCUPIED',
                          label: 'Force Occupied',
                          icon: CheckCircle2,
                          color: 'text-red-400',
                        },
                        {
                          val: 'UNKNOWN',
                          label: 'Set Unknown',
                          icon: HelpCircle,
                          color: 'text-amber-300',
                        },
                      ].map((opt) => {
                        const blockMsg = getTransitionBlockReason(
                          activeDrawerSlot,
                          opt.val,
                          selectedMallId
                        );
                        const isBlocked = Boolean(blockMsg);
                        const isSelectedOpt = overrideTargetStatus === opt.val;

                        return (
                          <button
                            key={opt.val}
                            type="button"
                            data-testid={`override-option-${opt.val}`}
                            disabled={isBlocked || isSubmitting}
                            title={blockMsg || opt.label}
                            onClick={() => {
                              setOverrideTargetStatus(opt.val);
                              setIsConfirmingOverride(false);
                              setDrawerError(null);
                            }}
                            className={`p-3 rounded-xl border text-left flex items-center justify-between gap-2 transition-all ${
                              isBlocked
                                ? 'bg-[#0B0F17] border-[#1F2937] text-[#475569] cursor-not-allowed opacity-60'
                                : isSelectedOpt
                                ? 'bg-[#182232] border-[#14B8A6] text-white shadow'
                                : 'bg-[#0B0F17] border-[#1F2937] text-[#94A3B8] hover:bg-[#182232] hover:text-white'
                            }`}
                          >
                            <span className="flex items-center gap-2">
                              <opt.icon className={`w-4 h-4 ${isBlocked ? 'text-[#475569]' : opt.color}`} />
                              <span className="font-semibold text-xs">{opt.label}</span>
                            </span>
                            {isBlocked && (
                              <span className="text-[9px] uppercase font-bold text-amber-400">
                                Blocked
                              </span>
                            )}
                          </button>
                        );
                      })}
                    </div>

                    <div>
                      <label
                        htmlFor="bay-override-reason"
                        className="block text-[11px] font-semibold text-[#94A3B8] mb-1"
                      >
                        Audit Reason / Operator Note (Optional)
                      </label>
                      <input
                        id="bay-override-reason"
                        data-testid="bay-override-reason-input"
                        type="text"
                        maxLength={200}
                        placeholder="e.g. Sensor recalibration or physical barrier inspection"
                        value={overrideReason}
                        onChange={(e) => setOverrideReason(e.target.value)}
                        className="w-full bg-[#0B0F17] border border-[#1F2937] rounded-xl px-3 py-2 text-xs text-white placeholder-[#64748B] focus:outline-none focus:border-[#14B8A6]"
                      />
                    </div>

                    {drawerError && (
                      <div
                        role="alert"
                        data-testid="bay-override-error"
                        className="p-3 rounded-xl bg-red-950/45 border border-red-500/45 text-red-200 text-xs flex items-start gap-2"
                      >
                        <AlertTriangle className="w-4 h-4 text-red-400 shrink-0 mt-0.5" />
                        <span>{drawerError}</span>
                      </div>
                    )}

                    {drawerSuccess && (
                      <div
                        role="status"
                        data-testid="bay-override-success"
                        className="p-3 rounded-xl bg-emerald-950/45 border border-emerald-500/45 text-emerald-200 text-xs flex items-start gap-2"
                      >
                        <Check className="w-4 h-4 text-emerald-400 shrink-0 mt-0.5" />
                        <span>{drawerSuccess}</span>
                      </div>
                    )}

                    {/* Two-Step Explicit Confirmation */}
                    {!isConfirmingOverride ? (
                      <button
                        type="button"
                        data-testid="review-override-btn"
                        disabled={
                          isSubmitting ||
                          Boolean(
                            getTransitionBlockReason(
                              activeDrawerSlot,
                              overrideTargetStatus,
                              selectedMallId
                            )
                          )
                        }
                        onClick={() => {
                          setDrawerError(null);
                          setDrawerSuccess(null);
                          setIsConfirmingOverride(true);
                        }}
                        className="w-full py-2.5 px-4 rounded-xl bg-[#14B8A6] hover:bg-[#0D9488] text-[#0B0F17] font-bold text-xs shadow-lg shadow-teal-500/20 disabled:opacity-45 disabled:cursor-not-allowed transition-all"
                      >
                        Review Transition to {overrideTargetStatus}
                      </button>
                    ) : (
                      <div
                        data-testid="override-confirm-box"
                        className="p-3.5 rounded-xl bg-[#182232] border border-[#14B8A6]/50 space-y-2.5"
                      >
                        <p className="text-xs text-white font-semibold">
                          Confirm setting Bay <span className="font-mono">{activeDrawerSlot.slot_code}</span>{' '}
                          from <span className="font-mono text-amber-300">{activeDrawerSlot.physical_status}</span>{' '}
                          to <span className="font-mono text-[#2DD4BF]">{overrideTargetStatus}</span>?
                        </p>
                        <div className="flex items-center gap-2">
                          <button
                            type="button"
                            data-testid="cancel-override-confirm-btn"
                            disabled={isSubmitting}
                            onClick={() => setIsConfirmingOverride(false)}
                            className="flex-1 py-2 rounded-xl bg-[#0B0F17] border border-[#1F2937] text-[#94A3B8] hover:text-white font-bold text-xs"
                          >
                            Cancel
                          </button>
                          <button
                            type="button"
                            data-testid="commit-override-btn"
                            disabled={isSubmitting}
                            onClick={handleConfirmOverride}
                            className="flex-1 py-2 rounded-xl bg-[#14B8A6] hover:bg-[#0D9488] text-[#0B0F17] font-bold text-xs flex items-center justify-center gap-1.5"
                          >
                            {isSubmitting ? (
                              <>
                                <RefreshCw className="w-3.5 h-3.5 animate-spin" />
                                <span>Committing...</span>
                              </>
                            ) : (
                              <span>Confirm Override</span>
                            )}
                          </button>
                        </div>
                      </div>
                    )}
                  </>
                )}
              </div>

              {/* Recent Audit & Telemetry Transitions */}
              {activeDrawerSlot.recent_logs && activeDrawerSlot.recent_logs.length > 0 && (
                <div
                  data-testid="bay-recent-logs"
                  className="p-4 rounded-2xl bg-[#0B0F17] border border-[#1F2937] space-y-2.5"
                >
                  <div className="text-[11px] font-bold uppercase tracking-wider text-[#94A3B8] flex items-center gap-1.5">
                    <History className="w-3.5 h-3.5 text-[#14B8A6]" />
                    <span>Recent Occupancy & Override History</span>
                  </div>
                  <div className="space-y-2 max-h-44 overflow-y-auto pr-1">
                    {activeDrawerSlot.recent_logs.map((log) => (
                      <div
                        key={log.id}
                        className="p-2.5 rounded-xl bg-[#131A26] border border-[#1F2937] flex items-center justify-between gap-2 text-[11px]"
                      >
                        <div>
                          <span className="font-mono font-bold text-white">
                            {log.previous_status} → {log.new_status}
                          </span>
                          <div className="text-[10px] text-[#94A3B8] mt-0.5">
                            {log.detection_source}
                            {log.camera_code ? ` · ${log.camera_code}` : ''}
                          </div>
                        </div>
                        <span className="text-[10px] text-[#64748B] font-mono shrink-0">
                          {formatTimestamp(log.triggered_at)}
                        </span>
                      </div>
                    ))}
                  </div>
                </div>
              )}

              <p className="text-[10px] text-[#64748B] leading-relaxed">
                SOFTWARE SIMULATION ONLY — No physical boom barrier or on-site hardware has been activated.
              </p>
            </div>
          </div>
        </div>
      )}
    </div>
  );
};
