import React, { useState } from 'react';
import { AdminSessionDetail } from '../../types';
import {
  Car, Clock, AlertTriangle, CheckCircle2, ShieldCheck,
  Search, Filter, DollarSign, ArrowUpRight
} from 'lucide-react';

interface Props {
  sessions: AdminSessionDetail[];
}

export const ActiveSessionsView: React.FC<Props> = ({ sessions }) => {
  const [statusFilter, setStatusFilter] = useState<string>('ALL');
  const [searchQuery, setSearchQuery] = useState<string>('');
  const [selectedSession, setSelectedSession] = useState<AdminSessionDetail | null>(null);

  const filteredSessions = sessions.filter((s) => {
    if (statusFilter === 'ACTIVE' && s.status !== 'ACTIVE') return false;
    if (statusFilter === 'COMPLETED' && s.status !== 'COMPLETED') return false;
    if (statusFilter === 'OVERSTAY' && !s.is_overstay) return false;
    if (searchQuery.trim()) {
      const q = searchQuery.toLowerCase();
      return (
        s.session_code.toLowerCase().includes(q) ||
        s.slot_code.toLowerCase().includes(q) ||
        s.customer_name.toLowerCase().includes(q) ||
        s.license_plate.toLowerCase().includes(q)
      );
    }
    return true;
  });

  return (
    <div className="space-y-6">
      {/* Header */}
      <div className="p-4 rounded-2xl bg-gradient-to-r from-[#131A26] via-[#182232] to-[#131A26] border border-[#1F2937] flex flex-col md:flex-row md:items-center justify-between gap-4">
        <div>
          <div className="flex items-center gap-2">
            <Car className="w-4 h-4 text-[#14B8A6]" />
            <span className="text-xs font-bold uppercase tracking-wider text-[#14B8A6]">
              Real-Time Parking Session Management
            </span>
          </div>
          <h2 className="text-xl font-bold text-white mt-1">
            Active Parking Sessions & Live Overstay Operations
          </h2>
          <p className="text-xs text-[#94A3B8] mt-0.5">
            Monitor real-time vehicle durations, grace periods (15m buffer), and server-synchronized penalties
          </p>
        </div>

        <div className="flex items-center gap-2">
          <span className="px-3 py-1.5 rounded-xl bg-blue-950/50 border border-blue-500/30 text-xs font-mono text-blue-300">
            Active On-Site: {sessions.filter((s) => s.status === 'ACTIVE').length}
          </span>
          <span className="px-3 py-1.5 rounded-xl bg-red-950/50 border border-red-500/30 text-xs font-mono text-red-300">
            Overstaying: {sessions.filter((s) => s.is_overstay).length}
          </span>
        </div>
      </div>

      {/* Filter and Search Bar */}
      <div className="p-4 bg-[#131A26] rounded-2xl border border-[#1F2937] flex flex-col sm:flex-row sm:items-center justify-between gap-4">
        <div className="relative flex-1 max-w-sm">
          <Search className="w-4 h-4 absolute left-3 top-1/2 -translate-y-1/2 text-[#64748B]" />
          <input
            type="text"
            placeholder="Search session code, bay, plate, or customer..."
            value={searchQuery}
            onChange={(e) => setSearchQuery(e.target.value)}
            className="w-full bg-[#101722] border border-[#1F2937] rounded-xl pl-9 pr-3 py-2 text-xs text-white placeholder-[#64748B] focus:outline-none focus:border-[#14B8A6]"
          />
        </div>

        {/* Status Filter Buttons */}
        <div className="flex items-center gap-1.5 overflow-x-auto text-xs">
          {['ALL', 'ACTIVE', 'COMPLETED', 'OVERSTAY'].map((st) => (
            <button
              key={st}
              onClick={() => setStatusFilter(st)}
              className={`px-3 py-1.5 rounded-xl font-bold transition-all text-[11px] ${
                statusFilter === st
                  ? 'bg-[#14B8A6] text-white'
                  : 'bg-[#182232] text-[#94A3B8] border border-[#1F2937] hover:text-white'
              }`}
            >
              {st === 'OVERSTAY' ? '⚠️ OVERSTAY ONLY' : st}
            </button>
          ))}
        </div>
      </div>

      {/* Sessions Table */}
      <div className="bg-[#131A26] rounded-3xl p-6 border border-[#1F2937] shadow-xl">
        <div className="overflow-x-auto">
          <table className="w-full text-left text-xs">
            <thead>
              <tr className="border-b border-[#1F2937] text-[#94A3B8] font-semibold">
                <th className="pb-3">Session Code</th>
                <th className="pb-3">Customer</th>
                <th className="pb-3">Bay Code</th>
                <th className="pb-3">Vehicle Plate</th>
                <th className="pb-3">Entry Time</th>
                <th className="pb-3">Scheduled End</th>
                <th className="pb-3">Duration</th>
                <th className="pb-3">Overstay Breakdown</th>
                <th className="pb-3">Status</th>
                <th className="pb-3 text-right">Details</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-[#1F2937]">
              {filteredSessions.map((s) => (
                <tr key={s.id} className="hover:bg-[#182232]/50 transition-colors">
                  <td className="py-3 font-mono font-bold text-white flex items-center gap-2">
                    <Car className="w-3.5 h-3.5 text-[#14B8A6]" />
                    <span>{s.session_code}</span>
                  </td>
                  <td className="py-3">
                    <div className="font-semibold text-white">{s.customer_name}</div>
                    <div className="text-[10px] text-[#64748B]">{s.customer_email}</div>
                  </td>
                  <td className="py-3 font-mono font-bold text-[#14B8A6]">{s.slot_code}</td>
                  <td className="py-3 font-mono text-white">{s.license_plate}</td>
                  <td className="py-3 text-[11px] text-[#94A3B8]">
                    {s.entry_time ? new Date(s.entry_time).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' }) : 'N/A'}
                  </td>
                  <td className="py-3 text-[11px] text-[#94A3B8]">
                    {s.scheduled_end_time ? new Date(s.scheduled_end_time).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' }) : 'N/A'}
                  </td>
                  <td className="py-3 font-mono font-bold text-white">
                    {s.total_duration_minutes}m
                  </td>
                  <td className="py-3">
                    {s.is_overstay ? (
                      <div>
                        <div className="text-red-400 font-bold text-[11px] flex items-center gap-1">
                          <span>+{s.chargeable_overstay_minutes}m overstay</span>
                        </div>
                        <div className="text-[10px] text-amber-300 font-mono">
                          Fee: ₹{s.overstay_penalty_fee.toFixed(2)}
                        </div>
                      </div>
                    ) : s.is_within_grace ? (
                      <span className="text-amber-400 font-semibold text-[11px]">
                        In Grace Buffer ({s.grace_period_applied_minutes}m)
                      </span>
                    ) : (
                      <span className="text-emerald-400 text-[11px]">Within Schedule</span>
                    )}
                  </td>
                  <td className="py-3">
                    <span
                      className={`px-2.5 py-1 rounded-full text-[10px] font-bold border ${
                        s.status === 'ACTIVE'
                          ? s.is_overstay
                            ? 'bg-red-950/60 border-red-500/30 text-red-300'
                            : 'bg-emerald-950/60 border-emerald-500/30 text-emerald-300'
                          : 'bg-slate-800 border-slate-600 text-slate-300'
                      }`}
                    >
                      {s.status}
                    </span>
                  </td>
                  <td className="py-3 text-right">
                    <button
                      onClick={() => setSelectedSession(s)}
                      className="px-2.5 py-1 rounded-lg text-[10px] font-bold bg-[#182232] border border-[#1F2937] text-white hover:bg-[#14B8A6] transition-colors"
                    >
                      View
                    </button>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </div>

      {/* Session Details Modal */}
      {selectedSession && (
        <div className="fixed inset-0 z-50 flex items-center justify-center p-4 bg-black/80 backdrop-blur-sm animate-fade-in">
          <div className="w-full max-w-lg bg-[#131A26] rounded-3xl border border-[#1F2937] shadow-2xl p-6">
            <div className="flex items-center justify-between pb-4 border-b border-[#1F2937]">
              <div>
                <span className="text-[10px] font-bold uppercase text-[#14B8A6] tracking-wider">
                  Parking Session Audit
                </span>
                <h3 className="text-xl font-bold text-white mt-0.5">
                  {selectedSession.session_code}
                </h3>
              </div>
              <button
                onClick={() => setSelectedSession(null)}
                className="w-8 h-8 rounded-full bg-[#182232] text-[#94A3B8] hover:text-white flex items-center justify-center"
              >
                ✕
              </button>
            </div>

            <div className="my-5 space-y-3 text-xs">
              <div className="p-4 rounded-2xl bg-[#101722] border border-[#1F2937] space-y-2">
                <div className="flex justify-between text-[#94A3B8]">
                  <span>Customer Name:</span>
                  <span className="font-bold text-white">{selectedSession.customer_name}</span>
                </div>
                <div className="flex justify-between text-[#94A3B8]">
                  <span>Customer Email:</span>
                  <span className="font-mono text-white">{selectedSession.customer_email}</span>
                </div>
                <div className="flex justify-between text-[#94A3B8]">
                  <span>Bay & Floor:</span>
                  <span className="font-mono font-bold text-[#14B8A6]">
                    {selectedSession.slot_code} ({selectedSession.floor_code})
                  </span>
                </div>
                <div className="flex justify-between text-[#94A3B8]">
                  <span>Vehicle Plate:</span>
                  <span className="font-mono text-white">{selectedSession.license_plate}</span>
                </div>
                <div className="flex justify-between text-[#94A3B8]">
                  <span>Entry Time:</span>
                  <span className="text-white">{new Date(selectedSession.entry_time).toLocaleString()}</span>
                </div>
                <div className="flex justify-between text-[#94A3B8]">
                  <span>Scheduled Expiry:</span>
                  <span className="text-white">
                    {selectedSession.scheduled_end_time
                      ? new Date(selectedSession.scheduled_end_time).toLocaleString()
                      : 'N/A'}
                  </span>
                </div>
                <div className="flex justify-between text-[#94A3B8]">
                  <span>Current Duration:</span>
                  <span className="font-mono font-bold text-white">{selectedSession.total_duration_minutes} Minutes</span>
                </div>
                <div className="flex justify-between text-[#94A3B8]">
                  <span>Overstay Raw Time:</span>
                  <span className="font-mono text-white">{selectedSession.overstay_raw_minutes} Minutes</span>
                </div>
                <div className="flex justify-between text-[#94A3B8]">
                  <span>Grace Period Buffer Applied:</span>
                  <span className="font-mono text-emerald-400">
                    {selectedSession.grace_period_applied_minutes} Minutes
                  </span>
                </div>
                <div className="flex justify-between text-[#94A3B8]">
                  <span>Chargeable Overstay:</span>
                  <span className="font-mono font-bold text-red-400">
                    {selectedSession.chargeable_overstay_minutes} Minutes
                  </span>
                </div>
                <div className="flex justify-between text-[#94A3B8]">
                  <span>Overstay Penalty Accrual:</span>
                  <span className="font-mono font-bold text-amber-400">
                    ₹{selectedSession.overstay_penalty_fee.toFixed(2)}
                  </span>
                </div>
                <div className="flex justify-between text-[#94A3B8]">
                  <span>Exit Barrier State:</span>
                  <span className="font-bold text-white">
                    {selectedSession.exit_barrier_status || 'SIMULATED_CLOSED'}
                  </span>
                </div>
              </div>

              <div className="p-3 rounded-xl bg-slate-900/60 border border-slate-800 text-[11px] text-[#94A3B8]">
                SOFTWARE SIMULATION ONLY — No physical boom barrier or on-site hardware has been activated.
              </div>
            </div>

            <div className="flex justify-end pt-4 border-t border-[#1F2937]">
              <button
                onClick={() => setSelectedSession(null)}
                className="px-5 py-2.5 rounded-xl text-xs font-bold bg-[#182232] text-white hover:bg-[#1F2937]"
              >
                Close Audit
              </button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
};
