import React, { useState } from 'react';
import { AdminAuditLog } from '../../types';
import { ShieldCheck, Search, Filter, Clock, User, Activity } from 'lucide-react';

interface Props {
  logs: AdminAuditLog[];
}

export const AuditTrailView: React.FC<Props> = ({ logs }) => {
  const [searchQuery, setSearchQuery] = useState('');
  const [actionFilter, setActionFilter] = useState('ALL');

  const filteredLogs = logs.filter((l) => {
    if (actionFilter !== 'ALL' && l.action !== actionFilter) return false;
    if (searchQuery.trim()) {
      const q = searchQuery.toLowerCase();
      return (
        l.action.toLowerCase().includes(q) ||
        l.actor.toLowerCase().includes(q) ||
        l.details.toLowerCase().includes(q) ||
        (l.entity_id && l.entity_id.toLowerCase().includes(q))
      );
    }
    return true;
  });

  const uniqueActions = ['ALL', ...Array.from(new Set(logs.map((l) => l.action)))];

  return (
    <div className="space-y-6">
      {/* Header */}
      <div className="p-4 rounded-2xl bg-gradient-to-r from-[#131A26] via-[#182232] to-[#131A26] border border-[#1F2937] flex flex-col md:flex-row md:items-center justify-between gap-4">
        <div>
          <div className="flex items-center gap-2">
            <ShieldCheck className="w-4 h-4 text-[#14B8A6]" />
            <span className="text-xs font-bold uppercase tracking-wider text-[#14B8A6]">
              Immutable System Audit Log
            </span>
          </div>
          <h2 className="text-xl font-bold text-white mt-1">
            Administrative Audit Trail & Security Ledger
          </h2>
          <p className="text-xs text-[#94A3B8] mt-0.5">
            Trace administrative overrides, entrance validations, and autonomous AI state changes
          </p>
        </div>

        <div className="px-3 py-1.5 rounded-xl bg-slate-900/60 border border-[#1F2937] text-xs font-mono text-[#94A3B8]">
          Log Entries: {filteredLogs.length}
        </div>
      </div>

      {/* Filter and Search Bar */}
      <div className="p-4 bg-[#131A26] rounded-2xl border border-[#1F2937] flex flex-col sm:flex-row sm:items-center justify-between gap-4">
        <div className="relative flex-1 max-w-sm">
          <Search className="w-4 h-4 absolute left-3 top-1/2 -translate-y-1/2 text-[#64748B]" />
          <input
            type="text"
            placeholder="Search action, actor, or details..."
            value={searchQuery}
            onChange={(e) => setSearchQuery(e.target.value)}
            className="w-full bg-[#101722] border border-[#1F2937] rounded-xl pl-9 pr-3 py-2 text-xs text-white placeholder-[#64748B] focus:outline-none focus:border-[#14B8A6]"
          />
        </div>

        {/* Action Dropdown / Pills */}
        <div className="flex items-center gap-2">
          <span className="text-xs text-[#64748B]">Action Filter:</span>
          <select
            value={actionFilter}
            onChange={(e) => setActionFilter(e.target.value)}
            className="bg-[#101722] border border-[#1F2937] rounded-xl px-3 py-2 text-xs text-white focus:outline-none focus:border-[#14B8A6]"
          >
            {uniqueActions.map((act) => (
              <option key={act} value={act}>
                {act}
              </option>
            ))}
          </select>
        </div>
      </div>

      {/* Audit Log Table */}
      <div className="bg-[#131A26] rounded-3xl p-6 border border-[#1F2937] shadow-xl">
        <div className="overflow-x-auto">
          <table className="w-full text-left text-xs">
            <thead>
              <tr className="border-b border-[#1F2937] text-[#94A3B8] font-semibold">
                <th className="pb-3">Log ID</th>
                <th className="pb-3">Actor / Origin</th>
                <th className="pb-3">Action</th>
                <th className="pb-3">Entity Type</th>
                <th className="pb-3">Entity ID</th>
                <th className="pb-3">Details</th>
                <th className="pb-3 text-right">Timestamp</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-[#1F2937]">
              {filteredLogs.map((log) => (
                <tr key={log.id} className="hover:bg-[#182232]/50 transition-colors">
                  <td className="py-3 font-mono text-[#64748B]">#{log.id}</td>
                  <td className="py-3">
                    <div className="font-semibold text-white flex items-center gap-1.5">
                      <User className="w-3.5 h-3.5 text-[#14B8A6]" />
                      <span>{log.actor}</span>
                    </div>
                    <span className="text-[10px] text-[#64748B] uppercase">{log.role}</span>
                  </td>
                  <td className="py-3">
                    <span className="px-2 py-0.5 rounded font-mono text-[11px] font-bold bg-[#182232] border border-[#1F2937] text-[#2DD4BF]">
                      {log.action}
                    </span>
                  </td>
                  <td className="py-3 text-[#94A3B8]">{log.entity_type}</td>
                  <td className="py-3 font-mono text-white">{log.entity_id || 'N/A'}</td>
                  <td className="py-3 text-[#94A3B8] max-w-sm truncate">{log.details}</td>
                  <td className="py-3 text-right font-mono text-[#94A3B8]">
                    {log.timestamp ? new Date(log.timestamp).toLocaleString() : 'N/A'}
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
