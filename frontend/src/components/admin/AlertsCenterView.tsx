import React, { useState } from 'react';
import { AdminAlert } from '../../types';
import {
  AlertTriangle, ShieldAlert, CheckCircle2,
  Bell, Check, RefreshCw, AlertCircle
} from 'lucide-react';

interface Props {
  alerts: AdminAlert[];
  onAcknowledgeAlert: (alertId: string) => Promise<void>;
}

export const AlertsCenterView: React.FC<Props> = ({ alerts, onAcknowledgeAlert }) => {
  const [acknowledgedIds, setAcknowledgedIds] = useState<Set<string>>(new Set());
  const [loadingId, setLoadingId] = useState<string | null>(null);

  const handleAck = async (id: string) => {
    setLoadingId(id);
    try {
      await onAcknowledgeAlert(id);
      setAcknowledgedIds((prev) => new Set(prev).add(id));
    } catch (e: any) {
      alert(e.message || 'Failed to acknowledge alert');
    } finally {
      setLoadingId(null);
    }
  };

  const getSeverityStyle = (sev: string) => {
    switch (sev) {
      case 'CRITICAL':
        return 'bg-red-950/40 border-red-500/40 text-red-400';
      case 'WARNING':
        return 'bg-amber-950/40 border-amber-500/40 text-amber-400';
      default:
        return 'bg-blue-950/40 border-blue-500/40 text-blue-400';
    }
  };

  return (
    <div className="space-y-6">
      {/* Header */}
      <div className="p-4 rounded-2xl bg-gradient-to-r from-[#131A26] via-[#182232] to-[#131A26] border border-[#1F2937] flex flex-col md:flex-row md:items-center justify-between gap-4">
        <div>
          <div className="flex items-center gap-2">
            <Bell className="w-4 h-4 text-[#14B8A6]" />
            <span className="text-xs font-bold uppercase tracking-wider text-[#14B8A6]">
              Real-Time Facility Incident Management
            </span>
          </div>
          <h2 className="text-xl font-bold text-white mt-1">
            Operational Alerts & Notification Center
          </h2>
          <p className="text-xs text-[#94A3B8] mt-0.5">
            Active camera disconnects, vehicle overstay violations, and sensor anomaly notices
          </p>
        </div>

        <div className="flex items-center gap-2">
          <span className="px-3 py-1.5 rounded-xl bg-red-950/60 border border-red-500/30 text-xs font-bold text-red-300">
            {alerts.filter((a) => a.severity === 'CRITICAL' && !acknowledgedIds.has(a.id)).length} Critical
          </span>
          <span className="px-3 py-1.5 rounded-xl bg-amber-950/60 border border-amber-500/30 text-xs font-bold text-amber-300">
            {alerts.filter((a) => a.severity === 'WARNING' && !acknowledgedIds.has(a.id)).length} Warnings
          </span>
        </div>
      </div>

      {/* Alerts Grid */}
      <div className="space-y-3">
        {alerts.length === 0 ? (
          <div className="p-12 text-center bg-[#131A26] rounded-3xl border border-[#1F2937]">
            <CheckCircle2 className="w-12 h-12 text-emerald-400 mx-auto mb-3" />
            <h3 className="text-base font-bold text-white">All Systems Operational</h3>
            <p className="text-xs text-[#94A3B8] mt-1">
              No outstanding operational alerts or critical sensor warnings detected.
            </p>
          </div>
        ) : (
          alerts.map((al) => {
            const isAcknowledged = al.status === 'RESOLVED' || acknowledgedIds.has(al.id);
            const severityStyle = getSeverityStyle(al.severity);

            return (
              <div
                key={al.id}
                className={`p-5 rounded-2xl border transition-all flex flex-col sm:flex-row sm:items-center justify-between gap-4 ${
                  isAcknowledged
                    ? 'bg-[#101722]/60 border-[#1F2937] opacity-60'
                    : 'bg-[#131A26] border-[#1F2937] shadow-lg'
                }`}
              >
                <div className="flex items-start gap-4">
                  <div className={`p-2.5 rounded-xl border shrink-0 ${severityStyle}`}>
                    <AlertTriangle className="w-5 h-5" />
                  </div>

                  <div>
                    <div className="flex items-center gap-2">
                      <span className={`px-2 py-0.5 rounded text-[10px] font-bold border ${severityStyle}`}>
                        {al.severity}
                      </span>
                      <span className="text-[11px] font-mono text-[#64748B] uppercase">
                        {al.category}
                      </span>
                      <span className="text-[10px] text-[#64748B]">
                        {new Date(al.timestamp).toLocaleTimeString()}
                      </span>
                    </div>

                    <h4 className="text-sm font-bold text-white mt-1">{al.title}</h4>
                    <p className="text-xs text-[#94A3B8] mt-0.5 max-w-2xl">{al.message}</p>
                  </div>
                </div>

                <div className="flex items-center gap-3 self-end sm:self-center shrink-0">
                  {isAcknowledged ? (
                    <span className="px-3 py-1.5 rounded-xl bg-slate-800 text-[11px] font-bold text-slate-400 flex items-center gap-1.5">
                      <Check className="w-3.5 h-3.5" />
                      <span>Acknowledged</span>
                    </span>
                  ) : (
                    <button
                      onClick={() => handleAck(al.id)}
                      disabled={loadingId === al.id}
                      className="px-4 py-2 rounded-xl text-xs font-bold bg-[#182232] border border-[#1F2937] text-white hover:bg-[#14B8A6] hover:border-[#14B8A6] transition-colors flex items-center gap-1.5"
                    >
                      {loadingId === al.id ? (
                        <RefreshCw className="w-3.5 h-3.5 animate-spin" />
                      ) : (
                        <Check className="w-3.5 h-3.5" />
                      )}
                      <span>Acknowledge</span>
                    </button>
                  )}
                </div>
              </div>
            );
          })
        )}
      </div>
    </div>
  );
};
