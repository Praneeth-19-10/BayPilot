import React, { useState, useEffect } from 'react';
import { Mall, Reservation, ParkingSession } from '../../types';
import { api } from '../../services/api';
import { useAuth } from '../../context/AuthContext';
import { ActiveSessionWidget } from '../../components/parking/ActiveSessionWidget';
import { QRAccessModal } from '../../components/parking/QRAccessModal';
import {
  Search, ArrowRight, Zap, MapPin, Sparkles, QrCode
} from 'lucide-react';

interface HomePageProps {
  onSelectMall: (mallId: number) => void;
  onExploreMalls: () => void;
}

export const HomePage: React.FC<HomePageProps> = ({ onSelectMall, onExploreMalls }) => {
  const { user } = useAuth();
  const [malls, setMalls] = useState<Mall[]>([]);
  const [activeSession, setActiveSession] = useState<ParkingSession | null>(null);
  const [latestReservation, setLatestReservation] = useState<Reservation | null>(null);
  const [activeQRReservation, setActiveQRReservation] = useState<Reservation | null>(null);
  const [searchQuery, setSearchQuery] = useState<string>('');

  const loadData = async () => {
    try {
      const mallList = await api.getMalls();
      setMalls(mallList);

      if (user) {
        const session = await api.getActiveSession();
        setActiveSession(session);

        const reservations = await api.getMyReservations();
        const activeRes = reservations.find(
          (r) => r.status === 'CONFIRMED' || r.status === 'CHECKED_IN'
        );
        setLatestReservation(activeRes || null);
      }
    } catch (e) {
      console.error('Error loading home data:', e);
    }
  };

  useEffect(() => {
    loadData();
  }, [user]);

  const filteredMalls = malls.filter((m) =>
    m.name.toLowerCase().includes(searchQuery.toLowerCase()) ||
    m.address.toLowerCase().includes(searchQuery.toLowerCase())
  );

  return (
    <div className="max-w-7xl mx-auto px-4 sm:px-6 lg:px-8 py-8 animate-fade-in text-[#F8FAFC]">
      {/* Active Session Widget if currently parked */}
      {activeSession && (
        <ActiveSessionWidget
          session={activeSession}
          onSessionEnded={() => {
            setActiveSession(null);
            loadData();
          }}
        />
      )}

      {/* Hero Welcome Banner */}
      <div className="relative rounded-3xl bg-gradient-to-br from-[#111827] via-[#131A26] to-[#0F766E]/40 text-white p-8 md:p-12 mb-10 overflow-hidden shadow-soft-lg border border-[#1F2937]">
        <div className="relative z-10 max-w-2xl space-y-4">
          <div className="inline-flex items-center gap-2 bg-[#134E4A] border border-[#14B8A6]/40 px-3.5 py-1.5 rounded-full text-xs font-semibold text-[#2DD4BF]">
            <Sparkles className="w-3.5 h-3.5 text-[#10B981]" />
            <span>AI-Powered Mall & Commercial Building Parking</span>
          </div>

          <h1 className="text-3xl md:text-5xl font-extrabold tracking-tight leading-tight text-white">
            Seamless Mall Parking. <br />
            <span className="text-[#2DD4BF]">Guaranteed Space & Zero Waiting.</span>
          </h1>

          <p className="text-sm md:text-base text-[#94A3B8] leading-relaxed">
            Reserve your exact parking bay before arrival. Authorize boom barrier access via encrypted QR ticket, and let AI CCTV cameras automatically verify your vehicle.
          </p>

          {/* Search bar */}
          <div className="pt-2 flex flex-col sm:flex-row gap-3">
            <div className="relative flex-1">
              <Search className="w-5 h-5 absolute left-4 top-3.5 text-[#64748B]" />
              <input
                type="text"
                value={searchQuery}
                onChange={(e) => setSearchQuery(e.target.value)}
                placeholder="Search malls by name or locality (e.g. Nexus, Koramangala)..."
                className="w-full pl-12 pr-4 py-3.5 rounded-2xl bg-[#182232] border border-[#243247] text-[#F8FAFC] placeholder-[#64748B] text-sm font-medium focus:outline-none focus:ring-2 focus:ring-[#14B8A6] shadow-inner"
              />
            </div>
            <button
              onClick={onExploreMalls}
              className="py-3.5 px-6 rounded-2xl bg-[#0F766E] hover:bg-[#14B8A6] text-white font-bold text-sm tracking-wide shadow-md transition-all flex items-center justify-center gap-2 border border-[#14B8A6]/30"
            >
              <span>Explore Facilities</span>
              <ArrowRight className="w-4 h-4" />
            </button>
          </div>
        </div>
      </div>

      {/* Upcoming / Active Reservation Fast Action Card */}
      {latestReservation && latestReservation.status === 'CONFIRMED' && (
        <div className="mb-10 p-6 bg-[#131A26] rounded-3xl border-2 border-[#14B8A6]/60 shadow-soft-md flex flex-col md:flex-row md:items-center justify-between gap-4">
          <div className="flex items-center gap-4">
            <div className="w-14 h-14 rounded-2xl bg-[#134E4A] border border-[#14B8A6]/30 flex items-center justify-center text-[#2DD4BF]">
              <QrCode className="w-7 h-7" />
            </div>
            <div>
              <div className="flex items-center gap-2">
                <span className="text-[10px] font-bold uppercase tracking-wider text-[#2DD4BF] bg-[#134E4A] px-2 py-0.5 rounded-full border border-[#14B8A6]/30">
                  FastPass Ready
                </span>
                <span className="text-xs text-[#94A3B8]">Ref: {latestReservation.reservation_code}</span>
              </div>
              <h4 className="text-lg font-bold text-[#F8FAFC] mt-0.5">
                Bay {latestReservation.slot_code} — {latestReservation.floor_code} Level
              </h4>
              <p className="text-xs text-[#94A3B8]">{latestReservation.mall_name}</p>
            </div>
          </div>

          <div className="flex items-center gap-3">
            <button
              onClick={() => setActiveQRReservation(latestReservation)}
              className="py-3 px-5 rounded-xl bg-[#0F766E] hover:bg-[#14B8A6] text-white font-bold text-xs shadow-md transition-all flex items-center gap-2 border border-[#14B8A6]/40"
            >
              <QrCode className="w-4 h-4" />
              <span>Show Entry QR Pass</span>
            </button>
          </div>
        </div>
      )}

      {/* How ParkSmart Operates 4-Step Flow */}
      <div className="mb-12">
        <div className="text-center max-w-xl mx-auto mb-8">
          <h2 className="text-2xl font-extrabold text-[#F8FAFC]">How ParkSmart Operates</h2>
          <p className="text-xs text-[#94A3B8] mt-1">End-to-end intelligent parking and vehicle recognition</p>
        </div>

        <div className="grid grid-cols-1 md:grid-cols-4 gap-4">
          <div className="p-5 bg-[#131A26] rounded-2xl border border-[#1F2937] shadow-soft-sm">
            <div className="w-10 h-10 rounded-xl bg-[#134E4A] text-[#2DD4BF] font-extrabold flex items-center justify-center mb-3 border border-[#14B8A6]/30">
              1
            </div>
            <h4 className="font-bold text-sm text-[#F8FAFC] mb-1">Discover & Reserve</h4>
            <p className="text-xs text-[#94A3B8] leading-relaxed">
              Select your favorite mall, inspect 2D basement layouts, and pick an optimal available bay.
            </p>
          </div>

          <div className="p-5 bg-[#131A26] rounded-2xl border border-[#1F2937] shadow-soft-sm">
            <div className="w-10 h-10 rounded-xl bg-[#134E4A] text-[#2DD4BF] font-extrabold flex items-center justify-center mb-3 border border-[#14B8A6]/30">
              2
            </div>
            <h4 className="font-bold text-sm text-[#F8FAFC] mb-1">QR Boom Barrier</h4>
            <p className="text-xs text-[#94A3B8] leading-relaxed">
              Arrive at the mall entrance gate. The optical scanner validates your ticket and opens the boom barrier.
            </p>
          </div>

          <div className="p-5 bg-[#131A26] rounded-2xl border border-[#1F2937] shadow-soft-sm">
            <div className="w-10 h-10 rounded-xl bg-[#134E4A] text-[#2DD4BF] font-extrabold flex items-center justify-center mb-3 border border-[#14B8A6]/30">
              3
            </div>
            <h4 className="font-bold text-sm text-[#F8FAFC] mb-1">AI CCTV Detection</h4>
            <p className="text-xs text-[#94A3B8] leading-relaxed">
              Ultralytics YOLO & OpenCV track your vehicle entering the bay polygon and update status via WebSockets.
            </p>
          </div>

          <div className="p-5 bg-[#131A26] rounded-2xl border border-[#1F2937] shadow-soft-sm">
            <div className="w-10 h-10 rounded-xl bg-[#134E4A] text-[#2DD4BF] font-extrabold flex items-center justify-center mb-3 border border-[#14B8A6]/30">
              4
            </div>
            <h4 className="font-bold text-sm text-[#F8FAFC] mb-1">Frictionless Checkout</h4>
            <p className="text-xs text-[#94A3B8] leading-relaxed">
              Exit through the barrier seamlessly. Automatic duration calculation and pre-authorized receipt.
            </p>
          </div>
        </div>
      </div>

      {/* Featured Shopping Malls Section */}
      <div>
        <div className="flex items-center justify-between mb-6">
          <div>
            <h2 className="text-2xl font-extrabold text-[#F8FAFC]">Featured Commercial Centers</h2>
            <p className="text-xs text-[#94A3B8] mt-0.5">Live basement parking spaces ready for reservation</p>
          </div>
          <button
            onClick={onExploreMalls}
            className="text-xs font-bold text-[#2DD4BF] hover:text-[#14B8A6] flex items-center gap-1"
          >
            <span>View All Facilities</span>
            <ArrowRight className="w-4 h-4" />
          </button>
        </div>

        <div className="grid grid-cols-1 md:grid-cols-2 gap-6">
          {filteredMalls.map((mall) => (
            <div
              key={mall.id}
              onClick={() => onSelectMall(mall.id)}
              className="group cursor-pointer bg-[#131A26] rounded-3xl border border-[#1F2937] overflow-hidden shadow-soft-md hover:shadow-soft-lg hover:border-[#14B8A6]/60 transition-all"
            >
              <div className="h-52 relative overflow-hidden bg-slate-900">
                <img
                  src={mall.image_url}
                  alt={mall.name}
                  className="w-full h-full object-cover group-hover:scale-105 transition-transform duration-300 opacity-90"
                />
                <div className="absolute top-4 left-4 bg-[#111827]/90 backdrop-blur-md px-3 py-1.5 rounded-xl shadow-sm text-xs font-bold text-[#2DD4BF] flex items-center gap-1.5 border border-[#14B8A6]/30">
                  <span className="w-2 h-2 rounded-full bg-[#10B981] animate-pulse"></span>
                  <span>{mall.available_count} Bays Available</span>
                </div>
                <div className="absolute bottom-4 right-4 bg-[#0B0F17]/90 text-white px-3 py-1 rounded-xl text-xs font-bold border border-[#1F2937]">
                  ₹{mall.base_hourly_rate.toFixed(0)}/hr
                </div>
              </div>

              <div className="p-6">
                <div className="flex items-start justify-between gap-2">
                  <div>
                    <h3 className="text-lg font-bold text-[#F8FAFC] group-hover:text-[#2DD4BF] transition-colors">
                      {mall.name}
                    </h3>
                    <p className="text-xs text-[#94A3B8] flex items-center gap-1 mt-1">
                      <MapPin className="w-3.5 h-3.5 text-[#14B8A6]" />
                      <span>{mall.address}, {mall.city}</span>
                    </p>
                  </div>
                </div>

                <p className="text-xs text-[#94A3B8] line-clamp-2 mt-3 leading-relaxed">
                  {mall.description}
                </p>

                <div className="mt-4 pt-4 border-t border-[#1F2937] flex items-center justify-between text-xs font-medium">
                  <div className="flex items-center gap-3 text-[#94A3B8]">
                    <span>{mall.total_floors} Basement Levels</span>
                    {mall.ev_charging_available && (
                      <span className="flex items-center gap-1 text-[#2DD4BF]">
                        <Zap className="w-3.5 h-3.5" /> EV Hub
                      </span>
                    )}
                  </div>
                  <span className="text-[#2DD4BF] font-bold group-hover:translate-x-1 transition-transform flex items-center gap-1">
                    <span>Select Bay</span>
                    <ArrowRight className="w-3.5 h-3.5" />
                  </span>
                </div>
              </div>
            </div>
          ))}
        </div>
      </div>

      {/* QR Access Modal */}
      {activeQRReservation && (
        <QRAccessModal
          reservation={activeQRReservation}
          onClose={() => setActiveQRReservation(null)}
          onCheckInSuccess={() => {
            setActiveQRReservation(null);
            loadData();
          }}
        />
      )}
    </div>
  );
};
