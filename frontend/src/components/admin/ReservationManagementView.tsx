import React, { useState } from 'react';
import { AdminReservationDetail } from '../../types';
import {
  Calendar, Search, Filter, QrCode, CheckCircle2,
  Clock, AlertCircle, XCircle, ShieldCheck, Eye
} from 'lucide-react';

interface Props {
  reservations: AdminReservationDetail[];
}

export const ReservationManagementView: React.FC<Props> = ({ reservations }) => {
  const [statusFilter, setStatusFilter] = useState<string>('ALL');
  const [searchQuery, setSearchQuery] = useState<string>('');
  const [selectedRes, setSelectedRes] = useState<AdminReservationDetail | null>(null);

  const filteredReservations = reservations.filter((r) => {
    if (statusFilter !== 'ALL' && r.status !== statusFilter) return false;
    if (searchQuery.trim()) {
      const q = searchQuery.toLowerCase();
      return (
        r.reservation_code.toLowerCase().includes(q) ||
        r.slot_code.toLowerCase().includes(q) ||
        r.customer_name.toLowerCase().includes(q) ||
        r.vehicle_plate.toLowerCase().includes(q)
      );
    }
    return true;
  });

  const getStatusBadge = (status: string) => {
    switch (status) {
      case 'CONFIRMED':
        return 'bg-emerald-950/60 border-emerald-500/30 text-emerald-300';
      case 'CHECKED_IN':
        return 'bg-blue-950/60 border-blue-500/30 text-blue-300';
      case 'COMPLETED':
        return 'bg-purple-950/60 border-purple-500/30 text-purple-300';
      case 'CANCELLED':
        return 'bg-red-950/60 border-red-500/30 text-red-300';
      case 'EXPIRED':
        return 'bg-slate-800 border-slate-600 text-slate-300';
      default:
        return 'bg-amber-950/60 border-amber-500/30 text-amber-300';
    }
  };

  return (
    <div className="space-y-6">
      {/* Header */}
      <div className="p-4 rounded-2xl bg-gradient-to-r from-[#131A26] via-[#182232] to-[#131A26] border border-[#1F2937] flex flex-col md:flex-row md:items-center justify-between gap-4">
        <div>
          <div className="flex items-center gap-2">
            <Calendar className="w-4 h-4 text-[#14B8A6]" />
            <span className="text-xs font-bold uppercase tracking-wider text-[#14B8A6]">
              Customer Bookings & FastPass QR Management
            </span>
          </div>
          <h2 className="text-xl font-bold text-white mt-1">
            Reservation Management Console
          </h2>
          <p className="text-xs text-[#94A3B8] mt-0.5">
            Audit advance reservations, FastPass QR tokens, and entrance validation records
          </p>
        </div>

        <div className="px-3 py-1.5 rounded-xl bg-slate-900/60 border border-[#1F2937] text-xs font-mono text-[#94A3B8]">
          Total Records: {filteredReservations.length}
        </div>
      </div>

      {/* Filter and Search Bar */}
      <div className="p-4 bg-[#131A26] rounded-2xl border border-[#1F2937] flex flex-col sm:flex-row sm:items-center justify-between gap-4">
        <div className="relative flex-1 max-w-sm">
          <Search className="w-4 h-4 absolute left-3 top-1/2 -translate-y-1/2 text-[#64748B]" />
          <input
            type="text"
            placeholder="Search code, plate, bay, or customer..."
            value={searchQuery}
            onChange={(e) => setSearchQuery(e.target.value)}
            className="w-full bg-[#101722] border border-[#1F2937] rounded-xl pl-9 pr-3 py-2 text-xs text-white placeholder-[#64748B] focus:outline-none focus:border-[#14B8A6]"
          />
        </div>

        {/* Status Filter Buttons */}
        <div className="flex items-center gap-1.5 overflow-x-auto text-xs">
          {['ALL', 'CONFIRMED', 'CHECKED_IN', 'COMPLETED', 'CANCELLED', 'EXPIRED'].map((st) => (
            <button
              key={st}
              onClick={() => setStatusFilter(st)}
              className={`px-3 py-1.5 rounded-xl font-bold transition-all text-[11px] ${
                statusFilter === st
                  ? 'bg-[#14B8A6] text-white'
                  : 'bg-[#182232] text-[#94A3B8] border border-[#1F2937] hover:text-white'
              }`}
            >
              {st}
            </button>
          ))}
        </div>
      </div>

      {/* Reservations Table */}
      <div className="bg-[#131A26] rounded-3xl p-6 border border-[#1F2937] shadow-xl">
        <div className="overflow-x-auto">
          <table className="w-full text-left text-xs">
            <thead>
              <tr className="border-b border-[#1F2937] text-[#94A3B8] font-semibold">
                <th className="pb-3">Reservation Code</th>
                <th className="pb-3">Customer</th>
                <th className="pb-3">Bay Code</th>
                <th className="pb-3">Floor / Facility</th>
                <th className="pb-3">Vehicle Plate</th>
                <th className="pb-3">Booked Window</th>
                <th className="pb-3">Amount</th>
                <th className="pb-3">Status</th>
                <th className="pb-3 text-right">Details</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-[#1F2937]">
              {filteredReservations.map((r) => (
                <tr key={r.id} className="hover:bg-[#182232]/50 transition-colors">
                  <td className="py-3 font-mono font-bold text-white flex items-center gap-2">
                    <QrCode className="w-3.5 h-3.5 text-[#14B8A6]" />
                    <span>{r.reservation_code}</span>
                  </td>
                  <td className="py-3">
                    <div className="font-semibold text-white">{r.customer_name}</div>
                    <div className="text-[10px] text-[#64748B]">{r.customer_email}</div>
                  </td>
                  <td className="py-3 font-mono font-bold text-[#14B8A6]">{r.slot_code}</td>
                  <td className="py-3 text-[#94A3B8]">
                    {r.floor_code} • {r.mall_name}
                  </td>
                  <td className="py-3 font-mono text-white">{r.vehicle_plate}</td>
                  <td className="py-3 text-[11px] text-[#94A3B8]">
                    {r.start_time ? new Date(r.start_time).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' }) : 'N/A'} -{' '}
                    {r.end_time ? new Date(r.end_time).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' }) : 'N/A'}
                  </td>
                  <td className="py-3 font-mono font-bold text-white">₹{r.total_amount.toFixed(2)}</td>
                  <td className="py-3">
                    <span className={`px-2.5 py-1 rounded-full text-[10px] font-bold border ${getStatusBadge(r.status)}`}>
                      {r.status}
                    </span>
                  </td>
                  <td className="py-3 text-right">
                    <button
                      onClick={() => setSelectedRes(r)}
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

      {/* Reservation Details Modal */}
      {selectedRes && (
        <div className="fixed inset-0 z-50 flex items-center justify-center p-4 bg-black/80 backdrop-blur-sm animate-fade-in">
          <div className="w-full max-w-lg bg-[#131A26] rounded-3xl border border-[#1F2937] shadow-2xl p-6">
            <div className="flex items-center justify-between pb-4 border-b border-[#1F2937]">
              <div>
                <span className="text-[10px] font-bold uppercase text-[#14B8A6] tracking-wider">
                  Reservation Record Details
                </span>
                <h3 className="text-xl font-bold text-white mt-0.5">
                  {selectedRes.reservation_code}
                </h3>
              </div>
              <button
                onClick={() => setSelectedRes(null)}
                className="w-8 h-8 rounded-full bg-[#182232] text-[#94A3B8] hover:text-white flex items-center justify-center"
              >
                ✕
              </button>
            </div>

            <div className="my-5 space-y-3 text-xs">
              <div className="p-4 rounded-2xl bg-[#101722] border border-[#1F2937] space-y-2">
                <div className="flex justify-between text-[#94A3B8]">
                  <span>Customer Name:</span>
                  <span className="font-bold text-white">{selectedRes.customer_name}</span>
                </div>
                <div className="flex justify-between text-[#94A3B8]">
                  <span>Customer Email:</span>
                  <span className="font-mono text-white">{selectedRes.customer_email}</span>
                </div>
                <div className="flex justify-between text-[#94A3B8]">
                  <span>Assigned Bay:</span>
                  <span className="font-mono font-bold text-[#14B8A6]">{selectedRes.slot_code}</span>
                </div>
                <div className="flex justify-between text-[#94A3B8]">
                  <span>Facility & Floor:</span>
                  <span className="text-white">{selectedRes.floor_code} ({selectedRes.mall_name})</span>
                </div>
                <div className="flex justify-between text-[#94A3B8]">
                  <span>Vehicle Plate:</span>
                  <span className="font-mono text-white">{selectedRes.vehicle_plate}</span>
                </div>
                <div className="flex justify-between text-[#94A3B8]">
                  <span>Scheduled Time:</span>
                  <span className="text-white">
                    {new Date(selectedRes.start_time).toLocaleString()} to {new Date(selectedRes.end_time).toLocaleTimeString()}
                  </span>
                </div>
                <div className="flex justify-between text-[#94A3B8]">
                  <span>Payment Status:</span>
                  <span className="font-bold text-emerald-400">{selectedRes.payment_status}</span>
                </div>
                <div className="flex justify-between text-[#94A3B8]">
                  <span>Total Fee:</span>
                  <span className="font-mono font-bold text-white">₹{selectedRes.total_amount.toFixed(2)}</span>
                </div>
                <div className="flex justify-between text-[#94A3B8]">
                  <span>FastPass Token Preview:</span>
                  <span className="font-mono text-[10px] text-amber-300">{selectedRes.qr_token}</span>
                </div>
              </div>
            </div>

            <div className="flex justify-end pt-4 border-t border-[#1F2937]">
              <button
                onClick={() => setSelectedRes(null)}
                className="px-5 py-2.5 rounded-xl text-xs font-bold bg-[#182232] text-white hover:bg-[#1F2937]"
              >
                Close Record
              </button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
};
