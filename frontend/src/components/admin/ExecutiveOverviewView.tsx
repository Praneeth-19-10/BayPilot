import React from 'react';
import { AdminStats, AdminAnalytics, AdminFloorDetail, ParkingSlot } from '../../types';
import {
  AreaChart, Area, XAxis, YAxis, CartesianGrid, Tooltip, ResponsiveContainer
} from 'recharts';
import {
  ShieldCheck, AlertTriangle, Video, Clock, DollarSign,
  TrendingUp, Car, CheckCircle2, AlertOctagon, HelpCircle, Layers,
  Cpu, RefreshCw
} from 'lucide-react';

interface Props {
  stats: AdminStats | null;
  analytics: AdminAnalytics | null;
  selectedMallName: string;
  floors?: AdminFloorDetail[];
  floorSlots?: ParkingSlot[];
  selectedFloorId?: number;
  onSelectFloor?: (floorId: number) => void;
  onOverrideStatus?: (slotId: number, status: string) => Promise<void>;
  feedUrl?: string;
  streamError?: boolean;
  onStreamError?: () => void;
  onRetryStream?: () => void;
}

const COLORS = ['#14B8A6', '#3B82F6', '#8B5CF6', '#F59E0B'];

export const ExecutiveOverviewView: React.FC<Props> = ({
  stats,
  analytics,
  selectedMallName,
  floors,
  floorSlots = [],
  selectedFloorId = 1,
  onSelectFloor,
  onOverrideStatus,
  feedUrl = 'http://127.0.0.1:8000/api/ai/live-feed',
  streamError = false,
  onStreamError,
  onRetryStream,
}) => {
  return (
    <div className="space-y-6">
      {/* Top Banner */}
      <div className="p-4 rounded-2xl bg-gradient-to-r from-[#131A26] via-[#182232] to-[#131A26] border border-[#1F2937] flex flex-col md:flex-row md:items-center justify-between gap-4">
        <div>
          <div className="flex items-center gap-2">
            <span className="w-2.5 h-2.5 rounded-full bg-[#14B8A6] animate-pulse"></span>
            <span className="text-xs font-bold uppercase tracking-wider text-[#14B8A6]">
              Facility Executive Overview
            </span>
            <span className="text-xs text-[#64748B]">•</span>
            <span className="text-xs font-medium text-[#94A3B8]">{selectedMallName}</span>
          </div>
          <h2 className="text-xl font-bold text-white mt-1">
            Real-Time Operations & Occupancy Intelligence
          </h2>
        </div>
        <div className="flex items-center gap-3 text-xs">
          <div className="px-3 py-1.5 rounded-xl bg-emerald-950/40 border border-emerald-500/30 text-emerald-400 font-semibold flex items-center gap-1.5">
            <CheckCircle2 className="w-3.5 h-3.5" />
            <span>AI CCTV Vision Active</span>
          </div>
          <div className="px-3 py-1.5 rounded-xl bg-slate-800/60 border border-[#1F2937] text-[#94A3B8] font-mono">
            Mode: OPENCV_FALLBACK
          </div>
        </div>
      </div>

      {/* Empty Facility Banner */}
      {stats?.total_capacity === 0 && (
        <div className="p-6 rounded-3xl bg-blue-950/40 border border-blue-500/40 text-blue-200 shadow-xl">
          <div className="flex items-center gap-3">
            <div className="w-10 h-10 rounded-2xl bg-blue-500/20 border border-blue-500/40 flex items-center justify-center text-blue-300 shrink-0">
              <Layers className="w-5 h-5" />
            </div>
            <div>
              <div className="flex items-center gap-2">
                <span className="px-2 py-0.5 rounded text-[10px] font-mono bg-blue-900/60 text-blue-300 border border-blue-500/30 uppercase font-bold">
                  EMPTY FACILITY STATE
                </span>
                <span className="text-xs text-blue-400 font-bold">• 0 Bays Registered</span>
              </div>
              <h3 className="font-extrabold text-base text-white mt-1">{selectedMallName}</h3>
              <p className="text-xs text-blue-300/80 mt-0.5">
                This facility has no parking slots, active sessions, or AI camera sensors configured. Vision pipelines are safely idle with zero false detections.
              </p>
            </div>
          </div>
        </div>
      )}

      {/* Primary KPI Grid (8 Cards) */}
      <div className="grid grid-cols-2 md:grid-cols-4 gap-4">
        {/* Total Capacity */}
        <div className="p-5 bg-[#131A26] rounded-2xl border border-[#1F2937] shadow-xl">
          <div className="flex items-center justify-between">
            <span className="text-[11px] font-bold text-[#94A3B8] uppercase tracking-wider">Total Capacity</span>
            <Layers className="w-4 h-4 text-[#14B8A6]" />
          </div>
          <div className="text-2xl font-extrabold text-white mt-2">
            {stats?.total_capacity ?? 0}
          </div>
          <div className="text-[11px] text-emerald-400 font-medium mt-1">
            {stats?.total_available ?? 0} Spaces Available
          </div>
        </div>

        {/* Occupancy Rate */}
        <div className="p-5 bg-[#131A26] rounded-2xl border border-[#1F2937] shadow-xl">
          <div className="flex items-center justify-between">
            <span className="text-[11px] font-bold text-[#94A3B8] uppercase tracking-wider">Occupancy Rate</span>
            <TrendingUp className="w-4 h-4 text-[#14B8A6]" />
          </div>
          <div className="text-2xl font-extrabold text-[#14B8A6] mt-2">
            {stats?.occupancy_rate_percentage ?? 0}%
          </div>
          <div className="text-[11px] text-red-400 font-medium mt-1">
            {stats?.total_occupied ?? 0} Bays Occupied
          </div>
        </div>

        {/* Active Reservations */}
        <div className="p-5 bg-[#131A26] rounded-2xl border border-[#1F2937] shadow-xl">
          <div className="flex items-center justify-between">
            <span className="text-[11px] font-bold text-[#94A3B8] uppercase tracking-wider">Active Bookings</span>
            <Clock className="w-4 h-4 text-amber-400" />
          </div>
          <div className="text-2xl font-extrabold text-amber-400 mt-2">
            {stats?.active_reservations ?? 0}
          </div>
          <div className="text-[11px] text-[#94A3B8] font-medium mt-1">
            FastPass QR Validated
          </div>
        </div>

        {/* Active Sessions & Overstay */}
        <div className="p-5 bg-[#131A26] rounded-2xl border border-[#1F2937] shadow-xl">
          <div className="flex items-center justify-between">
            <span className="text-[11px] font-bold text-[#94A3B8] uppercase tracking-wider">Active Sessions</span>
            <Car className="w-4 h-4 text-blue-400" />
          </div>
          <div className="text-2xl font-extrabold text-white mt-2">
            {stats?.active_sessions ?? 0}
          </div>
          <div className="text-[11px] font-medium mt-1">
            {(stats?.overstay_sessions ?? 0) > 0 ? (
              <span className="text-red-400 font-bold">⚠️ {stats?.overstay_sessions} Overstaying</span>
            ) : (
              <span className="text-emerald-400">All within schedule</span>
            )}
          </div>
        </div>

        {/* AI Camera Health */}
        <div className="p-5 bg-[#131A26] rounded-2xl border border-[#1F2937] shadow-xl">
          <div className="flex items-center justify-between">
            <span className="text-[11px] font-bold text-[#94A3B8] uppercase tracking-wider">CCTV Cameras</span>
            <Video className="w-4 h-4 text-emerald-400" />
          </div>
          <div className="text-2xl font-extrabold text-emerald-400 mt-2">
            {stats?.online_cameras ?? 0}/{stats?.total_cameras ?? 0}
          </div>
          <div className="text-[11px] text-[#94A3B8] font-medium mt-1">
            {(stats?.offline_cameras ?? 0) > 0 ? (
              <span className="text-red-400">{stats?.offline_cameras} Offline</span>
            ) : (
              <span className="text-emerald-400">100% Heartbeats Fresh</span>
            )}
          </div>
        </div>

        {/* Unknown & Maintenance Bays */}
        <div className="p-5 bg-[#131A26] rounded-2xl border border-[#1F2937] shadow-xl">
          <div className="flex items-center justify-between">
            <span className="text-[11px] font-bold text-[#94A3B8] uppercase tracking-wider">Sensor Health</span>
            <HelpCircle className="w-4 h-4 text-slate-400" />
          </div>
          <div className="text-2xl font-extrabold text-slate-200 mt-2">
            {stats?.total_unknown ?? 0} Unknown
          </div>
          <div className="text-[11px] text-[#94A3B8] font-medium mt-1">
            {stats?.total_maintenance ?? 0} Maintenance Locks
          </div>
        </div>

        {/* Verified Collected Revenue */}
        <div className="p-5 bg-[#131A26] rounded-2xl border border-[#1F2937] shadow-xl">
          <div className="flex items-center justify-between">
            <span className="text-[11px] font-bold text-[#94A3B8] uppercase tracking-wider">Verified Collected</span>
            <DollarSign className="w-4 h-4 text-emerald-400" />
          </div>
          <div className="text-2xl font-extrabold text-emerald-400 mt-2">
            ₹{stats?.verified_collected_revenue ? stats.verified_collected_revenue.toFixed(2) : '0.00'}
          </div>
          <div className="text-[10px] text-emerald-400/80 font-medium mt-1">
            Settled Receipts (Non-Simulated)
          </div>
        </div>

        {/* Pending Penalties / Prepaid */}
        <div className="p-5 bg-[#131A26] rounded-2xl border border-[#1F2937] shadow-xl">
          <div className="flex items-center justify-between">
            <span className="text-[11px] font-bold text-[#94A3B8] uppercase tracking-wider">Pending Penalties</span>
            <AlertOctagon className="w-4 h-4 text-amber-400" />
          </div>
          <div className="text-2xl font-extrabold text-amber-400 mt-2">
            ₹{stats?.pending_penalty_revenue ? stats.pending_penalty_revenue.toFixed(2) : '0.00'}
          </div>
          <div className="text-[10px] text-amber-400/80 font-medium mt-1">
            Active Overstay Accruals (Sandbox)
          </div>
        </div>
      </div>

      {/* Main Grid: Live AI Camera Feed & Hourly Occupancy Area Chart */}
      <div className="grid grid-cols-1 lg:grid-cols-2 gap-6">
        {/* Live CCTV Feed Card */}
        <div className="bg-[#131A26] text-white rounded-3xl p-6 border border-[#1F2937] shadow-xl flex flex-col justify-between">
          <div>
            <div className="flex items-center justify-between pb-4 border-b border-[#1F2937] mb-4">
              <div className="flex items-center gap-2">
                <span className="w-2.5 h-2.5 rounded-full bg-red-500 animate-ping"></span>
                <span className="font-bold text-sm tracking-wide">
                  CCTV CAM-B1-01 — Live Detection Feed
                </span>
              </div>
              <span className="text-[10px] font-bold bg-[#0F766E]/20 border border-[#14B8A6]/30 px-2.5 py-1 rounded-full text-[#2DD4BF]">
                OpenCV + Polygon IoU
              </span>
            </div>

            {/* Video Stream Container */}
            <div className="relative rounded-2xl overflow-hidden bg-black aspect-video flex items-center justify-center border border-[#1F2937]">
              {!streamError ? (
                <img
                  src={feedUrl}
                  alt="AI CCTV Stream"
                  onError={onStreamError}
                  className="w-full h-full object-cover"
                />
              ) : (
                <div className="text-center p-6 text-[#94A3B8] space-y-2">
                  <Video className="w-10 h-10 mx-auto text-[#14B8A6]" />
                  <div className="text-xs font-semibold text-white">Camera Streaming Service Initializing...</div>
                  {onRetryStream && (
                    <button
                      onClick={onRetryStream}
                      className="px-3 py-1 bg-[#182232] border border-[#1F2937] text-xs rounded-lg hover:bg-[#1F2937] text-white"
                    >
                      Retry Stream
                    </button>
                  )}
                </div>
              )}

              {/* Overlaid Detection Badges */}
              <div className="absolute top-3 left-3 bg-black/80 backdrop-blur-md px-2.5 py-1 rounded-md text-[10px] font-mono text-emerald-400 border border-emerald-500/30">
                FPS: ~15.2 | CONF: 0.65 | OPENCV_FALLBACK
              </div>

              {/* Synthetic Footage Notice */}
              <div className="absolute bottom-3 right-3 bg-amber-950/85 backdrop-blur-md px-2.5 py-1 rounded-md text-[10px] font-mono text-amber-300 border border-amber-500/40">
                [DEMO MODE: SYNTHETIC CCTV FOOTAGE]
              </div>
            </div>
          </div>

          <div className="mt-4 pt-3 border-t border-[#1F2937] text-[11px] text-[#94A3B8] flex items-center justify-between">
            <span>Mapped Bays: B1-A01 (Occupied), B1-A02 (Dynamic), B1-A03 (Free)</span>
            <span className="text-amber-400 font-semibold">[DEMO MODE: SYNTHETIC CCTV FOOTAGE]</span>
          </div>
        </div>

        {/* Hourly Occupancy Chart */}
        <div className="bg-[#131A26] rounded-3xl p-6 border border-[#1F2937] shadow-xl">
          <div className="flex items-center justify-between mb-4">
            <div>
              <h3 className="font-extrabold text-base text-white">Occupancy & Traffic Trends</h3>
              <p className="text-xs text-[#94A3B8]">Hourly parking density and reservation curves</p>
            </div>
            <span className="text-xs font-bold text-[#14B8A6] bg-[#0F766E]/20 border border-[#14B8A6]/30 px-2.5 py-0.5 rounded-full">
              Live Synchronized
            </span>
          </div>

          <div className="h-64">
            <ResponsiveContainer width="100%" height="100%">
              <AreaChart data={analytics?.hourly_occupancy || []}>
                <defs>
                  <linearGradient id="colorOccKpi" x1="0" y1="0" x2="0" y2="1">
                    <stop offset="5%" stopColor="#14B8A6" stopOpacity={0.4} />
                    <stop offset="95%" stopColor="#14B8A6" stopOpacity={0.0} />
                  </linearGradient>
                </defs>
                <CartesianGrid strokeDasharray="3 3" stroke="#1F2937" />
                <XAxis dataKey="hour" stroke="#64748B" fontSize={11} />
                <YAxis stroke="#64748B" fontSize={11} />
                <Tooltip
                  contentStyle={{
                    backgroundColor: '#182232',
                    borderColor: '#1F2937',
                    borderRadius: '0.75rem',
                    color: '#F1F5F9',
                  }}
                  itemStyle={{ color: '#14B8A6' }}
                />
                <Area
                  type="monotone"
                  dataKey="occupancy"
                  stroke="#14B8A6"
                  strokeWidth={2}
                  fillOpacity={1}
                  fill="url(#colorOccKpi)"
                  name="Vehicles Parked"
                />
              </AreaChart>
            </ResponsiveContainer>
          </div>
        </div>
      </div>

      {/* Manual Slot Status Controller */}
      <div className="bg-[#131A26] rounded-3xl p-6 border border-[#1F2937] shadow-xl">
        <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4 mb-4">
          <div>
            <h3 className="font-extrabold text-lg text-white">Floor Parking Bay Manager</h3>
            <p className="text-xs text-[#94A3B8]">
              Inspect bay status or apply manual maintenance overrides
            </p>
          </div>

          {/* Floor tabs (strictly scoped to current mall's valid floors) */}
          {onSelectFloor && (floors === undefined || floors.length > 0) && (
            <div className="flex flex-wrap gap-2">
              {floors !== undefined
                ? floors.map((fl) => (
                    <button
                      key={fl.id}
                      onClick={() => onSelectFloor(fl.id)}
                      className={`py-1.5 px-3 rounded-xl text-xs font-bold transition-all ${
                        selectedFloorId === fl.id
                          ? 'bg-[#14B8A6] text-white shadow-sm'
                          : 'bg-[#182232] text-[#94A3B8] border border-[#1F2937] hover:bg-[#1F2937] hover:text-white'
                      }`}
                    >
                      {fl.name}
                    </button>
                  ))
                : [1, 2, 3].map((fId) => (
                    <button
                      key={fId}
                      onClick={() => onSelectFloor(fId)}
                      className={`py-1.5 px-3 rounded-xl text-xs font-bold transition-all ${
                        selectedFloorId === fId
                          ? 'bg-[#14B8A6] text-white shadow-sm'
                          : 'bg-[#182232] text-[#94A3B8] border border-[#1F2937] hover:bg-[#1F2937] hover:text-white'
                      }`}
                    >
                      Basement {fId}
                    </button>
                  ))}
            </div>
          )}
        </div>

        {/* Slot Grid with Status Change Buttons */}
        {floorSlots.length === 0 ? (
          <div className="p-8 text-center bg-[#101722] rounded-2xl border border-[#1F2937]">
            <Layers className="w-8 h-8 text-[#64748B] mx-auto mb-2" />
            <h4 className="text-xs font-bold text-white">No Parking Bays Configured</h4>
            <p className="text-[11px] text-[#64748B] mt-1 max-w-sm mx-auto">
              This floor level does not currently contain active parking bays.
            </p>
          </div>
        ) : (
          <div className="grid grid-cols-2 sm:grid-cols-4 md:grid-cols-6 lg:grid-cols-8 gap-3 max-h-96 overflow-y-auto p-1">
            {floorSlots.map((slot) => (
              <div
                key={slot.id}
                className={`p-3 rounded-2xl border text-xs flex flex-col justify-between ${
                  slot.physical_status === 'OCCUPIED'
                    ? 'bg-red-950/40 border-red-500/30'
                    : slot.physical_status === 'MAINTENANCE'
                    ? 'bg-slate-800/40 border-slate-600/30'
                    : slot.physical_status === 'UNKNOWN'
                    ? 'bg-amber-950/40 border-amber-500/30'
                    : 'bg-emerald-950/40 border-emerald-500/30'
                }`}
              >
                <div>
                  <div className="font-bold text-sm text-white">{slot.slot_code}</div>
                  <div className="text-[10px] text-[#94A3B8] uppercase">{slot.bay_type}</div>
                  <div
                    className={`mt-1 text-[11px] font-bold ${
                      slot.physical_status === 'OCCUPIED'
                        ? 'text-red-400'
                        : slot.physical_status === 'MAINTENANCE'
                        ? 'text-slate-400'
                        : slot.physical_status === 'UNKNOWN'
                        ? 'text-amber-400'
                        : 'text-emerald-400'
                    }`}
                  >
                    {slot.physical_status}
                  </div>
                </div>

                {/* Status change actions */}
                {onOverrideStatus && (
                  <div className="mt-3 pt-2 border-t border-white/5 flex gap-1">
                    <button
                      onClick={() => onOverrideStatus(slot.id, 'AVAILABLE')}
                      title="Mark Available"
                      className="flex-1 py-1 bg-[#182232] rounded text-[10px] font-bold text-emerald-400 hover:bg-emerald-950/60 border border-emerald-500/30 transition-colors"
                    >
                      Free
                    </button>
                    <button
                      onClick={() => onOverrideStatus(slot.id, 'OCCUPIED')}
                      title="Mark Occupied"
                      className="flex-1 py-1 bg-[#182232] rounded text-[10px] font-bold text-red-400 hover:bg-red-950/60 border border-red-500/30 transition-colors"
                    >
                      Occ
                    </button>
                    <button
                      onClick={() => onOverrideStatus(slot.id, 'MAINTENANCE')}
                      title="Mark Maintenance"
                      className="flex-1 py-1 bg-[#182232] rounded text-[10px] font-bold text-slate-300 hover:bg-slate-800 border border-slate-600/30 transition-colors"
                    >
                      Maint
                    </button>
                  </div>
                )}
              </div>
            ))}
          </div>
        )}
      </div>

      {/* Recent Occupancy Audit Logs */}
      <div className="bg-[#131A26] rounded-3xl p-6 border border-[#1F2937] shadow-xl">
        <h3 className="font-extrabold text-base text-white mb-1">Recent AI Vision Audit Events</h3>
        <p className="text-xs text-[#94A3B8] mb-4">
          Real-time event log generated by Ultralytics YOLO & polygon matcher
        </p>

        {(!analytics?.recent_events || analytics.recent_events.length === 0) ? (
          <div className="p-8 text-center bg-[#182232] rounded-2xl border border-[#1F2937]">
            <Cpu className="w-10 h-10 text-[#14B8A6] mx-auto mb-2 opacity-80" />
            <h4 className="text-sm font-bold text-white">AI Vision Stream Active</h4>
            <p className="text-xs text-[#94A3B8] mt-1 max-w-md mx-auto">
              Real-time multi-frame verification is active. Vehicle entry and bay occupancy transitions are automatically logged here as state changes occur.
            </p>
          </div>
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full text-left text-xs">
              <thead>
                <tr className="border-b border-[#1F2937] text-[#94A3B8] font-semibold">
                  <th className="pb-3">Slot Code</th>
                  <th className="pb-3">Camera Source</th>
                  <th className="pb-3">State Transition</th>
                  <th className="pb-3">Confidence</th>
                  <th className="pb-3 text-right">Timestamp</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-[#1F2937]">
                {analytics.recent_events.map((ev) => (
                  <tr key={ev.id} className="hover:bg-[#182232]/50 transition-colors">
                    <td className="py-2.5 font-bold text-white">{ev.slot_code}</td>
                    <td className="py-2.5 text-[#94A3B8]">{ev.camera_code}</td>
                    <td className="py-2.5">
                      <span
                        className={`px-2 py-0.5 rounded-full text-[10px] font-bold ${
                          ev.new_status === 'OCCUPIED'
                            ? 'bg-red-950/60 border border-red-500/40 text-red-300'
                            : 'bg-emerald-950/60 border border-emerald-500/40 text-emerald-300'
                        }`}
                      >
                        {ev.previous_status} → {ev.new_status}
                      </span>
                    </td>
                    <td className="py-2.5 font-mono text-[#94A3B8]">
                      {(ev.confidence * 100).toFixed(0)}%
                    </td>
                    <td className="py-2.5 text-right text-[#94A3B8]">
                      {new Date(ev.timestamp).toLocaleTimeString()}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </div>
    </div>
  );
};
