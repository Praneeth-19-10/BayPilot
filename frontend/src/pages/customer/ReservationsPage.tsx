import React, { useState, useEffect } from 'react';
import { Reservation, ParkingSession } from '../../types';
import { api } from '../../services/api';
import { useAuth } from '../../context/AuthContext';
import { QRAccessModal } from '../../components/parking/QRAccessModal';
import {
  QrCode, Clock, MapPin, XCircle,
  Car, Receipt
} from 'lucide-react';

export const ReservationsPage: React.FC = () => {
  const { user } = useAuth();
  const [reservations, setReservations] = useState<Reservation[]>([]);
  const [sessions, setSessions] = useState<ParkingSession[]>([]);
  const [selectedQR, setSelectedQR] = useState<Reservation | null>(null);
  const [activeTab, setActiveTab] = useState<'upcoming' | 'history'>('upcoming');
  const [isLoading, setIsLoading] = useState<boolean>(true);

  const loadData = async () => {
    setIsLoading(true);
    try {
      const [resList, sessList] = await Promise.all([
        api.getMyReservations(),
        api.getMySessions(),
      ]);
      setReservations(resList);
      setSessions(sessList);
    } catch (e) {
      console.error('Error loading reservations:', e);
    } finally {
      setIsLoading(false);
    }
  };

  useEffect(() => {
    if (user) loadData();
  }, [user]);

  const handleCancel = async (id: number) => {
    if (!window.confirm('Are you sure you want to cancel this reservation?')) return;
    try {
      await api.cancelReservation(id);
      loadData();
    } catch (e: any) {
      alert(e.message || 'Error cancelling reservation');
    }
  };

  const upcomingReservations = reservations.filter(
    (r) => r.status === 'CONFIRMED' || r.status === 'CHECKED_IN'
  );

  return (
    <div className="max-w-5xl mx-auto px-4 sm:px-6 lg:px-8 py-8 animate-fade-in text-white">
      <div className="flex flex-col md:flex-row md:items-center justify-between gap-4 mb-8">
        <div>
          <h1 className="text-2xl font-extrabold text-white">My Parking FastPasses & History</h1>
          <p className="text-xs text-[#94A3B8] mt-0.5">
            Manage your digital entrance tickets, barrier scan passes, and receipts
          </p>
        </div>

        {/* Tab Switcher */}
        <div className="flex items-center gap-2 bg-[#131A26] p-1.5 rounded-2xl border border-[#1F2937]">
          <button
            onClick={() => setActiveTab('upcoming')}
            className={`py-2 px-4 rounded-xl text-xs font-bold transition-all ${
              activeTab === 'upcoming'
                ? 'bg-[#14B8A6] text-white shadow-sm'
                : 'text-[#94A3B8] hover:bg-[#182232]'
            }`}
          >
            Active FastPasses ({upcomingReservations.length})
          </button>
          <button
            onClick={() => setActiveTab('history')}
            className={`py-2 px-4 rounded-xl text-xs font-bold transition-all ${
              activeTab === 'history'
                ? 'bg-[#14B8A6] text-white shadow-sm'
                : 'text-[#94A3B8] hover:bg-[#182232]'
            }`}
          >
            Past Sessions ({sessions.length})
          </button>
        </div>
      </div>

      {activeTab === 'upcoming' ? (
        <div className="space-y-4">
          {upcomingReservations.length === 0 ? (
            <div className="p-12 text-center bg-[#131A26] rounded-3xl border border-[#1F2937]">
              <div className="w-16 h-16 rounded-3xl bg-[#0F766E]/20 text-[#14B8A6] flex items-center justify-center mx-auto mb-3">
                <QrCode className="w-8 h-8" />
              </div>
              <h3 className="text-base font-bold text-white">No Active Reservations</h3>
              <p className="text-xs text-[#94A3B8] mt-1 max-w-sm mx-auto">
                You don't have any pending parking bookings. Discover a mall and reserve your bay in advance!
              </p>
            </div>
          ) : (
            upcomingReservations.map((res) => (
              <div
                key={res.id}
                className="bg-[#131A26] rounded-3xl border border-[#1F2937] p-6 shadow-xl hover:border-[#14B8A6]/40 transition-all flex flex-col md:flex-row md:items-center justify-between gap-6"
              >
                <div className="space-y-2">
                  <div className="flex items-center gap-2">
                    <span className="text-[10px] font-bold text-[#14B8A6] bg-[#0F766E]/20 border border-[#14B8A6]/30 px-2.5 py-0.5 rounded-full uppercase">
                      {res.status}
                    </span>
                    <span className="text-xs font-mono text-[#94A3B8]">Ref: {res.reservation_code}</span>
                  </div>

                  <h3 className="text-xl font-extrabold text-white">
                    Bay <span className="text-[#14B8A6]">{res.slot_code}</span> — {res.floor_code} Level
                  </h3>
                  <p className="text-xs text-[#94A3B8] flex items-center gap-1">
                    <MapPin className="w-3.5 h-3.5 text-[#14B8A6]" />
                    <span>{res.mall_name}</span>
                  </p>

                  <div className="flex flex-wrap items-center gap-4 text-xs text-[#94A3B8] pt-1">
                    <div className="flex items-center gap-1">
                      <Clock className="w-3.5 h-3.5 text-[#14B8A6]" />
                      <span>{new Date(res.start_time).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })}</span>
                    </div>
                    {res.vehicle_plate && (
                      <div className="flex items-center gap-1 font-semibold text-white">
                        <Car className="w-3.5 h-3.5 text-[#14B8A6]" />
                        <span>{res.vehicle_plate}</span>
                      </div>
                    )}
                    <span className="font-bold text-emerald-400">₹{res.total_amount.toFixed(2)}</span>
                  </div>
                </div>

                <div className="flex items-center gap-3">
                  <button
                    onClick={() => setSelectedQR(res)}
                    className="py-3 px-5 rounded-xl bg-gradient-to-r from-[#0F766E] to-[#14B8A6] hover:from-[#115E59] hover:to-[#0D9488] text-white font-bold text-xs shadow-md transition-all flex items-center gap-2"
                  >
                    <QrCode className="w-4 h-4" />
                    <span>Open Gate QR Pass</span>
                  </button>

                  {res.status === 'CONFIRMED' && (
                    <button
                      onClick={() => handleCancel(res.id)}
                      className="p-3 rounded-xl border border-[#1F2937] bg-[#182232] text-[#94A3B8] hover:text-red-400 hover:border-red-500/40 transition-colors"
                      title="Cancel Booking"
                    >
                      <XCircle className="w-5 h-5" />
                    </button>
                  )}
                </div>
              </div>
            ))
          )}
        </div>
      ) : (
        /* History Sessions */
        <div className="space-y-4">
          {sessions.length === 0 ? (
            <div className="p-12 text-center bg-[#131A26] rounded-3xl border border-[#1F2937]">
              <Receipt className="w-12 h-12 text-[#64748B] mx-auto mb-3" />
              <h3 className="text-base font-bold text-white">No Parking History Yet</h3>
              <p className="text-xs text-[#94A3B8] mt-1">Completed parking sessions and payment receipts will appear here.</p>
            </div>
          ) : (
            sessions.map((sess) => (
              <div
                key={sess.id}
                className="bg-[#131A26] rounded-2xl border border-[#1F2937] p-5 flex items-center justify-between shadow-xl"
              >
                <div className="space-y-1">
                  <div className="flex items-center gap-2">
                    <span className="font-bold text-sm text-white">Bay {sess.slot_code} ({sess.floor_code})</span>
                    <span className="text-[10px] font-bold text-emerald-400 bg-emerald-950/60 border border-emerald-500/40 px-2 py-0.5 rounded-full">
                      COMPLETED
                    </span>
                  </div>
                  <div className="text-xs text-[#94A3B8]">{sess.mall_name}</div>
                  <div className="text-[11px] text-[#64748B]">
                    Entry: {new Date(sess.entry_time).toLocaleString()} | Duration: {sess.total_duration_minutes} min
                  </div>
                </div>

                <div className="text-right">
                  <div className="text-base font-extrabold text-emerald-400">₹{sess.total_fee.toFixed(2)}</div>
                  <span className="text-[10px] font-bold text-[#64748B] uppercase">Paid via FastPass</span>
                </div>
              </div>
            ))
          )}
        </div>
      )}

      {selectedQR && (
        <QRAccessModal
          reservation={selectedQR}
          onClose={() => setSelectedQR(null)}
          onCheckInSuccess={() => {
            setSelectedQR(null);
            loadData();
          }}
        />
      )}
    </div>
  );
};
