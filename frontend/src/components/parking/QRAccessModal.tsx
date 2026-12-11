import React, { useState } from 'react';
import { QRCodeSVG } from 'qrcode.react';
import { Reservation } from '../../types';
import { api } from '../../services/api';
import { X, CheckCircle2, QrCode, ScanLine, DoorOpen } from 'lucide-react';

interface QRAccessModalProps {
  reservation: Reservation;
  onClose: () => void;
  onCheckInSuccess: () => void;
}

export const QRAccessModal: React.FC<QRAccessModalProps> = ({
  reservation,
  onClose,
  onCheckInSuccess,
}) => {
  const [isScanning, setIsScanning] = useState<boolean>(false);
  const [scanResult, setScanResult] = useState<{
    success: boolean;
    message: string;
    barrierOpen: boolean;
  } | null>(null);

  const handleSimulateGateScan = async () => {
    setIsScanning(true);
    setScanResult(null);

    try {
      const res = await api.checkInWithQR(reservation.qr_token, 'MAIN_ENTRANCE_BARRIER_01');
      setScanResult({
        success: res.success,
        message: res.message,
        barrierOpen: res.barrier_open,
      });
      setTimeout(() => {
        onCheckInSuccess();
      }, 2500);
    } catch (err: any) {
      setScanResult({
        success: false,
        message: err.message || 'Check-in failed. Please verify reservation status.',
        barrierOpen: false,
      });
    } finally {
      setIsScanning(false);
    }
  };

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center p-4 bg-black/70 backdrop-blur-md animate-fade-in">
      <div className="relative w-full max-w-md bg-[#131A26] rounded-3xl border border-[#1F2937] shadow-2xl overflow-hidden text-center text-white">
        {/* Header */}
        <div className="bg-gradient-to-r from-[#0F766E] to-[#14B8A6] text-white p-6 relative">
          <button
            onClick={onClose}
            className="absolute top-4 right-4 p-1.5 rounded-full bg-black/20 hover:bg-black/40 text-white transition-colors"
          >
            <X className="w-5 h-5" />
          </button>
          <div className="w-12 h-12 bg-white/20 rounded-2xl mx-auto flex items-center justify-center mb-2">
            <QrCode className="w-6 h-6 text-white" />
          </div>
          <h3 className="text-lg font-bold">FastPass Digital Parking Ticket</h3>
          <p className="text-xs text-white/80 mt-1">Scan at Entrance Boom Barrier to Enter</p>
        </div>

        {/* QR Code Container */}
        <div className="p-6 space-y-4">
          {/* High-contrast white box for real scanner readability */}
          <div className="bg-white p-5 rounded-2xl border-2 border-dashed border-[#14B8A6] inline-block shadow-lg">
            <QRCodeSVG
              value={reservation.qr_token}
              size={180}
              level="H"
              includeMargin={false}
              fgColor="#0B0F17"
              bgColor="#FFFFFF"
            />
          </div>

          <div>
            <div className="text-xs font-mono font-bold text-[#14B8A6] uppercase tracking-wider">
              Ticket Ref: {reservation.reservation_code}
            </div>
            <div className="mt-2 text-base font-bold text-white">
              Bay {reservation.slot_code} — {reservation.floor_code}
            </div>
            <div className="text-xs text-[#94A3B8]">{reservation.mall_name}</div>
          </div>

          {/* Scan result banner if scanned */}
          {scanResult && (
            <div
              className={`p-4 rounded-2xl border text-xs font-semibold animate-fade-in ${
                scanResult.success
                  ? 'bg-emerald-950/60 border-emerald-500/40 text-emerald-300'
                  : 'bg-red-950/60 border-red-500/40 text-red-300'
              }`}
            >
              <div className="flex items-center justify-center gap-2 mb-1">
                {scanResult.barrierOpen ? (
                  <DoorOpen className="w-5 h-5 text-emerald-400 animate-bounce" />
                ) : (
                  <CheckCircle2 className="w-4 h-4 text-emerald-400" />
                )}
                <span className="font-bold text-sm">
                  {scanResult.barrierOpen ? 'BOOM BARRIER OPENED!' : 'Access Notice'}
                </span>
              </div>
              <p>{scanResult.message}</p>
            </div>
          )}

          {/* Simulated Scanner Action */}
          <div className="pt-2">
            <button
              onClick={handleSimulateGateScan}
              disabled={isScanning || reservation.status === 'CHECKED_IN'}
              className="w-full py-3 px-4 rounded-xl bg-[#14B8A6] hover:bg-[#0D9488] disabled:bg-[#1E293B] disabled:text-[#64748B] text-white font-semibold text-xs tracking-wide shadow-lg transition-all flex items-center justify-center gap-2"
            >
              <ScanLine className={`w-4 h-4 ${isScanning ? 'animate-spin' : ''}`} />
              <span>
                {isScanning
                  ? 'Verifying with Barrier Controller...'
                  : reservation.status === 'CHECKED_IN'
                  ? 'Vehicle Already Checked In'
                  : 'Simulate Arrival & Entrance Gate Scan'}
              </span>
            </button>
            <p className="text-[11px] text-[#64748B] mt-2">
              In real deployment, this QR is presented to the physical optical scanner mounted at the mall boom barrier.
            </p>
          </div>
        </div>
      </div>
    </div>
  );
};
