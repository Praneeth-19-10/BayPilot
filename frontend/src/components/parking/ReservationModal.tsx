import React, { useState } from 'react';
import { ParkingSlot, Mall, Reservation } from '../../types';
import { api } from '../../services/api';
import { X, Car, ShieldCheck, Zap, Accessibility } from 'lucide-react';

interface ReservationModalProps {
  slot: ParkingSlot;
  mall: Mall;
  floorCode: string;
  onClose: () => void;
  onSuccess: (res: Reservation) => void;
}

export const ReservationModal: React.FC<ReservationModalProps> = ({
  slot,
  mall,
  floorCode,
  onClose,
  onSuccess,
}) => {
  const [durationHours, setDurationHours] = useState<number>(2);
  const [licensePlate, setLicensePlate] = useState<string>('KA 03 MH 4921');
  const [isSubmitting, setIsSubmitting] = useState<boolean>(false);
  const [error, setError] = useState<string | null>(null);

  const totalFee = (mall.base_hourly_rate * durationHours).toFixed(2);

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setIsSubmitting(true);
    setError(null);

    try {
      const res = await api.createReservation({
        slot_id: slot.id,
        duration_hours: durationHours,
        license_plate: licensePlate,
      });
      onSuccess(res);
    } catch (err: any) {
      setError(err.message || 'Failed to complete reservation. Please select another slot.');
    } finally {
      setIsSubmitting(false);
    }
  };

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center p-4 bg-black/70 backdrop-blur-md animate-fade-in text-[#F8FAFC]">
      <div className="relative w-full max-w-lg bg-[#131A26] rounded-3xl border border-[#1F2937] shadow-soft-lg overflow-hidden">
        {/* Header */}
        <div className="bg-[#182232] px-6 py-5 border-b border-[#1F2937] flex items-center justify-between">
          <div>
            <div className="flex items-center gap-2">
              <span className="text-xs font-bold text-[#2DD4BF] bg-[#134E4A] px-2.5 py-0.5 rounded-full uppercase tracking-wider border border-[#14B8A6]/30">
                Reserved Allocation
              </span>
              <span className="text-xs text-[#94A3B8] font-medium">{mall.name}</span>
            </div>
            <h2 className="text-xl font-bold text-[#F8FAFC] mt-1">
              Confirm Bay {slot.slot_code} ({floorCode})
            </h2>
          </div>
          <button
            onClick={onClose}
            className="p-2 rounded-full hover:bg-[#1E2A3C] text-[#94A3B8] hover:text-white transition-colors"
          >
            <X className="w-5 h-5" />
          </button>
        </div>

        {/* Content Form */}
        <form onSubmit={handleSubmit} className="p-6 space-y-5">
          {error && (
            <div className="p-3 bg-red-950/60 text-red-300 text-sm rounded-xl border border-red-800">
              {error}
            </div>
          )}

          {/* Bay Features summary */}
          <div className="grid grid-cols-3 gap-3 p-3.5 bg-[#182232] rounded-2xl border border-[#243247] text-xs">
            <div>
              <span className="text-[#94A3B8] block">Bay Type</span>
              <span className="font-bold text-[#F8FAFC] flex items-center gap-1 mt-0.5">
                {slot.bay_type === 'ev' && <Zap className="w-3.5 h-3.5 text-[#2DD4BF]" />}
                {slot.bay_type === 'accessible' && <Accessibility className="w-3.5 h-3.5 text-[#2DD4BF]" />}
                {slot.bay_type.toUpperCase()}
              </span>
            </div>
            <div>
              <span className="text-[#94A3B8] block">Walking Dist</span>
              <span className="font-bold text-[#F8FAFC] block mt-0.5">{slot.distance_to_entrance} meters</span>
            </div>
            <div>
              <span className="text-[#94A3B8] block">Floor</span>
              <span className="font-bold text-[#F8FAFC] block mt-0.5">{floorCode} Level</span>
            </div>
          </div>

          {/* Duration Selector */}
          <div>
            <label className="block text-xs font-bold text-[#94A3B8] uppercase tracking-wider mb-2">
              Select Parking Duration
            </label>
            <div className="grid grid-cols-4 gap-2">
              {[1, 2, 3, 4].map((hours) => (
                <button
                  type="button"
                  key={hours}
                  onClick={() => setDurationHours(hours)}
                  className={`py-2 rounded-xl text-sm font-semibold border transition-all ${
                    durationHours === hours
                      ? 'bg-[#0F766E] text-white border-[#14B8A6] shadow-sm'
                      : 'bg-[#182232] text-[#F8FAFC] border-[#243247] hover:bg-[#1E2A3C]'
                  }`}
                >
                  {hours} {hours === 1 ? 'Hour' : 'Hours'}
                </button>
              ))}
            </div>
          </div>

          {/* Vehicle License Plate */}
          <div>
            <label className="block text-xs font-bold text-[#94A3B8] uppercase tracking-wider mb-2">
              Vehicle Registration Number
            </label>
            <div className="relative">
              <Car className="w-4 h-4 absolute left-3.5 top-3.5 text-[#64748B]" />
              <input
                type="text"
                value={licensePlate}
                onChange={(e) => setLicensePlate(e.target.value.toUpperCase())}
                placeholder="e.g. KA 03 MH 4921"
                required
                className="w-full pl-10 pr-4 py-2.5 rounded-xl border border-[#243247] bg-[#182232] text-[#F8FAFC] font-semibold text-sm focus:outline-none focus:ring-2 focus:ring-[#14B8A6]"
              />
            </div>
          </div>

          {/* Pricing Calculation Breakdown */}
          <div className="p-4 bg-[#182232] rounded-2xl border border-[#243247] space-y-2 text-xs">
            <div className="flex justify-between text-[#94A3B8]">
              <span>Base Rate per Hour</span>
              <span>₹{mall.base_hourly_rate.toFixed(2)}</span>
            </div>
            <div className="flex justify-between text-[#94A3B8]">
              <span>Selected Duration</span>
              <span>{durationHours} Hours</span>
            </div>
            <div className="flex justify-between text-[#94A3B8]">
              <span>Automated Boom Barrier Access</span>
              <span className="text-[#10B981] font-medium">Included (QR FastPass)</span>
            </div>
            <div className="pt-2 border-t border-[#243247] flex justify-between items-center text-sm font-bold text-[#F8FAFC]">
              <span>Total Estimated Fee</span>
              <span className="text-lg text-[#2DD4BF]">₹{totalFee}</span>
            </div>
          </div>

          {/* Actions */}
          <div className="flex gap-3 pt-2">
            <button
              type="button"
              onClick={onClose}
              className="flex-1 py-3 px-4 rounded-xl border border-[#243247] text-[#94A3B8] font-semibold text-sm hover:bg-[#1E2A3C] hover:text-white transition-colors"
            >
              Cancel
            </button>
            <button
              type="submit"
              disabled={isSubmitting}
              className="flex-1 py-3 px-4 rounded-xl bg-[#0F766E] hover:bg-[#14B8A6] text-white font-semibold text-sm shadow-md transition-all flex items-center justify-center gap-2 border border-[#14B8A6]/40"
            >
              {isSubmitting ? (
                <span>Generating QR...</span>
              ) : (
                <>
                  <ShieldCheck className="w-4 h-4" />
                  <span>Reserve & Get QR</span>
                </>
              )}
            </button>
          </div>
        </form>
      </div>
    </div>
  );
};
