import React, { useState } from 'react';
import { AdminUserDetail } from '../../types';
import { Users, Car, ShieldCheck, Search, Filter, Mail, Phone, Calendar } from 'lucide-react';

interface Props {
  users: AdminUserDetail[];
}

export const CustomerVehicleView: React.FC<Props> = ({ users }) => {
  const [searchQuery, setSearchQuery] = useState('');
  const [roleFilter, setRoleFilter] = useState<'ALL' | 'customer' | 'admin'>('ALL');

  const filteredUsers = users.filter((u) => {
    if (roleFilter !== 'ALL' && u.role !== roleFilter) return false;
    if (searchQuery.trim()) {
      const q = searchQuery.toLowerCase();
      return (
        u.full_name.toLowerCase().includes(q) ||
        u.email.toLowerCase().includes(q) ||
        (u.phone && u.phone.includes(q))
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
            <Users className="w-4 h-4 text-[#14B8A6]" />
            <span className="text-xs font-bold uppercase tracking-wider text-[#14B8A6]">
              Customer Directory & Vehicle Fleets
            </span>
          </div>
          <h2 className="text-xl font-bold text-white mt-1">
            Customer, Vehicle & Access Control
          </h2>
          <p className="text-xs text-[#94A3B8] mt-0.5">
            Supervise registered drivers, vehicle profiles, and role-based permissions (RBAC)
          </p>
        </div>

        <div className="px-3 py-1.5 rounded-xl bg-slate-900/60 border border-[#1F2937] text-xs font-mono text-[#94A3B8]">
          Total Accounts: {users.length}
        </div>
      </div>

      {/* Filter Toolbar */}
      <div className="p-4 bg-[#131A26] rounded-2xl border border-[#1F2937] flex flex-col sm:flex-row sm:items-center justify-between gap-4">
        <div className="relative flex-1 max-w-sm">
          <Search className="w-4 h-4 absolute left-3 top-1/2 -translate-y-1/2 text-[#64748B]" />
          <input
            type="text"
            placeholder="Search customer name, email, phone..."
            value={searchQuery}
            onChange={(e) => setSearchQuery(e.target.value)}
            className="w-full bg-[#101722] border border-[#1F2937] rounded-xl pl-9 pr-3 py-2 text-xs text-white placeholder-[#64748B] focus:outline-none focus:border-[#14B8A6]"
          />
        </div>

        <div className="flex items-center gap-1.5 text-xs">
          {(['ALL', 'customer', 'admin'] as const).map((r) => (
            <button
              key={r}
              onClick={() => setRoleFilter(r)}
              className={`px-3 py-1.5 rounded-xl font-bold transition-all text-[11px] ${
                roleFilter === r
                  ? 'bg-[#14B8A6] text-white'
                  : 'bg-[#182232] text-[#94A3B8] border border-[#1F2937] hover:text-white'
              }`}
            >
              {r.toUpperCase()}
            </button>
          ))}
        </div>
      </div>

      {/* Customer Directory Table */}
      <div className="bg-[#131A26] rounded-3xl p-6 border border-[#1F2937] shadow-xl">
        <h3 className="font-extrabold text-base text-white mb-1">Registered User Accounts</h3>
        <p className="text-xs text-[#94A3B8] mb-4">
          Direct profile information with privacy-conscious data presentation
        </p>

        <div className="overflow-x-auto">
          <table className="w-full text-left text-xs">
            <thead>
              <tr className="border-b border-[#1F2937] text-[#94A3B8] font-semibold">
                <th className="pb-3">User ID</th>
                <th className="pb-3">Full Name</th>
                <th className="pb-3">Email Address</th>
                <th className="pb-3">Phone</th>
                <th className="pb-3">Role</th>
                <th className="pb-3">Vehicles</th>
                <th className="pb-3">Bookings</th>
                <th className="pb-3 text-right">Registered</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-[#1F2937]">
              {filteredUsers.map((u) => (
                <tr key={u.id} className="hover:bg-[#182232]/50 transition-colors">
                  <td className="py-3 font-mono font-bold text-white">#{u.id}</td>
                  <td className="py-3 font-semibold text-white">{u.full_name}</td>
                  <td className="py-3 text-[#94A3B8] flex items-center gap-1.5">
                    <Mail className="w-3.5 h-3.5 text-[#64748B]" />
                    <span>{u.email}</span>
                  </td>
                  <td className="py-3 text-[#94A3B8]">{u.phone || 'N/A'}</td>
                  <td className="py-3">
                    <span
                      className={`px-2.5 py-0.5 rounded-full text-[10px] font-bold border ${
                        u.role === 'admin'
                          ? 'bg-purple-950/60 border-purple-500/40 text-purple-300'
                          : 'bg-emerald-950/60 border-emerald-500/30 text-emerald-300'
                      }`}
                    >
                      {u.role.toUpperCase()}
                    </span>
                  </td>
                  <td className="py-3 font-mono text-white">{u.vehicle_count} registered</td>
                  <td className="py-3 font-mono text-white">{u.reservation_count} lifetime</td>
                  <td className="py-3 text-right font-mono text-[#94A3B8]">
                    {u.created_at ? new Date(u.created_at).toLocaleDateString() : 'N/A'}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </div>
    </div>
  );
};
