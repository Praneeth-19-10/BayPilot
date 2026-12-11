import React from 'react';
import { ParkingSlot } from '../../types';
import { Zap, Accessibility, Video, ArrowRight } from 'lucide-react';

interface ParkingMapProps {
  slots: ParkingSlot[];
  selectedSlot: ParkingSlot | null;
  recommendedSlotId?: number;
  onSelectSlot: (slot: ParkingSlot) => void;
}

export const ParkingMap: React.FC<ParkingMapProps> = ({
  slots,
  selectedSlot,
  recommendedSlotId,
  onSelectSlot,
}) => {
  const rowA = slots.filter((s) => s.slot_code.includes('-A') || s.y_pos < 180);
  const rowB = slots.filter((s) => s.slot_code.includes('-B') || s.y_pos >= 180);

  const getSlotStatus = (slot: ParkingSlot) => {
    if (slot.physical_status === 'MAINTENANCE') return 'MAINTENANCE';
    if (slot.physical_status === 'OCCUPIED') return 'OCCUPIED';
    if (slot.is_reserved) return 'RESERVED';
    return 'AVAILABLE';
  };

  const getSlotStyle = (slot: ParkingSlot, isSelected: boolean, isRecommended: boolean) => {
    const status = getSlotStatus(slot);
    let baseBg = 'bg-[#064E3B]/40 border-[#10B981] text-emerald-100 hover:border-[#34D399]';
    let badgeColor = 'bg-[#10B981] text-white';

    if (status === 'OCCUPIED') {
      baseBg = 'bg-[#7F1D1D]/40 border-[#EF4444] text-rose-100 cursor-not-allowed opacity-90';
      badgeColor = 'bg-[#EF4444] text-white';
    } else if (status === 'RESERVED') {
      baseBg = 'bg-[#78350F]/40 border-[#F59E0B] text-amber-100 cursor-not-allowed opacity-90';
      badgeColor = 'bg-[#F59E0B] text-white';
    } else if (status === 'MAINTENANCE') {
      baseBg = 'bg-[#1F2937]/50 border-[#4B5563] text-gray-400 cursor-not-allowed opacity-60';
      badgeColor = 'bg-[#6B7280] text-white';
    }

    const ring = isSelected
      ? 'ring-4 ring-[#14B8A6] shadow-glow-teal scale-105 z-20'
      : isRecommended
      ? 'ring-2 ring-[#10B981] animate-pulse z-10'
      : 'hover:shadow-md hover:scale-[1.02]';

    return { baseBg, badgeColor, ring, status };
  };

  return (
    <div className="w-full bg-[#131A26] rounded-3xl border border-[#1F2937] p-6 shadow-soft-md">
      {/* Legend & Camera Header */}
      <div className="flex flex-wrap items-center justify-between gap-4 pb-4 border-b border-[#1F2937] text-xs">
        <div className="flex flex-wrap items-center gap-4">
          <div className="flex items-center gap-1.5">
            <span className="w-3.5 h-3.5 rounded bg-[#10B981] shadow-sm"></span>
            <span className="font-medium text-[#F8FAFC]">Available</span>
          </div>
          <div className="flex items-center gap-1.5">
            <span className="w-3.5 h-3.5 rounded bg-[#EF4444] shadow-sm"></span>
            <span className="font-medium text-[#F8FAFC]">Occupied</span>
          </div>
          <div className="flex items-center gap-1.5">
            <span className="w-3.5 h-3.5 rounded bg-[#F59E0B] shadow-sm"></span>
            <span className="font-medium text-[#F8FAFC]">Reserved</span>
          </div>
          <div className="flex items-center gap-1.5">
            <span className="w-3.5 h-3.5 rounded bg-[#6B7280] shadow-sm"></span>
            <span className="font-medium text-[#94A3B8]">Maintenance</span>
          </div>
        </div>

        <div className="flex items-center gap-4 text-[#94A3B8]">
          <div className="flex items-center gap-1.5">
            <Zap className="w-3.5 h-3.5 text-[#2DD4BF]" />
            <span>EV Fast Charge</span>
          </div>
          <div className="flex items-center gap-1.5">
            <Accessibility className="w-3.5 h-3.5 text-[#2DD4BF]" />
            <span>Accessible Bay</span>
          </div>
          <div className="flex items-center gap-1.5">
            <Video className="w-3.5 h-3.5 text-[#10B981]" />
            <span>AI CCTV Tracked</span>
          </div>
        </div>
      </div>

      {/* Top-Down Parking Map Canvas */}
      <div className="relative mt-6 overflow-x-auto pb-4">
        <div className="min-w-[760px] bg-[#0D131C] rounded-2xl p-6 border border-[#1F2937] shadow-inner">
          {/* Entrance & Camera Header Banner */}
          <div className="flex justify-between items-center mb-5 px-2">
            <div className="flex items-center gap-2 bg-[#0F766E] border border-[#14B8A6]/40 text-white px-3.5 py-1.5 rounded-xl text-xs font-bold tracking-wide">
              <span>MAIN ENTRANCE / BOOM BARRIER</span>
              <ArrowRight className="w-3.5 h-3.5" />
            </div>

            <div className="flex items-center gap-2 bg-[#182232] border border-[#243247] text-[#2DD4BF] px-3.5 py-1.5 rounded-xl text-xs font-semibold">
              <Video className="w-3.5 h-3.5 animate-pulse text-[#10B981]" />
              <span>CCTV CAM-B1-01 & CAM-B1-02 ACTIVE</span>
            </div>

            <div className="flex items-center gap-2 bg-[#1E293B] border border-[#374151] text-white px-3.5 py-1.5 rounded-xl text-xs font-bold">
              <ArrowRight className="w-3.5 h-3.5" />
              <span>RAMP EXIT</span>
            </div>
          </div>

          {/* Row A: North Parking Bays */}
          <div className="mb-2">
            <div className="text-[11px] font-bold text-[#94A3B8] uppercase tracking-wider mb-2 flex items-center justify-between">
              <span>Lane A — Express Bays (Walk to Mall Lifts: 10m - 25m)</span>
              <span className="text-[10px] text-[#2DD4BF] font-semibold">Row 1</span>
            </div>
            <div className="grid grid-cols-5 md:grid-cols-10 gap-2.5">
              {rowA.map((slot) => {
                const isSelected = selectedSlot?.id === slot.id;
                const isRecommended = recommendedSlotId === slot.id;
                const { baseBg, ring, status } = getSlotStyle(slot, isSelected, isRecommended);

                return (
                  <button
                    key={slot.id}
                    onClick={() => onSelectSlot(slot)}
                    disabled={status === 'OCCUPIED' || status === 'MAINTENANCE'}
                    className={`relative flex flex-col justify-between items-center p-2 rounded-xl border-2 transition-all duration-200 h-28 ${baseBg} ${ring}`}
                  >
                    {/* Top Icons */}
                    <div className="w-full flex items-center justify-between text-[10px]">
                      {slot.bay_type === 'ev' && (
                        <span title="EV Charger"><Zap className="w-3.5 h-3.5 text-[#2DD4BF]" /></span>
                      )}
                      {slot.bay_type === 'accessible' && (
                        <span title="Accessible"><Accessibility className="w-3.5 h-3.5 text-[#2DD4BF]" /></span>
                      )}
                      {slot.bay_type === 'compact' && (
                        <span className="text-[9px] font-bold bg-[#1F2937] text-white px-1 rounded">2W</span>
                      )}
                      {isRecommended && (
                        <span className="text-[9px] font-bold bg-[#10B981] text-white px-1 rounded animate-bounce">
                          BEST
                        </span>
                      )}
                    </div>

                    {/* Slot Code & Status */}
                    <div className="flex flex-col items-center">
                      <div className="text-xs font-extrabold text-[#F8FAFC] tracking-tight">{slot.slot_code}</div>
                      <div className="text-[10px] mt-0.5">
                        {status === 'OCCUPIED' ? (
                          <span className="font-semibold text-rose-300">Occupied</span>
                        ) : status === 'RESERVED' ? (
                          <span className="font-semibold text-amber-300">Reserved</span>
                        ) : status === 'MAINTENANCE' ? (
                          <span className="text-gray-400">Offline</span>
                        ) : (
                          <span className="font-medium text-emerald-300">Available</span>
                        )}
                      </div>
                    </div>

                    {/* Distance indicator */}
                    <div className="text-[9px] text-[#94A3B8]">
                      {slot.distance_to_entrance}m
                    </div>
                  </button>
                );
              })}
            </div>
          </div>

          {/* Central Driving Lane */}
          <div className="my-6 relative py-4 bg-[#131A26] rounded-xl border-2 border-dashed border-[#243247] flex items-center justify-around px-8 shadow-inner">
            <div className="flex items-center gap-2 text-xs font-semibold text-[#94A3B8] tracking-widest uppercase">
              <ArrowRight className="w-4 h-4 text-[#2DD4BF]" />
              <span>Central Driving Lane — Max Speed 10 km/h — Priority to Pedestrians</span>
              <ArrowRight className="w-4 h-4 text-[#2DD4BF]" />
            </div>
          </div>

          {/* Row B: South Parking Bays */}
          <div>
            <div className="text-[11px] font-bold text-[#94A3B8] uppercase tracking-wider mb-2 flex items-center justify-between">
              <span>Lane B — South Bays & EV Charging Stations</span>
              <span className="text-[10px] text-[#2DD4BF] font-semibold">Row 2</span>
            </div>
            <div className="grid grid-cols-5 md:grid-cols-10 gap-2.5">
              {rowB.map((slot) => {
                const isSelected = selectedSlot?.id === slot.id;
                const isRecommended = recommendedSlotId === slot.id;
                const { baseBg, ring, status } = getSlotStyle(slot, isSelected, isRecommended);

                return (
                  <button
                    key={slot.id}
                    onClick={() => onSelectSlot(slot)}
                    disabled={status === 'OCCUPIED' || status === 'MAINTENANCE'}
                    className={`relative flex flex-col justify-between items-center p-2 rounded-xl border-2 transition-all duration-200 h-28 ${baseBg} ${ring}`}
                  >
                    <div className="w-full flex items-center justify-between text-[10px]">
                      {slot.bay_type === 'ev' && (
                        <span title="EV Charger"><Zap className="w-3.5 h-3.5 text-[#2DD4BF]" /></span>
                      )}
                      {slot.bay_type === 'accessible' && (
                        <span title="Accessible"><Accessibility className="w-3.5 h-3.5 text-[#2DD4BF]" /></span>
                      )}
                      {isRecommended && (
                        <span className="text-[9px] font-bold bg-[#10B981] text-white px-1 rounded animate-bounce">
                          BEST
                        </span>
                      )}
                    </div>

                    <div className="flex flex-col items-center">
                      <div className="text-xs font-extrabold text-[#F8FAFC] tracking-tight">{slot.slot_code}</div>
                      <div className="text-[10px] mt-0.5">
                        {status === 'OCCUPIED' ? (
                          <span className="font-semibold text-rose-300">Occupied</span>
                        ) : status === 'RESERVED' ? (
                          <span className="font-semibold text-amber-300">Reserved</span>
                        ) : status === 'MAINTENANCE' ? (
                          <span className="text-gray-400">Offline</span>
                        ) : (
                          <span className="font-medium text-emerald-300">Available</span>
                        )}
                      </div>
                    </div>

                    <div className="text-[9px] text-[#94A3B8]">
                      {slot.distance_to_entrance}m
                    </div>
                  </button>
                );
              })}
            </div>
          </div>
        </div>
      </div>
    </div>
  );
};
