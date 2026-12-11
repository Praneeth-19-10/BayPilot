import React, { useEffect, useMemo, useRef, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  Activity,
  AlertTriangle,
  Ban,
  CheckCircle2,
  Clock,
  Cpu,
  Film,
  Loader2,
  Pause,
  Play,
  Radio,
  Sparkles,
} from 'lucide-react';
import { adminQueryKeys, MallScope } from '../../services/adminQueryKeys';
import { spaceDiscoveryApi } from '../../services/spaceDiscoveryApi';
import {
  DiscoveryJob,
  OccupancyReplayJob,
  OccupancyReplayStatus,
  OccupancyReplayTimeline,
  OccupancyStateValue,
  SavedDraftLayout,
} from '../../types/spaceDiscovery';
import { reconstructReplayStateAtTime } from '../../utils/polygonGeometry';
import { SpaceDiscoveryCanvas } from './SpaceDiscoveryCanvas';

interface Props {
  job: DiscoveryJob;
  savedDraft: SavedDraftLayout;
  completedJobs?: DiscoveryJob[];
  onSelectJob?: (jobId: string) => void;
  videoBlobUrl: string | null;
  mallScope: MallScope;
  discoveryApi?: typeof spaceDiscoveryApi;
  onSessionExpired?: (err: unknown) => void;
}

const PLAYBACK_SPEEDS = [0.5, 1, 2] as const;

function replayStatusBadge(st: OccupancyReplayStatus): string {
  switch (st) {
    case 'READY':
      return 'bg-emerald-950/60 border-emerald-500/40 text-emerald-300';
    case 'ANALYZING':
    case 'QUEUED':
      return 'bg-cyan-950/60 border-cyan-500/40 text-cyan-300';
    case 'CANCELLED':
      return 'bg-slate-800 border-slate-500/40 text-slate-300';
    case 'FAILED':
      return 'bg-red-950/60 border-red-500/40 text-red-300';
    default:
      return 'bg-[#182232] border-[#1F2937] text-[#94A3B8]';
  }
}

function spaceStateBadge(state: OccupancyStateValue | undefined): string {
  // Strictly: AVAILABLE = green, OCCUPIED = red, UNKNOWN = neutral amber (never green!)
  if (state === 'AVAILABLE') {
    return 'bg-emerald-950/70 border-emerald-500/50 text-emerald-300';
  }
  if (state === 'OCCUPIED') {
    return 'bg-red-950/70 border-red-500/50 text-red-300';
  }
  return 'bg-amber-950/70 border-amber-500/50 text-amber-300';
}

function formatTimeSec(sec: number): string {
  if (!Number.isFinite(sec) || sec < 0) return '00:00.0';
  const mins = Math.floor(sec / 60);
  const rem = sec % 60;
  return `${String(mins).padStart(2, '0')}:${rem.toFixed(1).padStart(4, '0')}`;
}

export const OccupancyPlaybackPanel: React.FC<Props> = ({
  job,
  savedDraft,
  completedJobs,
  onSelectJob,
  videoBlobUrl,
  mallScope,
  discoveryApi = spaceDiscoveryApi,
  onSessionExpired,
}) => {
  const queryClient = useQueryClient();

  const [processingFps, setProcessingFps] = useState<number>(6);
  const [selectedReplayId, setSelectedReplayId] = useState<string | null>(null);
  const [replayErrorMsg, setReplayErrorMsg] = useState<string | null>(null);

  // Playback synchronization state
  const [playbackTime, setPlaybackTime] = useState<number>(0);
  const [isPlaying, setIsPlaying] = useState<boolean>(false);
  const [playbackSpeed, setPlaybackSpeed] = useState<number>(1);
  const [selectedDraftSpaceId, setSelectedDraftSpaceId] = useState<string | null>(null);
  const videoRef = useRef<HTMLVideoElement | null>(null);

  // Reset all replay & playback state immediately when switching jobs or draft revisions
  useEffect(() => {
    setSelectedReplayId(null);
    setReplayErrorMsg(null);
    setPlaybackTime(0);
    setIsPlaying(false);
    setPlaybackSpeed(1);
    setSelectedDraftSpaceId(null);
    if (videoRef.current) {
      try {
        videoRef.current.pause();
        videoRef.current.currentTime = 0;
        videoRef.current.playbackRate = 1;
      } catch {
        // ignore in non-media JSDOM envs
      }
    }
  }, [job.job_id, savedDraft.draft_id]);

  // 1. List replay jobs for this discovery job
  const { data: replaysList = [], error: replaysErr } = useQuery<OccupancyReplayJob[]>({
    queryKey: adminQueryKeys.spaceDiscoveryReplays(mallScope, job.job_id),
    queryFn: ({ signal }) => discoveryApi.listOccupancyReplays(job.job_id, signal),
    staleTime: 3000,
    retry: false,
  });

  useEffect(() => {
    if (replaysErr) onSessionExpired?.(replaysErr);
  }, [replaysErr, onSessionExpired]);

  const effectiveReplayId = useMemo(() => {
    if (selectedReplayId && replaysList.some((r) => r.replay_id === selectedReplayId)) {
      return selectedReplayId;
    }
    return replaysList[0]?.replay_id ?? selectedReplayId;
  }, [selectedReplayId, replaysList]);

  // 2. Poll active replay job while QUEUED or ANALYZING
  const { data: activeReplay = null, error: replayStatusErr } = useQuery<OccupancyReplayJob | null>({
    queryKey: adminQueryKeys.spaceDiscoveryReplay(mallScope, job.job_id, effectiveReplayId),
    queryFn: ({ signal }) => discoveryApi.getOccupancyReplayStatus(job.job_id, effectiveReplayId!, signal),
    enabled: Boolean(effectiveReplayId),
    refetchInterval: (query) => {
      const st = query.state.data?.status;
      return st === 'QUEUED' || st === 'ANALYZING' ? 2000 : false;
    },
    retry: false,
  });

  useEffect(() => {
    if (replayStatusErr) onSessionExpired?.(replayStatusErr);
  }, [replayStatusErr, onSessionExpired]);

  // 3. Load precomputed occupancy timeline once READY
  const { data: timeline = null, isLoading: isTimelineLoading } =
    useQuery<OccupancyReplayTimeline | null>({
      queryKey: adminQueryKeys.spaceDiscoveryReplayTimeline(
        mallScope,
        job.job_id,
        effectiveReplayId
      ),
      queryFn: ({ signal }) =>
        discoveryApi.getOccupancyReplayTimeline(job.job_id, effectiveReplayId!, signal),
      enabled: Boolean(effectiveReplayId && activeReplay?.status === 'READY'),
      staleTime: 60000,
      retry: false,
    });

  // Start replay mutation
  const startReplayMutation = useMutation({
    mutationFn: () =>
      discoveryApi.startOccupancyReplay(job.job_id, {
        processing_fps: processingFps,
      }),
    onSuccess: (created) => {
      setReplayErrorMsg(null);
      setSelectedReplayId(created.replay_id);
      setPlaybackTime(0);
      setIsPlaying(false);
      queryClient.setQueryData(
        adminQueryKeys.spaceDiscoveryReplay(mallScope, job.job_id, created.replay_id),
        created
      );
      queryClient.invalidateQueries({
        queryKey: adminQueryKeys.spaceDiscoveryReplays(mallScope, job.job_id),
      });
    },
    onError: (err: any) => {
      onSessionExpired?.(err);
      setReplayErrorMsg(err?.message || 'Failed to start occupancy replay.');
    },
  });

  // Cancel replay mutation
  const cancelReplayMutation = useMutation({
    mutationFn: (replayId: string) => discoveryApi.cancelOccupancyReplay(job.job_id, replayId),
    onSuccess: (updated) => {
      setIsPlaying(false);
      queryClient.setQueryData(
        adminQueryKeys.spaceDiscoveryReplay(mallScope, job.job_id, updated.replay_id),
        updated
      );
      queryClient.invalidateQueries({
        queryKey: adminQueryKeys.spaceDiscoveryReplays(mallScope, job.job_id),
      });
    },
    onError: (err: any) => {
      onSessionExpired?.(err);
      setReplayErrorMsg(err?.message || 'Could not cancel occupancy replay.');
    },
  });

  // Smooth RAF sync while playing so fast 2x playback tracks frame-accurate timestamps
  useEffect(() => {
    if (!isPlaying) return;
    let rafId = 0;
    const tick = () => {
      const vid = videoRef.current;
      if (vid && !vid.paused) {
        setPlaybackTime(vid.currentTime);
        rafId = window.requestAnimationFrame(tick);
      }
    };
    rafId = window.requestAnimationFrame(tick);
    return () => {
      if (rafId) window.cancelAnimationFrame(rafId);
    };
  }, [isPlaying]);

  const reconstructed = useMemo(
    () => reconstructReplayStateAtTime(timeline, playbackTime),
    [timeline, playbackTime]
  );

  const latestTransition = useMemo(() => {
    const past = reconstructed.transitionsToTime;
    return past.length > 0 ? past[past.length - 1] : null;
  }, [reconstructed.transitionsToTime]);

  const approvedCount = savedDraft.approved_bays.length;

  const seekToTime = (sec: number) => {
    const clamped = Math.max(0, sec);
    setPlaybackTime(clamped);
    if (videoRef.current) {
      try {
        videoRef.current.currentTime = clamped;
      } catch {
        // ignore if video metadata not attached in unit test
      }
    }
  };

  const togglePlayPause = () => {
    const nextPlaying = !isPlaying;
    setIsPlaying(nextPlaying);
    const vid = videoRef.current;
    if (!vid) return;

    if (nextPlaying) {
      try {
        vid.playbackRate = playbackSpeed;
        const playRes = vid.play?.();
        if (playRes && typeof playRes.catch === 'function') {
          playRes.catch(() => {});
        }
      } catch {
        // ignore in synthetic JSDOM envs
      }
    } else {
      try {
        vid.pause?.();
      } catch {
        // ignore
      }
    }
  };

  const handleSpeedChange = (speed: number) => {
    setPlaybackSpeed(speed);
    if (videoRef.current) {
      videoRef.current.playbackRate = speed;
    }
  };

  const maxDuration = timeline?.video.duration_seconds ?? job.video.duration_seconds ?? 0;

  return (
    <section
      data-testid="occupancy-playback-section"
      className="bg-[#131A26] rounded-3xl p-6 border border-[#14B8A6]/40 shadow-2xl space-y-5"
    >
      {/* Header & Strict UPLOADED_VIDEO_REPLAY Distinction */}
      <div className="flex flex-col lg:flex-row lg:items-center justify-between gap-4 pb-4 border-b border-[#1F2937]">
        <div>
          <div className="flex flex-wrap items-center gap-2">
            <Radio className="w-4 h-4 text-[#14B8A6]" />
            <span className="text-xs font-bold uppercase tracking-wider text-[#14B8A6]">
              Occupancy Playback • YOLOv8n + MultiFrameSlotMatcher
            </span>
            <span
              data-testid="replay-source-type-badge"
              className="text-[10px] font-mono font-bold px-2.5 py-0.5 rounded-full bg-amber-950/60 border border-amber-500/40 text-amber-200"
            >
              UPLOADED_VIDEO_REPLAY
            </span>
          </div>
          <h3 className="text-lg font-extrabold text-white mt-1">
            Occupancy Playback — Draft {savedDraft.draft_id}
          </h3>
          <p className="text-xs text-[#94A3B8] mt-0.5">
            Recorded scenario playback synchronized with temporary approved draft bays (<span className="font-mono text-white">{approvedCount}</span> spaces). Never triggers live CCTV streams, production floor updates, reservations, or customer WebSockets.
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-2.5">
          {completedJobs && completedJobs.length > 1 && onSelectJob && (
            <select
              aria-label="Select Reviewed Draft Job"
              value={job.job_id}
              onChange={(e) => onSelectJob(e.target.value)}
              className="px-3 py-2 rounded-xl bg-[#101722] border border-[#1F2937] text-xs text-white font-mono"
            >
              {completedJobs.map((cj) => (
                <option key={cj.job_id} value={cj.job_id}>
                  {cj.video.original_filename} ({cj.job_id})
                </option>
              ))}
            </select>
          )}

          <select
            aria-label="Offline Processing Rate"
            data-testid="replay-fps-select"
            value={processingFps}
            onChange={(e) => setProcessingFps(Number(e.target.value))}
            className="px-3 py-2 rounded-xl bg-[#101722] border border-[#1F2937] text-xs text-white"
          >
            <option value={2}>Analyze @ 2 FPS</option>
            <option value={4}>Analyze @ 4 FPS</option>
            <option value={6}>Analyze @ 6 FPS (Default)</option>
            <option value={10}>Analyze @ 10 FPS</option>
          </select>

          <button
            type="button"
            data-testid="start-occupancy-replay-btn"
            disabled={
              approvedCount === 0 ||
              startReplayMutation.isPending ||
              activeReplay?.status === 'QUEUED' ||
              activeReplay?.status === 'ANALYZING'
            }
            onClick={() => startReplayMutation.mutate()}
            className="px-4 py-2 rounded-xl bg-[#14B8A6] hover:bg-[#0D9488] disabled:opacity-45 text-xs font-bold text-white flex items-center gap-2 shadow-lg shadow-teal-500/20"
          >
            {startReplayMutation.isPending ||
            activeReplay?.status === 'QUEUED' ||
            activeReplay?.status === 'ANALYZING' ? (
              <Loader2 className="w-4 h-4 animate-spin" />
            ) : (
              <Sparkles className="w-4 h-4" />
            )}
            <span>Run YOLOv8n Occupancy Analysis</span>
          </button>

          {activeReplay &&
            (activeReplay.status === 'QUEUED' || activeReplay.status === 'ANALYZING') && (
              <button
                type="button"
                data-testid="cancel-replay-btn"
                disabled={cancelReplayMutation.isPending}
                onClick={() => cancelReplayMutation.mutate(activeReplay.replay_id)}
                className="px-3 py-2 rounded-xl bg-red-950/60 hover:bg-red-900/60 border border-red-500/40 text-xs font-bold text-red-200 flex items-center gap-1.5"
              >
                <Ban className="w-3.5 h-3.5" />
                <span>Cancel Replay</span>
              </button>
            )}
        </div>
      </div>

      {replayErrorMsg && (
        <div
          role="alert"
          data-testid="replay-error-banner"
          className="p-3 rounded-xl bg-red-950/60 border border-red-500/40 text-xs text-red-200 flex items-center gap-2"
        >
          <AlertTriangle className="w-4 h-4 text-red-400 shrink-0" />
          <span>{replayErrorMsg}</span>
        </div>
      )}

      {/* Replay Job Progress & Lifecycle Bar */}
      {activeReplay && (
        <div
          data-testid="replay-status-card"
          className="p-4 rounded-2xl bg-[#101722] border border-[#1F2937] space-y-2.5"
        >
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div className="flex items-center gap-2 text-xs">
              <span className="font-mono text-[#94A3B8]">{activeReplay.replay_id}</span>
              <span className="text-white font-semibold">{activeReplay.stage_label}</span>
            </div>
            <div className="flex items-center gap-2">
              {replaysList.length > 1 && (
                <select
                  aria-label="Replay Run Selector"
                  value={activeReplay.replay_id}
                  onChange={(e) => setSelectedReplayId(e.target.value)}
                  className="px-2 py-1 rounded-lg bg-[#131A26] border border-[#1F2937] text-[10px] font-mono text-white"
                >
                  {replaysList.map((r) => (
                    <option key={r.replay_id} value={r.replay_id}>
                      {r.replay_id} ({r.status} @ {r.processing_fps} FPS)
                    </option>
                  ))}
                </select>
              )}
              <span
                data-testid="replay-status-badge"
                className={`text-[10px] font-mono font-bold px-2.5 py-0.5 rounded-full border ${replayStatusBadge(
                  activeReplay.status
                )}`}
              >
                {activeReplay.status}
              </span>
            </div>
          </div>

          {(activeReplay.status === 'QUEUED' || activeReplay.status === 'ANALYZING') && (
            <div className="space-y-1">
              <div className="flex justify-between text-[11px] font-mono text-[#94A3B8]">
                <span>
                  Processed {activeReplay.frames_processed} / {activeReplay.total_sampled_frames || '?'} frames
                </span>
                <span>{activeReplay.progress_pct}%</span>
              </div>
              <div className="w-full h-2 rounded-full bg-[#131A26] overflow-hidden border border-[#1F2937]">
                <div
                  className="h-full bg-[#14B8A6] transition-all duration-200"
                  style={{ width: `${activeReplay.progress_pct}%` }}
                />
              </div>
            </div>
          )}

          {activeReplay.error_message && (
            <div
              data-testid="replay-failure-message"
              className="p-2.5 rounded-xl bg-red-950/60 border border-red-500/40 text-xs text-red-200"
            >
              {activeReplay.error_message}
            </div>
          )}
        </div>
      )}

      {isTimelineLoading && (
        <div className="py-8 text-center text-xs text-[#94A3B8]">
          Loading synchronized occupancy timeline...
        </div>
      )}

      {/* Main Synchronized Video + Occupancy Overlay Workspace */}
      {timeline && activeReplay?.status === 'READY' && (
        <div className="space-y-5" data-testid="occupancy-sync-workspace">
          {/* Dynamic Counters calculated strictly from current playback timestamp */}
          <div className="grid grid-cols-2 sm:grid-cols-4 gap-3">
            <div className="p-3.5 rounded-2xl bg-[#101722] border border-[#1F2937]">
              <div className="text-[10px] font-bold uppercase text-[#94A3B8]">
                Approved Draft Spaces
              </div>
              <div
                data-testid="replay-count-total"
                className="text-xl font-black text-white mt-0.5"
              >
                {reconstructed.summaryCounts.total_approved}
              </div>
            </div>
            <div className="p-3.5 rounded-2xl bg-[#101722] border border-emerald-500/30">
              <div className="text-[10px] font-bold uppercase text-emerald-300">Available</div>
              <div
                data-testid="replay-count-available"
                className="text-xl font-black text-emerald-400 mt-0.5"
              >
                {reconstructed.summaryCounts.available}
              </div>
            </div>
            <div className="p-3.5 rounded-2xl bg-[#101722] border border-red-500/30">
              <div className="text-[10px] font-bold uppercase text-red-300">Occupied</div>
              <div
                data-testid="replay-count-occupied"
                className="text-xl font-black text-red-400 mt-0.5"
              >
                {reconstructed.summaryCounts.occupied}
              </div>
            </div>
            <div className="p-3.5 rounded-2xl bg-[#101722] border border-amber-500/30">
              <div className="text-[10px] font-bold uppercase text-amber-300">Unknown</div>
              <div
                data-testid="replay-count-unknown"
                className="text-xl font-black text-amber-400 mt-0.5"
              >
                {reconstructed.summaryCounts.unknown}
              </div>
            </div>
          </div>

          {latestTransition && (
            <div
              data-testid="latest-transition-toast"
              className="px-4 py-2.5 rounded-2xl bg-[#182232] border border-[#14B8A6]/40 text-xs flex items-center justify-between gap-2"
            >
              <div className="flex items-center gap-2">
                <CheckCircle2 className="w-4 h-4 text-[#14B8A6] shrink-0" />
                <span>
                  Latest Transition: <strong className="font-mono text-white">{latestTransition.draft_space_id}</strong>{' '}
                  <span className="text-[#94A3B8]">{latestTransition.previous_state}</span> →{' '}
                  <strong className="text-white">{latestTransition.new_state}</strong> @{' '}
                  <span className="font-mono">{latestTransition.timestamp_seconds.toFixed(2)}s</span>
                </span>
              </div>
              <span className="text-[10px] font-mono text-[#94A3B8]">
                Frame #{reconstructed.frameIndex}
              </span>
            </div>
          )}

          <div className="grid grid-cols-1 xl:grid-cols-3 gap-6">
            {/* Synchronized Video + Polygon Overlay + Transport Bar */}
            <div className="xl:col-span-2 space-y-3">
              <SpaceDiscoveryCanvas
                imageUrl={null}
                mediaElement={
                  <video
                    ref={videoRef}
                    data-testid="occupancy-playback-video"
                    src={videoBlobUrl || undefined}
                    playsInline
                    onTimeUpdate={(e) => setPlaybackTime(e.currentTarget.currentTime)}
                    onSeeked={(e) => setPlaybackTime(e.currentTarget.currentTime)}
                    onPlay={() => setIsPlaying(true)}
                    onPause={() => setIsPlaying(false)}
                    onEnded={() => setIsPlaying(false)}
                    className="block h-full w-full object-fill bg-black"
                  />
                }
                frameWidth={timeline.video.width}
                frameHeight={timeline.video.height}
                candidates={[]}
                localDecisions={{}}
                selectedCandidateId={null}
                isEditingVertices={false}
                onSelectCandidate={() => {}}
                onChangeVertices={() => {}}
                occupancyOverlay={{
                  spaces: timeline.approved_spaces,
                  states: reconstructed.states,
                  selectedDraftSpaceId,
                  onSelectDraftSpace: (id) => setSelectedDraftSpaceId(id),
                }}
              />

              {/* Video Transport & Playback Speed Controls */}
              <div className="p-4 rounded-2xl bg-[#101722] border border-[#1F2937] space-y-3">
                <div className="flex flex-wrap items-center justify-between gap-3">
                  <div className="flex items-center gap-2">
                    <button
                      type="button"
                      data-testid="replay-play-pause-btn"
                      onClick={togglePlayPause}
                      className="px-3.5 py-2 rounded-xl bg-[#14B8A6] hover:bg-[#0D9488] text-xs font-bold text-white flex items-center gap-1.5"
                    >
                      {isPlaying ? <Pause className="w-3.5 h-3.5" /> : <Play className="w-3.5 h-3.5" />}
                      <span>{isPlaying ? 'Pause' : 'Play'}</span>
                    </button>

                    <span
                      data-testid="replay-current-time-readout"
                      className="text-xs font-mono text-white px-2.5 py-1.5 rounded-lg bg-[#131A26] border border-[#1F2937]"
                    >
                      {formatTimeSec(playbackTime)} / {formatTimeSec(maxDuration)}
                    </span>
                  </div>

                  {/* Playback Speed Selector: 0.5x, 1x, 2x */}
                  <div className="flex items-center gap-1.5">
                    <span className="text-[10px] font-mono text-[#94A3B8] mr-1">Speed:</span>
                    {PLAYBACK_SPEEDS.map((spd) => (
                      <button
                        key={spd}
                        type="button"
                        data-testid={`speed-btn-${spd}x`}
                        onClick={() => handleSpeedChange(spd)}
                        className={`px-2.5 py-1 rounded-lg text-xs font-mono font-bold ${
                          playbackSpeed === spd
                            ? 'bg-[#14B8A6] text-white'
                            : 'bg-[#131A26] border border-[#1F2937] text-[#94A3B8] hover:text-white'
                        }`}
                      >
                        {spd}x
                      </button>
                    ))}
                  </div>
                </div>

                {/* Deterministic Seek Slider */}
                <input
                  type="range"
                  aria-label="Video playback seek timeline"
                  data-testid="replay-seek-slider"
                  min={0}
                  max={maxDuration > 0 ? maxDuration : 1}
                  step={0.05}
                  value={Math.min(playbackTime, maxDuration > 0 ? maxDuration : 1)}
                  onChange={(e) => seekToTime(Number(e.target.value))}
                  className="w-full accent-[#14B8A6] cursor-pointer"
                />

                <div className="flex flex-wrap items-center justify-between gap-2 text-[10px] text-[#94A3B8]">
                  <div className="flex items-center gap-3 font-mono">
                    <span className="text-emerald-400">■ AVAILABLE</span>
                    <span className="text-red-400">■ OCCUPIED</span>
                    <span className="text-amber-400">■ UNKNOWN (Never green until confirmed)</span>
                  </div>
                  <span className="font-mono">
                    Detector: {reconstructed.detectionStatus}
                  </span>
                </div>
              </div>
            </div>

            {/* Right Sidebar: Live Space States + Transition Timeline + Performance */}
            <div className="space-y-4">
              {/* Per-Space States at Current Playback Timestamp */}
              <div className="p-4 rounded-2xl bg-[#101722] border border-[#1F2937] space-y-2.5">
                <div className="flex items-center justify-between">
                  <h4 className="text-xs font-extrabold uppercase tracking-wider text-white flex items-center gap-1.5">
                    <Activity className="w-3.5 h-3.5 text-[#14B8A6]" />
                    <span>Approved Space States</span>
                  </h4>
                  <span className="text-[10px] font-mono text-[#94A3B8]">
                    @{playbackTime.toFixed(2)}s
                  </span>
                </div>

                <div className="space-y-2 max-h-56 overflow-y-auto pr-1">
                  {timeline.approved_spaces.map((space) => {
                    const st = reconstructed.states[space.draft_space_id];
                    const occ = st?.occupancy_state || 'UNKNOWN';
                    const isSel = selectedDraftSpaceId === space.draft_space_id;
                    return (
                      <button
                        key={space.draft_space_id}
                        type="button"
                        data-testid={`replay-space-card-${space.draft_space_id}`}
                        onClick={() => setSelectedDraftSpaceId(space.draft_space_id)}
                        className={`w-full text-left p-2.5 rounded-xl border transition-all ${
                          isSel
                            ? 'bg-[#182232] border-[#14B8A6]'
                            : 'bg-[#131A26] border-[#1F2937] hover:border-[#334155]'
                        }`}
                      >
                        <div className="flex items-center justify-between gap-2">
                          <span className="text-xs font-mono font-bold text-white">
                            {space.draft_space_id}
                          </span>
                          <span
                            data-testid={`replay-space-state-${space.draft_space_id}`}
                            className={`text-[10px] font-mono font-bold px-2 py-0.5 rounded-full border ${spaceStateBadge(
                              occ
                            )}`}
                          >
                            {occ}
                          </span>
                        </div>
                        <div className="mt-1 flex items-center justify-between text-[10px] text-[#94A3B8] font-mono">
                          <span>
                            {st?.confidence !== null && st?.confidence !== undefined
                              ? `Conf: ${(st.confidence * 100).toFixed(1)}%`
                              : st?.transition_reason || 'UNCONFIRMED'}
                          </span>
                          <span>
                            {st?.last_transition_timestamp !== null &&
                            st?.last_transition_timestamp !== undefined
                              ? `@${st.last_transition_timestamp.toFixed(2)}s`
                              : 'Initial'}
                          </span>
                        </div>
                      </button>
                    );
                  })}
                </div>
              </div>

              {/* Timestamped Occupancy Event Timeline */}
              <div className="p-4 rounded-2xl bg-[#101722] border border-[#1F2937] space-y-2.5">
                <div className="flex items-center justify-between">
                  <h4 className="text-xs font-extrabold uppercase tracking-wider text-white flex items-center gap-1.5">
                    <Clock className="w-3.5 h-3.5 text-[#14B8A6]" />
                    <span>Occupancy Event History</span>
                  </h4>
                  <span className="text-[10px] font-mono text-[#94A3B8]">
                    {reconstructed.transitionsToTime.length}/{timeline.transitions.length}
                  </span>
                </div>

                {timeline.transitions.length === 0 ? (
                  <div className="text-[11px] text-[#94A3B8]">
                    No state transitions recorded across sampled frames (all bays remained UNKNOWN).
                  </div>
                ) : (
                  <div className="space-y-1.5 max-h-52 overflow-y-auto pr-1">
                    {timeline.transitions.map((ev, i) => {
                      const reached = ev.timestamp_seconds <= playbackTime + 1e-6;
                      return (
                        <button
                          key={`${ev.draft_space_id}-${ev.frame_index}-${i}`}
                          type="button"
                          data-testid={`transition-event-${i}`}
                          onClick={() => seekToTime(ev.timestamp_seconds)}
                          className={`w-full text-left p-2 rounded-xl border text-[11px] transition-colors ${
                            reached
                              ? 'bg-[#182232] border-[#14B8A6]/40 text-white'
                              : 'bg-[#131A26]/60 border-[#1F2937] text-[#64748B] hover:text-[#94A3B8]'
                          }`}
                        >
                          <div className="flex items-center justify-between font-mono">
                            <span className="font-bold">{ev.draft_space_id}</span>
                            <span>@{ev.timestamp_seconds.toFixed(2)}s</span>
                          </div>
                          <div className="text-[10px] mt-0.5 flex items-center justify-between">
                            <span>
                              {ev.previous_state} → <strong>{ev.new_state}</strong>
                            </span>
                            {ev.confidence !== null && ev.confidence !== undefined && (
                              <span className="font-mono text-[#2DD4BF]">
                                {(ev.confidence * 100).toFixed(0)}%
                              </span>
                            )}
                          </div>
                        </button>
                      );
                    })}
                  </div>
                )}
              </div>

              {/* Offline CPU Inference vs Browser Playback Notice */}
              <div className="p-3.5 rounded-2xl bg-[#101722] border border-[#1F2937] text-[10px] text-[#94A3B8] space-y-1">
                <div className="font-bold text-white flex items-center gap-1.5">
                  <Cpu className="w-3.5 h-3.5 text-[#14B8A6]" />
                  <span>Offline Processing Telemetry</span>
                </div>
                <div className="font-mono grid grid-cols-2 gap-1">
                  <span>Frames: {timeline.performance_metrics.frames_processed}</span>
                  <span>Proc FPS: {timeline.performance_metrics.processing_fps}</span>
                  <span>Avg latency: {timeline.performance_metrics.avg_inference_latency_ms}ms</span>
                  <span>Sampled: {timeline.video.effective_sampled_fps} FPS</span>
                </div>
                <div className="text-[#64748B] flex items-center gap-1 pt-0.5">
                  <Film className="w-3 h-3 shrink-0" />
                  <span>
                    Precomputed timeline plays smoothly regardless of offline CPU speed.
                  </span>
                </div>
              </div>
            </div>
          </div>
        </div>
      )}
    </section>
  );
};
