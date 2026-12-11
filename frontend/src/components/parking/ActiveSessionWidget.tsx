import React, { useState, useEffect } from 'react';
import { ParkingSession } from '../../types';
import { api } from '../../services/api';
import { Clock, CheckCircle, LogOut } from 'lucide-react';

interface ActiveSessionWidgetProps {
  session: ParkingSession;
  onSessionEnded: () => void;
}

export const ActiveSessionWidget: React.FC<ActiveSessionWidgetProps> = ({
  session,
  onSessionEnded,
}) => {
  const [elapsedMinutes, setElapsedMinutes] = useState<number>(1);
  const [isCheckingOut, setIsCheckingOut] = useState<boolean>(false);
  const [checkoutReceipt, setCheckoutReceipt] = useState<{
    duration: number;
    fee: number;
  } | null>(null);

  useEffect(() => {
    const entryDate = new Date(session.entry_time);
    const updateElapsed = () => {
      const now = new Date();
      const diffMin = Math.max(1, Math.round((now.getTime() - entryDate.getTime()) / 60000));
      setElapsedMinutes(diffMin);
    };
    updateElapsed();
    const interval = setInterval(updateElapsed, 15000);
    return () => clearInterval(interval);
  }, [session.entry_time]);

  const handleCheckout = async () => {
    setIsCheckingOut(true);
    try {
      const res = await api.checkOut(session.id);
      setCheckoutReceipt({
        duration: res.duration_minutes,
        fee: res.total_fee,
      });
      setTimeout(() => {
        onSessionEnded();
      }, 3500);
    } catch (e: any) {
      alert(e.message || 'Error checking out');
    } finally {
      setIsCheckingOut(false);
    }
  };

  return (
    <div className="w-full bg-[#131A26] border border-[#0F766E]/40 text-white rounded-3xl p-6 shadow-2xl mb-8 relative overflow-hidden">
      {/* Background ambient glow */}
      <div className="absolute -right-8 -bottom-8 w-44 h-44 bg-[#14B8A6]/10 rounded-full blur-2xl pointer-events-none" />

      <div className="relative z-10 flex flex-col md:flex-row md:items-center justify-between gap-4">
        <div className="space-y-1">
          <div className="flex items-center gap-2">
            <span className="w-2.5 h-2.5 rounded-full bg-emerald-400 animate-ping" />
            <span className="text-xs font-bold uppercase tracking-wider text-emerald-400">
              Active Parking Session
            </span>
            <span className="text-xs bg-[#1F2937] text-[#94A3B8] px-2.5 py-0.5 rounded-full font-mono border border-slate-700">
              {session.session_code}
            </span>
          </div>
          <h3 className="text-2xl font-extrabold text-white">
            Parked at Bay <span className="text-[#14B8A6]">{session.slot_code}</span> ({session.floor_code})
          </h3>
          <p className="text-xs text-[#94A3B8]">{session.mall_name}</p>
        </div>

        <div className="flex flex-wrap items-center gap-4">
          <div className="bg-[#182232] border border-[#1F2937] px-4 py-2.5 rounded-2xl text-center">
            <div className="text-[10px] text-[#94A3B8] uppercase font-semibold">Duration</div>
            <div className="text-lg font-bold flex items-center justify-center gap-1.5 text-white">
              <Clock className="w-4 h-4 text-[#14B8A6]" />
              <span>{elapsedMinutes} min</span>
            </div>
          </div>

          <div className="bg-[#182232] border border-[#1F2937] px-4 py-2.5 rounded-2xl text-center">
            <div className="text-[10px] text-[#94A3B8] uppercase font-semibold">Running Fee</div>
            <div className="text-lg font-bold text-emerald-400">
              ₹{(Math.max(1, Math.ceil(elapsedMinutes / 60)) * 40).toFixed(2)}
            </div>
          </div>

          <button
            onClick={handleCheckout}
            disabled={isCheckingOut || checkoutReceipt !== null}
            className="py-3 px-5 rounded-2xl bg-gradient-to-r from-[#0F766E] to-[#14B8A6] hover:from-[#115E59] hover:to-[#0D9488] text-white font-bold text-xs uppercase tracking-wide shadow-lg transition-all flex items-center gap-2 disabled:opacity-50"
          >
            <LogOut className="w-4 h-4 text-white" />
            <span>{isCheckingOut ? 'Processing Exit...' : 'Check Out & Exit'}</span>
          </button>
        </div>
      </div>

      {/* Checkout Receipt Banner */}
      {checkoutReceipt && (
        <div className="mt-4 p-4 bg-emerald-950/60 border border-emerald-500/40 text-emerald-200 rounded-2xl shadow-lg animate-fade-in flex items-center justify-between">
          <div className="flex items-center gap-3">
            <CheckCircle className="w-6 h-6 text-emerald-400 flex-shrink-0" />
            <div>
              <div className="font-bold text-sm text-emerald-300">Parking Session Closed & Paid</div>
              <div className="text-xs text-emerald-200/80">
                Duration: {checkoutReceipt.duration} min | Total Paid: ₹{checkoutReceipt.fee.toFixed(2)} | Boom barrier authorized to open.
              </div>
            </div>
          </div>
          <span className="text-xs font-bold text-emerald-300 bg-emerald-900/60 border border-emerald-500/40 px-3 py-1 rounded-full">
            PAID
          </span>
        </div>
      )}
    </div>
  );
};
