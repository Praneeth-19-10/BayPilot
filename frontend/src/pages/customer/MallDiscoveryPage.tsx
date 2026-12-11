import React, { useState, useEffect, useCallback } from 'react';
import { Mall, FloorSummary, ParkingSlot, RecommendationResponse, Reservation } from '../../types';
import { api } from '../../services/api';
import { ParkingMap } from '../../components/parking/ParkingMap';
import { ReservationModal } from '../../components/parking/ReservationModal';
import { QRAccessModal } from '../../components/parking/QRAccessModal';
import { useParkingWebSocket, WSMessage } from '../../hooks/useParkingWebSocket';
import {
  Building2, Layers, Sparkles, Zap, Accessibility,
  ArrowRight, MapPin, RefreshCw
} from 'lucide-react';

interface MallDiscoveryPageProps {
  initialMallId?: number | null;
  onNavigateHome: () => void;
}

export const MallDiscoveryPage: React.FC<MallDiscoveryPageProps> = ({
  initialMallId,
  onNavigateHome,
}) => {
  const [malls, setMalls] = useState<Mall[]>([]);
  const [selectedMallId, setSelectedMallId] = useState<number>(initialMallId || 1);
  const [selectedMall, setSelectedMall] = useState<Mall | null>(null);
  const [floors, setFloors] = useState<FloorSummary[]>([]);
  const [selectedFloorId, setSelectedFloorId] = useState<number | null>(null);
  const [slots, setSlots] = useState<ParkingSlot[]>([]);
  const [selectedSlot, setSelectedSlot] = useState<ParkingSlot | null>(null);
  const [recommendations, setRecommendations] = useState<RecommendationResponse | null>(null);

  // Filters for smart allocation
  const [needEV, setNeedEV] = useState<boolean>(false);
  const [needAccessible, setNeedAccessible] = useState<boolean>(false);

  // Modals
  const [bookingSlot, setBookingSlot] = useState<ParkingSlot | null>(null);
  const [confirmedReservation, setConfirmedReservation] = useState<Reservation | null>(null);

  // Load Malls
  useEffect(() => {
    async function loadMalls() {
      try {
        const list = await api.getMalls();
        setMalls(list);
        if (list.length > 0 && !selectedMallId) {
          setSelectedMallId(list[0].id);
        }
      } catch (e) {
        console.error('Error fetching malls:', e);
      }
    }
    loadMalls();
  }, []);

  // Load Mall details and floors when mall changes
  useEffect(() => {
    if (!selectedMallId) return;
    async function loadMallDetail() {
      try {
        const mallData = await api.getMall(selectedMallId);
        setSelectedMall(mallData);
        if (mallData.floors && mallData.floors.length > 0) {
          setFloors(mallData.floors);
          setSelectedFloorId(mallData.floors[0].id);
        }
      } catch (e) {
        console.error('Error loading mall detail:', e);
      }
    }
    loadMallDetail();
  }, [selectedMallId]);

  // Load Floor slots and Recommendations
  const loadFloorSlotsAndRecommendations = useCallback(async () => {
    if (!selectedFloorId) return;
    try {
      const data = await api.getFloorSlots(selectedFloorId);
      setSlots(data.slots);

      // Fetch AI smart recommendations
      const recs = await api.getRecommendations({
        floor_id: selectedFloorId,
        vehicle_type: 'car',
        need_ev: needEV,
        need_accessible: needAccessible,
      });
      setRecommendations(recs);
    } catch (e) {
      console.error('Error loading floor slots:', e);
    }
  }, [selectedFloorId, needEV, needAccessible]);

  useEffect(() => {
    loadFloorSlotsAndRecommendations();
  }, [loadFloorSlotsAndRecommendations]);

  // Real-time WebSocket updates handler
  const handleWSMessage = useCallback((msg: WSMessage) => {
    const isSlotUpdate =
      msg.event_type === 'PARKING_SLOT_UPDATED' ||
      msg.type === 'PARKING_SLOT_UPDATED' ||
      msg.type === 'SLOT_OCCUPANCY_CHANGED' ||
      msg.type === 'RESERVATION_CREATED' ||
      msg.type === 'RESERVATION_CANCELLED';

    if (isSlotUpdate && (msg.slot_code || msg.slot_id)) {
      setSlots((prev) =>
        prev.map((s) => {
          if (
            (msg.slot_code && s.slot_code === msg.slot_code) ||
            (msg.slot_id && s.id === msg.slot_id)
          ) {
            const nextPhysical = (msg.physical_occupancy_status || msg.physical_status || s.physical_status) as any;
            let nextReserved = s.is_reserved;
            if (msg.reservation_status !== undefined) {
              nextReserved = msg.reservation_status === 'RESERVED';
            } else if (msg.is_reserved !== undefined) {
              nextReserved = msg.is_reserved;
            }
            return {
              ...s,
              physical_status: nextPhysical,
              is_reserved: nextReserved,
            };
          }
          return s;
        })
      );
      // Synchronize floor slot counts and recommendations in background
      loadFloorSlotsAndRecommendations();
    }
  }, [loadFloorSlotsAndRecommendations]);

  useParkingWebSocket(handleWSMessage);

  const selectedFloor = floors.find((f) => f.id === selectedFloorId);
  const bestRec = recommendations?.recommended_slot;

  return (
    <div className="max-w-7xl mx-auto px-4 sm:px-6 lg:px-8 py-8 animate-fade-in text-[#F8FAFC]">
      {/* Mall Selector Header */}
      <div className="bg-[#131A26] rounded-3xl border border-[#1F2937] p-6 mb-8 shadow-soft-sm">
        <div className="flex flex-col md:flex-row md:items-center justify-between gap-4">
          <div className="flex items-center gap-4">
            <div className="w-12 h-12 rounded-2xl bg-[#134E4A] text-[#2DD4BF] flex items-center justify-center font-bold border border-[#14B8A6]/30">
              <Building2 className="w-6 h-6" />
            </div>
            <div>
              <div className="text-xs font-bold uppercase tracking-wider text-[#2DD4BF]">
                Commercial Facility
              </div>
              <h1 className="text-2xl font-extrabold text-[#F8FAFC]">
                {selectedMall?.name || 'Smart Parking Facility'}
              </h1>
              <p className="text-xs text-[#94A3B8] flex items-center gap-1 mt-0.5">
                <MapPin className="w-3.5 h-3.5 text-[#14B8A6]" />
                <span>{selectedMall?.address}, {selectedMall?.city}</span>
              </p>
            </div>
          </div>

          {/* Quick Mall Switcher */}
          <div className="flex items-center gap-2">
            <span className="text-xs font-medium text-[#94A3B8]">Switch Facility:</span>
            <select
              value={selectedMallId}
              onChange={(e) => setSelectedMallId(Number(e.target.value))}
              className="py-2 px-3 rounded-xl border border-[#243247] bg-[#182232] text-xs font-bold text-[#F8FAFC] focus:outline-none focus:ring-2 focus:ring-[#14B8A6]"
            >
              {malls.map((m) => (
                <option key={m.id} value={m.id} className="bg-[#182232] text-white">
                  {m.name} ({m.city})
                </option>
              ))}
            </select>
          </div>
        </div>

        {/* Floor Selection Tabs */}
        <div className="mt-6 pt-6 border-t border-[#1F2937]">
          <div className="flex items-center justify-between mb-3">
            <span className="text-xs font-bold uppercase tracking-wider text-[#94A3B8] flex items-center gap-1.5">
              <Layers className="w-4 h-4 text-[#2DD4BF]" />
              <span>Select Basement Floor</span>
            </span>
            <button
              onClick={loadFloorSlotsAndRecommendations}
              className="text-xs text-[#2DD4BF] font-semibold flex items-center gap-1 hover:underline"
            >
              <RefreshCw className="w-3.5 h-3.5" />
              <span>Refresh Map</span>
            </button>
          </div>

          <div className="grid grid-cols-1 sm:grid-cols-3 gap-3">
            {floors.map((fl) => {
              const isCurrent = fl.id === selectedFloorId;
              return (
                <button
                  key={fl.id}
                  onClick={() => setSelectedFloorId(fl.id)}
                  className={`p-4 rounded-2xl border text-left transition-all ${
                    isCurrent
                      ? 'bg-[#0F766E] text-white border-[#14B8A6] shadow-soft-md'
                      : 'bg-[#182232] text-[#F8FAFC] border-[#243247] hover:bg-[#1E2A3C]'
                  }`}
                >
                  <div className="flex items-center justify-between">
                    <span className="font-extrabold text-base">{fl.name}</span>
                    <span
                      className={`text-[10px] font-bold px-2 py-0.5 rounded-full ${
                        isCurrent ? 'bg-white/20 text-white' : 'bg-[#134E4A] text-[#2DD4BF] border border-[#14B8A6]/30'
                      }`}
                    >
                      {fl.available_slots} Available
                    </span>
                  </div>

                  <div
                    className={`mt-2 flex items-center gap-3 text-[11px] ${
                      isCurrent ? 'text-white/80' : 'text-[#94A3B8]'
                    }`}
                  >
                    <span>Total: {fl.total_slots}</span>
                    <span>Occupied: {fl.occupied_slots}</span>
                    <span>Reserved: {fl.reserved_slots}</span>
                  </div>
                </button>
              );
            })}
          </div>
        </div>
      </div>

      {/* Smart Parking Recommendation Algorithm Card */}
      <div className="bg-[#131A26] rounded-3xl border border-[#1F2937] p-6 mb-8 shadow-soft-sm">
        <div className="flex flex-col lg:flex-row lg:items-center justify-between gap-6">
          <div className="space-y-2 max-w-xl">
            <div className="inline-flex items-center gap-1.5 bg-[#134E4A] border border-[#14B8A6]/40 text-[#2DD4BF] px-3 py-1 rounded-full text-xs font-bold">
              <Sparkles className="w-3.5 h-3.5 text-[#10B981]" />
              <span>AI Weighted Allocation Algorithm</span>
            </div>
            <h3 className="text-xl font-extrabold text-[#F8FAFC]">
              Recommended Bay for You: {bestRec ? bestRec.slot.slot_code : 'Calculating...'}
            </h3>
            {bestRec ? (
              <div className="space-y-1">
                <div className="flex items-center gap-2 text-xs font-semibold text-[#2DD4BF]">
                  <span>Recommendation Score: {bestRec.score}/100</span>
                  <span>•</span>
                  <span>Distance: {bestRec.distance}m to Elevators</span>
                </div>
                <ul className="text-xs text-[#94A3B8] space-y-1 pt-1">
                  {bestRec.reasons.map((r, i) => (
                    <li key={i} className="flex items-center gap-1.5">
                      <span className="w-1.5 h-1.5 rounded-full bg-[#10B981]" />
                      <span>{r}</span>
                    </li>
                  ))}
                </ul>
              </div>
            ) : (
              <p className="text-xs text-[#94A3B8]">
                Select your vehicle requirements below to instantly calculate the optimal spot.
              </p>
            )}
          </div>

          {/* User Requirement Toggles */}
          <div className="flex flex-wrap items-center gap-3 bg-[#182232] p-3 rounded-2xl border border-[#243247]">
            <button
              onClick={() => setNeedEV(!needEV)}
              className={`px-3 py-2 rounded-xl text-xs font-bold flex items-center gap-1.5 transition-all ${
                needEV
                  ? 'bg-[#0F766E] text-white shadow-sm border border-[#14B8A6]'
                  : 'bg-[#131A26] text-[#94A3B8] border border-[#243247] hover:text-white'
              }`}
            >
              <Zap className="w-3.5 h-3.5 text-[#2DD4BF]" />
              <span>Require EV Charging</span>
            </button>

            <button
              onClick={() => setNeedAccessible(!needAccessible)}
              className={`px-3 py-2 rounded-xl text-xs font-bold flex items-center gap-1.5 transition-all ${
                needAccessible
                  ? 'bg-[#0F766E] text-white shadow-sm border border-[#14B8A6]'
                  : 'bg-[#131A26] text-[#94A3B8] border border-[#243247] hover:text-white'
              }`}
            >
              <Accessibility className="w-3.5 h-3.5 text-[#2DD4BF]" />
              <span>Accessible Permit</span>
            </button>

            {bestRec && (
              <button
                onClick={() => setBookingSlot(bestRec.slot)}
                className="px-4 py-2 rounded-xl bg-[#10B981] hover:bg-[#059669] text-white font-bold text-xs tracking-wide shadow-sm flex items-center gap-1.5 transition-all"
              >
                <span>Reserve {bestRec.slot.slot_code}</span>
                <ArrowRight className="w-3.5 h-3.5" />
              </button>
            )}
          </div>
        </div>
      </div>

      {/* Main Interactive Top-Down Parking Map */}
      <div className="mb-8">
        <div className="flex items-center justify-between mb-4">
          <div>
            <h2 className="text-xl font-bold text-[#F8FAFC]">
              Interactive Floor Layout — {selectedFloor?.name}
            </h2>
            <p className="text-xs text-[#94A3B8]">
              Click any green bay to view slot details and reserve. Live occupancy synced via WebSockets.
            </p>
          </div>
        </div>

        <ParkingMap
          slots={slots}
          selectedSlot={selectedSlot}
          recommendedSlotId={bestRec?.slot.id}
          onSelectSlot={(slot) => {
            setSelectedSlot(slot);
            setBookingSlot(slot);
          }}
        />
      </div>

      {/* Selected Slot Booking Modal */}
      {bookingSlot && selectedMall && (
        <ReservationModal
          slot={bookingSlot}
          mall={selectedMall}
          floorCode={selectedFloor?.floor_code || 'B1'}
          onClose={() => setBookingSlot(null)}
          onSuccess={(res) => {
            setBookingSlot(null);
            setConfirmedReservation(res);
            loadFloorSlotsAndRecommendations();
          }}
        />
      )}

      {/* Confirmed QR Code Access Modal */}
      {confirmedReservation && (
        <QRAccessModal
          reservation={confirmedReservation}
          onClose={() => setConfirmedReservation(null)}
          onCheckInSuccess={() => {
            setConfirmedReservation(null);
            onNavigateHome();
          }}
        />
      )}
    </div>
  );
};
