import React from 'react';
import { AdminGateStatus } from '../../types';
import {
  ShieldAlert, CheckCircle2, XCircle, AlertTriangle,
  QrCode, Activity, Lock, Unlock, Radio
} from 'lucide-react';

interface Props {
  gateStatus: AdminGateStatus | null;
}

export const GateOperationsView: React.FC<Props> = ({ gateStatus }) => {
  const attempts = gateStatus?.recent_attempts || [];

  return (
    <div className="space-y-6">
      {/* Header */}
      <div className="p-4 rounded-2xl bg-gradient-to-r from-[#131A26] via-[#182232] to-[#131A26] border border-[#1F2937] flex flex-col md:flex-row md:items-center justify-between gap-4">
        <div>
          <div className="flex items-center gap-2">
            <Radio className="w-4 h-4 text-[#14B8A6]" />
            <span className="text-xs font-bold uppercase tracking-wider text-[#14B8A6]">
              Perimeter Access & Smart Barrier Control
            </span>
          </div>
          <h2 className="text-xl font-bold text-white mt-1">
            Gate & Entrance Operations Console
          </h2>
          <p className="text-xs text-[#94A3B8] mt-0.5">
            Real-time FastPass QR scans, barrier state telemetry, and anti-duplicate entrance validation
          </p>
        </div>

        <div className="px-3 py-1.5 rounded-xl bg-emerald-950/60 border border-emerald-500/40 text-emerald-300 text-xs font-bold flex items-center gap-2">
          <CheckCircle2 className="w-3.5 h-3.5" />
          <span>Simulation Engine Active</span>
        </div>
      </div>

      {/* Mandatory Notice Banner */}
      <div className="p-4 rounded-2xl bg-amber-950/40 border border-amber-500/40 text-xs flex items-center gap-3">
        <ShieldAlert className="w-5 h-5 text-amber-400 shrink-0" />
        <div className="text-amber-200">
          <span className="font-bold">MANDATORY SYSTEM NOTICE: </span>
          {gateStatus?.disclaimer ||
            'SOFTWARE SIMULATION ONLY — No physical boom barrier or on-site hardware has been activated.'}
        </div>
      </div>

      {/* Gate Telemetry Overview Card */}
      <div className="grid grid-cols-1 md:grid-cols-3 gap-4">
        <div className="p-5 bg-[#131A26] rounded-2xl border border-[#1F2937] shadow-xl">
          <div className="text-[11px] font-bold text-[#94A3B8] uppercase tracking-wider">Active Gate Unit</div>
          <div className="text-xl font-extrabold text-white mt-2">
            {gateStatus?.gate_name || 'Main Vehicle Entrance Gate 01'}
          </div>
          <div className="text-[11px] text-[#14B8A6] font-mono mt-1">
            ID: {gateStatus?.gate_id || 'MAIN_GATE_01'}
          </div>
        </div>

        <div className="p-5 bg-[#131A26] rounded-2xl border border-[#1F2937] shadow-xl">
          <div className="text-[11px] font-bold text-[#94A3B8] uppercase tracking-wider">Kiosk Controller</div>
          <div className="text-xl font-extrabold text-white mt-2">
            {gateStatus?.operator || 'Autonomous FastPass Kiosk Unit'}
          </div>
          <div className="text-[11px] text-emerald-400 font-medium mt-1">
            Validation Protocol: SHA-256 HMAC
          </div>
        </div>

        <div className="p-5 bg-[#131A26] rounded-2xl border border-[#1F2937] shadow-xl">
          <div className="text-[11px] font-bold text-[#94A3B8] uppercase tracking-wider">Barrier Mode</div>
          <div className="text-xl font-extrabold text-amber-400 mt-2">
            SIMULATION
          </div>
          <div className="text-[10px] text-[#94A3B8] mt-1">
            Software-only boom barrier lifecycle
          </div>
        </div>
      </div>

      {/* Access Attempts Stream Table */}
      <div className="bg-[#131A26] rounded-3xl p-6 border border-[#1F2937] shadow-xl">
        <h3 className="font-extrabold text-base text-white mb-1">Recent Entrance Authorization Events</h3>
        <p className="text-xs text-[#94A3B8] mb-4">
          Decisions recorded during FastPass QR scanning and barrier trigger simulation
        </p>

        <div className="overflow-x-auto">
          <table className="w-full text-left text-xs">
            <thead>
              <tr className="border-b border-[#1F2937] text-[#94A3B8] font-semibold">
                <th className="pb-3">Event ID</th>
                <th className="pb-3">Gate Identifier</th>
                <th className="pb-3">Action Type</th>
                <th className="pb-3">Reservation / Token</th>
                <th className="pb-3">Decision</th>
                <th className="pb-3">Details</th>
                <th className="pb-3 text-right">Timestamp</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-[#1F2937]">
              {attempts.map((att) => (
                <tr key={att.id} className="hover:bg-[#182232]/50 transition-colors">
                  <td className="py-3 font-mono text-[#94A3B8]">#{att.id}</td>
                  <td className="py-3 font-mono font-bold text-white">{att.gate_id}</td>
                  <td className="py-3 font-mono text-[#14B8A6]">{att.action}</td>
                  <td className="py-3 font-mono text-white">{att.reservation_code || 'N/A'}</td>
                  <td className="py-3">
                    <span
                      className={`px-2.5 py-1 rounded-full text-[10px] font-bold border flex items-center gap-1 w-fit ${
                        att.authorized
                          ? 'bg-emerald-950/60 border-emerald-500/30 text-emerald-300'
                          : 'bg-red-950/60 border-red-500/30 text-red-300'
                      }`}
                    >
                      {att.authorized ? (
                        <>
                          <CheckCircle2 className="w-3 h-3" />
                          <span>AUTHORIZED</span>
                        </>
                      ) : (
                        <>
                          <XCircle className="w-3 h-3" />
                          <span>REJECTED</span>
                        </>
                      )}
                    </span>
                  </td>
                  <td className="py-3 text-[#94A3B8] max-w-xs truncate">{att.details}</td>
                  <td className="py-3 text-right font-mono text-[#94A3B8]">
                    {att.timestamp ? new Date(att.timestamp).toLocaleTimeString() : 'N/A'}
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
