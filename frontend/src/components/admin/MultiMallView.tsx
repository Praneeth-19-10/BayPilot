import React from 'react';
import { AdminMallSummary } from '../../types';
import { Building2, CheckCircle2, AlertTriangle, Layers, Video, Car, ArrowRight } from 'lucide-react';

interface Props {
  malls: AdminMallSummary[];
  selectedMallId: number | null;
  onSelectMall: (mallId: number | null) => void;
}

export const MultiMallView: React.FC<Props> = ({
  malls,
  selectedMallId,
  onSelectMall,
}) => {
  return (
    <div className="space-y-6">
      {/* Header */}
      <div className="p-4 rounded-2xl bg-gradient-to-r from-[#131A26] via-[#182232] to-[#131A26] border border-[#1F2937] flex flex-col sm:flex-row sm:items-center justify-between gap-4">
        <div>
          <div className="flex items-center gap-2">
            <Building2 className="w-4 h-4 text-[#14B8A6]" />
            <span className="text-xs font-bold uppercase tracking-wider text-[#14B8A6]">
              Multi-Facility Enterprise Operations
            </span>
          </div>
          <h2 className="text-xl font-bold text-white mt-1">
            Mall Facility Management & Scoping
          </h2>
          <p className="text-xs text-[#94A3B8] mt-0.5">
            Configure, compare, and supervise individual parking structures across Bangalore & regional hubs
          </p>
        </div>

        <button
          onClick={() => onSelectMall(null)}
          className={`px-4 py-2 rounded-xl text-xs font-bold border transition-all ${
            selectedMallId === null
              ? 'bg-[#14B8A6] text-white border-[#14B8A6] shadow-lg shadow-teal-500/20'
              : 'bg-[#182232] text-[#94A3B8] border-[#1F2937] hover:text-white hover:bg-[#1F2937]'
          }`}
        >
          {selectedMallId === null ? '✓ Scoped to All Facilities' : 'Scope to All Facilities'}
        </button>
      </div>

      {/* Facility Comparison Cards Grid */}
      <div className="grid grid-cols-1 md:grid-cols-2 gap-6">
        {malls.map((mall) => {
          const isSelected = selectedMallId === mall.id;
          return (
            <div
              key={mall.id}
              className={`p-6 rounded-3xl border transition-all ${
                isSelected
                  ? 'bg-[#141F30] border-[#14B8A6] shadow-xl shadow-teal-500/10'
                  : 'bg-[#131A26] border-[#1F2937] hover:border-[#2DD4BF]/40'
              }`}
            >
              <div className="flex items-start justify-between gap-4 mb-4">
                <div>
                  <div className="flex items-center gap-2">
                    <span
                      className={`w-2.5 h-2.5 rounded-full ${
                        mall.status === 'OPERATIONAL' ? 'bg-emerald-400' : 'bg-amber-400'
                      }`}
                    ></span>
                    <span className="text-xs font-bold uppercase text-[#94A3B8] tracking-wider">
                      {mall.city}
                    </span>
                  </div>
                  <h3 className="text-lg font-extrabold text-white mt-1">{mall.name}</h3>
                  <p className="text-xs text-[#94A3B8] mt-0.5">{mall.address}</p>
                </div>

                <span
                  className={`px-3 py-1 rounded-full text-[10px] font-bold border ${
                    mall.status === 'OPERATIONAL'
                      ? 'bg-emerald-950/60 border-emerald-500/30 text-emerald-300'
                      : 'bg-amber-950/60 border-amber-500/30 text-amber-300'
                  }`}
                >
                  {mall.status}
                </span>
              </div>

              {/* Metrics Matrix */}
              <div className="grid grid-cols-3 gap-3 p-4 rounded-2xl bg-[#101722] border border-[#1F2937] mb-5">
                <div>
                  <div className="text-[10px] uppercase font-bold text-[#64748B]">Capacity</div>
                  <div className="text-lg font-bold text-white mt-0.5">{mall.total_capacity} Bays</div>
                  <div className="text-[10px] text-emerald-400">{mall.available_count} Free</div>
                </div>
                <div>
                  <div className="text-[10px] uppercase font-bold text-[#64748B]">Utilization</div>
                  <div className="text-lg font-bold text-[#14B8A6] mt-0.5">
                    {mall.utilization_percentage}%
                  </div>
                  <div className="text-[10px] text-red-400">{mall.occupied_count} Parked</div>
                </div>
                <div>
                  <div className="text-[10px] uppercase font-bold text-[#64748B]">AI Cameras</div>
                  <div className="text-lg font-bold text-emerald-400 mt-0.5">
                    {mall.online_cameras}/{mall.total_cameras}
                  </div>
                  <div className="text-[10px] text-[#94A3B8]">{mall.total_floors} Levels</div>
                </div>
              </div>

              {/* Operational Rules */}
              <div className="space-y-2 text-xs mb-5">
                <div className="flex items-center justify-between text-[#94A3B8]">
                  <span>Base Hourly Rate:</span>
                  <span className="font-bold text-white">₹{mall.base_hourly_rate.toFixed(2)}/hr</span>
                </div>
                <div className="flex items-center justify-between text-[#94A3B8]">
                  <span>Grace Period Buffer:</span>
                  <span className="font-bold text-white">{mall.grace_period_minutes} Minutes</span>
                </div>
                <div className="flex items-center justify-between text-[#94A3B8]">
                  <span>Overstay Penalty Rate:</span>
                  <span className="font-bold text-amber-400">₹{mall.overstay_penalty_rate.toFixed(2)}/hr</span>
                </div>
                <div className="flex items-center justify-between text-[#94A3B8]">
                  <span>Active Live Sessions:</span>
                  <span className="font-bold text-blue-400">{mall.active_sessions} Vehicles</span>
                </div>
              </div>

              {/* Select Button */}
              <button
                onClick={() => onSelectMall(isSelected ? null : mall.id)}
                className={`w-full py-2.5 px-4 rounded-xl text-xs font-bold flex items-center justify-center gap-2 transition-all ${
                  isSelected
                    ? 'bg-emerald-500/20 text-emerald-400 border border-emerald-500/40 hover:bg-emerald-500/30'
                    : 'bg-[#182232] text-white border border-[#1F2937] hover:bg-[#14B8A6] hover:border-[#14B8A6]'
                }`}
              >
                <span>{isSelected ? '✓ Facility Currently Scoped' : 'Scope Dashboard to This Mall'}</span>
                {!isSelected && <ArrowRight className="w-3.5 h-3.5" />}
              </button>
            </div>
          );
        })}
      </div>

      {/* Facility Comparison Summary Table */}
      <div className="bg-[#131A26] rounded-3xl p-6 border border-[#1F2937] shadow-xl">
        <h3 className="font-extrabold text-base text-white mb-1">Facility Side-by-Side Comparison</h3>
        <p className="text-xs text-[#94A3B8] mb-4">
          Comparative occupancy density, sensor health, and rate structure across facilities
        </p>

        <div className="overflow-x-auto">
          <table className="w-full text-left text-xs">
            <thead>
              <tr className="border-b border-[#1F2937] text-[#94A3B8] font-semibold">
                <th className="pb-3">Facility Name</th>
                <th className="pb-3">City</th>
                <th className="pb-3">Floors</th>
                <th className="pb-3">Capacity</th>
                <th className="pb-3">Occupancy</th>
                <th className="pb-3">Base Rate</th>
                <th className="pb-3">Grace Buffer</th>
                <th className="pb-3">Penalty Rate</th>
                <th className="pb-3">Cameras</th>
                <th className="pb-3 text-right">Action</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-[#1F2937]">
              {malls.map((m) => (
                <tr key={m.id} className="hover:bg-[#182232]/50 transition-colors">
                  <td className="py-3 font-bold text-white">{m.name}</td>
                  <td className="py-3 text-[#94A3B8]">{m.city}</td>
                  <td className="py-3 font-mono text-white">{m.total_floors}</td>
                  <td className="py-3 font-mono text-white">{m.total_capacity}</td>
                  <td className="py-3">
                    <span className="font-bold text-[#14B8A6]">{m.utilization_percentage}%</span>
                  </td>
                  <td className="py-3 font-mono text-white">₹{m.base_hourly_rate}</td>
                  <td className="py-3 font-mono text-white">{m.grace_period_minutes}m</td>
                  <td className="py-3 font-mono text-amber-400">₹{m.overstay_penalty_rate}/hr</td>
                  <td className="py-3">
                    <span className="text-emerald-400 font-bold">{m.online_cameras}</span>
                    <span className="text-[#64748B]">/{m.total_cameras}</span>
                  </td>
                  <td className="py-3 text-right">
                    <button
                      onClick={() => onSelectMall(selectedMallId === m.id ? null : m.id)}
                      className="px-2.5 py-1 rounded-lg text-[10px] font-bold bg-[#182232] border border-[#1F2937] text-white hover:bg-[#14B8A6] transition-colors"
                    >
                      {selectedMallId === m.id ? 'Unscope' : 'Select'}
                    </button>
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
