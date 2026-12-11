import React, { useState } from 'react';
import { AdminCameraDetail } from '../../types';
import {
  Video, RefreshCw, AlertTriangle, ShieldCheck,
  CheckCircle2, Activity, Play, Square, Layers, Sparkles
} from 'lucide-react';

interface Props {
  cameras: AdminCameraDetail[];
  onTriggerReaper: (cameraId: number) => Promise<void>;
}

export const CCTVCameraCenterView: React.FC<Props> = ({
  cameras,
  onTriggerReaper,
}) => {
  const [selectedCameraId, setSelectedCameraId] = useState<number>(cameras[0]?.id || 1);
  const [feedUrl, setFeedUrl] = useState<string>('http://127.0.0.1:8000/api/ai/live-feed');
  const [streamError, setStreamError] = useState(false);
  const [reaping, setReaping] = useState(false);
  const [reaperResult, setReaperResult] = useState<string | null>(null);

  const activeCamera = cameras.find((c) => c.id === selectedCameraId) || cameras[0];

  const handleStreamError = () => {
    if (feedUrl.includes(':8000')) {
      setFeedUrl('http://127.0.0.1:8001/video_feed');
    } else {
      setStreamError(true);
    }
  };

  const handleTriggerReaper = async () => {
    if (!activeCamera) return;
    setReaping(true);
    try {
      await onTriggerReaper(activeCamera.id);
      setReaperResult(`Camera heartbeat reaper triggered successfully. Stale camera evaluation executed.`);
      setTimeout(() => setReaperResult(null), 4000);
    } catch (e: any) {
      alert(e.message || 'Failed to trigger camera reaper');
    } finally {
      setReaping(false);
    }
  };

  return (
    <div className="space-y-6">
      {/* Header */}
      <div className="p-4 rounded-2xl bg-gradient-to-r from-[#131A26] via-[#182232] to-[#131A26] border border-[#1F2937] flex flex-col md:flex-row md:items-center justify-between gap-4">
        <div>
          <div className="flex items-center gap-2">
            <Video className="w-4 h-4 text-[#14B8A6]" />
            <span className="text-xs font-bold uppercase tracking-wider text-[#14B8A6]">
              Computer Vision & AI CCTV Infrastructure
            </span>
          </div>
          <h2 className="text-xl font-bold text-white mt-1">
            CCTV & AI Camera Control Centre
          </h2>
          <p className="text-xs text-[#94A3B8] mt-0.5">
            Real-time optical occupancy streams, polygon IoU calibration, and automated heartbeat reaping
          </p>
        </div>

        <div className="flex items-center gap-3">
          <button
            onClick={handleTriggerReaper}
            disabled={reaping}
            className="px-4 py-2 rounded-xl text-xs font-bold bg-[#182232] hover:bg-[#1F2937] text-white border border-[#1F2937] flex items-center gap-2 transition-all disabled:opacity-50"
          >
            <RefreshCw className={`w-3.5 h-3.5 text-[#14B8A6] ${reaping ? 'animate-spin' : ''}`} />
            <span>Trigger Heartbeat Reaper</span>
          </button>
        </div>
      </div>

      {reaperResult && (
        <div className="p-4 bg-emerald-950/60 border border-emerald-500/40 rounded-2xl text-xs font-bold text-emerald-300 flex items-center gap-2 animate-fade-in">
          <CheckCircle2 className="w-4 h-4 text-emerald-400" />
          <span>{reaperResult}</span>
        </div>
      )}

      {/* Main Grid: Live Video Stream & Selected Camera Details */}
      <div className="grid grid-cols-1 lg:grid-cols-3 gap-6">
        {/* Stream Player (2 cols) */}
        <div className="lg:col-span-2 bg-[#131A26] rounded-3xl p-6 border border-[#1F2937] shadow-xl flex flex-col justify-between">
          <div>
            <div className="flex items-center justify-between pb-4 border-b border-[#1F2937] mb-4">
              <div className="flex items-center gap-3">
                <span className="w-2.5 h-2.5 rounded-full bg-red-500 animate-ping"></span>
                <div>
                  <h3 className="font-extrabold text-sm text-white">
                    {activeCamera?.name || 'CCTV Camera'} ({activeCamera?.camera_code})
                  </h3>
                  <span className="text-[11px] text-[#94A3B8]">
                    Floor: {activeCamera?.floor_code || 'B1'} • {activeCamera?.mall_name || 'Nexus Grand Mall'}
                  </span>
                </div>
              </div>

              <div className="flex items-center gap-2">
                <span className="text-[10px] font-bold bg-[#0F766E]/20 border border-[#14B8A6]/30 px-2.5 py-1 rounded-full text-[#2DD4BF]">
                  {activeCamera?.detection_mode || 'OPENCV_FALLBACK'}
                </span>
                <span
                  className={`text-[10px] font-bold px-2.5 py-1 rounded-full border ${
                    activeCamera?.status === 'ONLINE'
                      ? 'bg-emerald-950/60 border-emerald-500/30 text-emerald-300'
                      : 'bg-red-950/60 border-red-500/30 text-red-300'
                  }`}
                >
                  {activeCamera?.status}
                </span>
              </div>
            </div>

            {/* Video Container */}
            <div className="relative rounded-2xl overflow-hidden bg-black aspect-video flex items-center justify-center border border-[#1F2937]">
              {activeCamera?.status === 'ONLINE' && !streamError ? (
                <img
                  src={feedUrl}
                  alt="Live CCTV Stream"
                  onError={handleStreamError}
                  className="w-full h-full object-cover"
                />
              ) : (
                <div className="text-center p-8 space-y-3">
                  <Video className="w-12 h-12 text-[#64748B] mx-auto" />
                  <div className="text-sm font-bold text-white">
                    {activeCamera?.status === 'OFFLINE'
                      ? 'Camera Offline — Vision Feed Interrupted'
                      : 'AI Video Stream Connecting...'}
                  </div>
                  <p className="text-xs text-[#94A3B8] max-w-sm mx-auto">
                    {activeCamera?.status === 'OFFLINE'
                      ? 'The background heartbeat reaper daemon has isolated this camera (>60s inactivity). Sensor state set to UNKNOWN.'
                      : 'Connecting to authoritative port 8000 proxy feed.'}
                  </p>
                  <button
                    onClick={() => {
                      setStreamError(false);
                      setFeedUrl('http://127.0.0.1:8000/api/ai/live-feed');
                    }}
                    className="px-4 py-2 bg-[#182232] border border-[#1F2937] text-xs font-bold text-white rounded-xl hover:bg-[#1F2937]"
                  >
                    Reconnect Stream
                  </button>
                </div>
              )}

              {/* HUD Overlay */}
              <div className="absolute top-3 left-3 bg-black/80 backdrop-blur-md px-3 py-1.5 rounded-lg text-[10px] font-mono text-emerald-400 border border-emerald-500/30 flex items-center gap-2">
                <span className="w-2 h-2 rounded-full bg-emerald-400 animate-pulse"></span>
                <span>FPS: ~15.2 | CONF: {activeCamera?.confidence_threshold ?? 0.65} | HIST: 8 FRAMES</span>
              </div>

              {/* Demo Mode Notice */}
              <div className="absolute bottom-3 right-3 bg-amber-950/85 backdrop-blur-md px-3 py-1.5 rounded-lg text-[10px] font-mono text-amber-300 border border-amber-500/40">
                [DEMO MODE: SYNTHETIC CCTV FOOTAGE]
              </div>
            </div>
          </div>

          <div className="mt-4 pt-3 border-t border-[#1F2937] flex items-center justify-between text-xs text-[#94A3B8]">
            <span>Mapped Bays: {activeCamera?.mapped_slots_count ?? 0} Associated Slots</span>
            <span className="text-amber-400 font-medium">[DEMO MODE: SYNTHETIC CCTV FOOTAGE]</span>
          </div>
        </div>

        {/* Selected Camera Specs & Reaper Status (1 col) */}
        <div className="bg-[#131A26] rounded-3xl p-6 border border-[#1F2937] shadow-xl flex flex-col justify-between">
          <div>
            <h3 className="font-extrabold text-base text-white mb-1">Camera Telemetry</h3>
            <p className="text-xs text-[#94A3B8] mb-4">Heartbeat timestamps & vision pipeline metrics</p>

            <div className="space-y-3 text-xs">
              <div className="p-3 rounded-xl bg-[#101722] border border-[#1F2937]">
                <div className="text-[10px] uppercase font-bold text-[#64748B]">Last Heartbeat</div>
                <div className="text-white font-mono mt-0.5">
                  {activeCamera?.last_heartbeat
                    ? new Date(activeCamera.last_heartbeat).toLocaleTimeString()
                    : 'N/A'}
                </div>
                <div className="text-[11px] text-[#14B8A6] mt-0.5">
                  Age: {activeCamera?.heartbeat_age_seconds ?? 0}s (Threshold: 60s)
                </div>
              </div>

              <div className="p-3 rounded-xl bg-[#101722] border border-[#1F2937]">
                <div className="text-[10px] uppercase font-bold text-[#64748B]">Detection Pipeline</div>
                <div className="text-white font-bold mt-0.5">
                  {activeCamera?.detection_mode || 'OPENCV_FALLBACK'}
                </div>
                <div className="text-[10px] text-[#94A3B8] mt-0.5">
                  Canny Edge + Adaptive Contour IoU
                </div>
              </div>

              <div className="p-3 rounded-xl bg-[#101722] border border-[#1F2937]">
                <div className="text-[10px] uppercase font-bold text-[#64748B]">Reaper State</div>
                <div className="text-emerald-400 font-bold mt-0.5">
                  Daemon Running (15s Poll Interval)
                </div>
                <div className="text-[10px] text-[#94A3B8] mt-0.5">
                  Auto-transitions stale cameras to OFFLINE
                </div>
              </div>

              <div className="p-3 rounded-xl bg-[#101722] border border-[#1F2937]">
                <div className="text-[10px] uppercase font-bold text-[#64748B]">Resolution & Pipeline</div>
                <div className="text-white font-mono mt-0.5">1280x720 @ 15 FPS</div>
                <div className="text-[10px] text-[#94A3B8] mt-0.5">MJPEG Streaming Buffer</div>
              </div>
            </div>
          </div>

          <div className="p-3 mt-4 rounded-xl bg-slate-900/60 border border-slate-800 text-[11px] text-[#94A3B8]">
            Camera heartbeat timeout is set to 60.0 seconds. If heartbeats lapse, unreserved slots transition to UNKNOWN sensor state.
          </div>
        </div>
      </div>

      {/* Camera Inventory Table */}
      <div className="bg-[#131A26] rounded-3xl p-6 border border-[#1F2937] shadow-xl">
        <h3 className="font-extrabold text-base text-white mb-1">CCTV Camera Node Inventory</h3>
        <p className="text-xs text-[#94A3B8] mb-4">
          All registered camera edge units across facilities and floors
        </p>

        <div className="overflow-x-auto">
          <table className="w-full text-left text-xs">
            <thead>
              <tr className="border-b border-[#1F2937] text-[#94A3B8] font-semibold">
                <th className="pb-3">Camera Code</th>
                <th className="pb-3">Name</th>
                <th className="pb-3">Facility</th>
                <th className="pb-3">Floor</th>
                <th className="pb-3">Heartbeat Age</th>
                <th className="pb-3">Detection Mode</th>
                <th className="pb-3">Mapped Bays</th>
                <th className="pb-3">Status</th>
                <th className="pb-3 text-right">Action</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-[#1F2937]">
              {cameras.map((c) => (
                <tr
                  key={c.id}
                  className={`hover:bg-[#182232]/50 transition-colors ${
                    selectedCameraId === c.id ? 'bg-[#182232]/70' : ''
                  }`}
                >
                  <td className="py-3 font-mono font-bold text-white">{c.camera_code}</td>
                  <td className="py-3 text-[#94A3B8]">{c.name}</td>
                  <td className="py-3 text-white">{c.mall_name}</td>
                  <td className="py-3 font-mono text-[#94A3B8]">{c.floor_code}</td>
                  <td className="py-3 font-mono">
                    <span
                      className={
                        c.heartbeat_age_seconds <= 60
                          ? 'text-emerald-400 font-bold'
                          : 'text-red-400 font-bold'
                      }
                    >
                      {c.heartbeat_age_seconds}s
                    </span>
                  </td>
                  <td className="py-3 font-mono text-[#14B8A6]">{c.detection_mode}</td>
                  <td className="py-3 font-mono text-white">{c.mapped_slots_count} Bays</td>
                  <td className="py-3">
                    <span
                      className={`px-2.5 py-1 rounded-full text-[10px] font-bold border ${
                        c.status === 'ONLINE'
                          ? 'bg-emerald-950/60 border-emerald-500/30 text-emerald-300'
                          : 'bg-red-950/60 border-red-500/30 text-red-300'
                      }`}
                    >
                      {c.status}
                    </span>
                  </td>
                  <td className="py-3 text-right">
                    <button
                      onClick={() => setSelectedCameraId(c.id)}
                      className="px-3 py-1 rounded-lg text-[10px] font-bold bg-[#182232] border border-[#1F2937] text-white hover:bg-[#14B8A6] transition-colors"
                    >
                      Inspect Feed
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
