import React, { useEffect, useMemo, useRef, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  AlertTriangle,
  Ban,
  Check,
  CheckCircle2,
  Clock,
  Edit3,
  Film,
  Filter,
  HelpCircle,
  Image as ImageIcon,
  Layers,
  Loader2,
  Pause,
  Play,
  RefreshCw,
  RotateCcw,
  Save,
  ShieldAlert,
  Sparkles,
  UploadCloud,
  XCircle,
} from 'lucide-react';
import { AdminFloorDetail, AdminMallSummary } from '../../types';
import {
  AdminDecision,
  DiscoveryCandidate,
  DiscoveryConfig,
  DiscoveryJobStatus,
  DraftDecisionInput,
  PolygonValidationResult,
  SavedDraftLayout,
} from '../../types/spaceDiscovery';
import { adminQueryKeys, MallScope } from '../../services/adminQueryKeys';
import { SessionExpiredError, spaceDiscoveryApi } from '../../services/spaceDiscoveryApi';
import {
  formatFileSize,
  validateClientVideoFile,
  validatePolygonNormClient,
} from '../../utils/polygonGeometry';
import { SpaceDiscoveryCanvas } from './SpaceDiscoveryCanvas';
import { OccupancyPlaybackPanel } from './OccupancyPlaybackPanel';

interface Props {
  malls: AdminMallSummary[];
  floors: AdminFloorDetail[];
  selectedMallId: number | null;
  selectedMallName: string;
  defaultFloorId?: number;
  discoveryApi?: typeof spaceDiscoveryApi;
  onSessionExpired?: () => void;
}

type StatusFilter = 'ALL' | 'PROPOSED' | 'NEEDS_REVIEW' | 'ACCEPTED' | 'REJECTED';
type WorkspaceTab = 'overlay' | 'artifacts' | 'video';

const LIFECYCLE_STEPS: DiscoveryJobStatus[] = [
  'UPLOADED',
  'QUEUED',
  'ANALYZING',
  'REVIEW_REQUIRED',
  'COMPLETED',
];

const ARTIFACT_TABS: Array<{ key: string; label: string }> = [
  { key: 'consolidated_layout', label: 'Consolidated Layout' },
  { key: 'line_detection', label: 'Parking Lines' },
  { key: 'segment_grouping', label: 'Segment Grouping' },
  { key: 'candidate_polygons', label: 'Candidate Polygons' },
  { key: 'candidate_scores', label: 'IDs & Scores' },
  { key: 'rejected_review', label: 'Rejected & Review' },
  { key: 'representative_frame', label: 'Original Frame' },
];

const DEFAULT_CONFIG: DiscoveryConfig = {
  max_upload_mb: 100,
  max_upload_bytes: 100 * 1024 * 1024,
  max_duration_seconds: 300,
  max_concurrent_jobs: 2,
  allowed_extensions: ['mp4', 'avi', 'mov'],
  lifecycle_states: ['UPLOADED', 'QUEUED', 'ANALYZING', 'REVIEW_REQUIRED', 'COMPLETED', 'FAILED', 'CANCELLED'],
  score_method: 'Heuristic geometric boundary score (NOT a calibrated probability)',
  prototype_disclaimer: 'Offline AI discovery prototype. Drafts do not create production slots.',
};

function statusBadgeClasses(status: DiscoveryJobStatus): string {
  switch (status) {
    case 'COMPLETED':
      return 'bg-emerald-950/60 border-emerald-500/40 text-emerald-300';
    case 'REVIEW_REQUIRED':
      return 'bg-teal-950/60 border-teal-500/40 text-teal-300';
    case 'ANALYZING':
    case 'QUEUED':
      return 'bg-cyan-950/60 border-cyan-500/40 text-cyan-300';
    case 'UPLOADED':
      return 'bg-blue-950/60 border-blue-500/40 text-blue-300';
    case 'CANCELLED':
      return 'bg-slate-800 border-slate-500/40 text-slate-300';
    case 'FAILED':
      return 'bg-red-950/60 border-red-500/40 text-red-300';
    default:
      return 'bg-[#182232] border-[#1F2937] text-[#94A3B8]';
  }
}

export const SpaceDiscoveryView: React.FC<Props> = ({
  malls,
  floors,
  selectedMallId,
  selectedMallName,
  defaultFloorId,
  discoveryApi = spaceDiscoveryApi,
  onSessionExpired,
}) => {
  const queryClient = useQueryClient();
  const mallScope: MallScope = selectedMallId ?? 'all';

  // Upload & facility targeting state
  const [selectedFile, setSelectedFile] = useState<File | null>(null);
  const [fileValidationError, setFileValidationError] = useState<string | null>(null);
  const [isDragging, setIsDragging] = useState(false);
  const [uploadProgress, setUploadProgress] = useState<number>(0);
  const [isUploading, setIsUploading] = useState(false);
  const [uploadError, setUploadError] = useState<string | null>(null);
  const uploadAbortRef = useRef<AbortController | null>(null);
  const fileInputRef = useRef<HTMLInputElement | null>(null);

  const [targetMallId, setTargetMallId] = useState<number | ''>(selectedMallId ?? '');
  const [targetFloorId, setTargetFloorId] = useState<number | ''>(defaultFloorId || '');

  // Active discovery job selection
  const [activeJobId, setActiveJobId] = useState<string | null>(null);

  // Interactive Review & Editing state (always scoped & reset cleanly when jobId changes)
  const [statusFilter, setStatusFilter] = useState<StatusFilter>('ALL');
  const [workspaceTab, setWorkspaceTab] = useState<WorkspaceTab>('overlay');
  const [activeArtifactKey, setActiveArtifactKey] = useState<string>('consolidated_layout');
  const [selectedCandidateId, setSelectedCandidateId] = useState<string | null>(null);
  const [localDecisions, setLocalDecisions] = useState<Record<string, DraftDecisionInput>>({});
  const [isEditingVertices, setIsEditingVertices] = useState(false);
  const [serverGeoValidation, setServerGeoValidation] = useState<PolygonValidationResult | null>(null);
  const [rejectReasonInput, setRejectReasonInput] = useState<string>('');
  const [draftNotes, setDraftNotes] = useState<string>('');
  const [draftFeedback, setDraftFeedback] = useState<{ type: 'success' | 'error'; text: string } | null>(null);

  // Protected media URLs (revoked cleanly on switch/unmount)
  const [repFrameBlobUrl, setRepFrameBlobUrl] = useState<string | null>(null);
  const [artifactBlobUrls, setArtifactBlobUrls] = useState<Record<string, string>>({});
  const [videoBlobUrl, setVideoBlobUrl] = useState<string | null>(null);
  const [isVideoPlaying, setIsVideoPlaying] = useState(false);
  const videoRef = useRef<HTMLVideoElement | null>(null);

  // Session expiry handling
  const [sessionExpiredMsg, setSessionExpiredMsg] = useState<string | null>(null);

  const handleApiError = (err: unknown) => {
    if (err instanceof SessionExpiredError) {
      setSessionExpiredMsg(err.message);
      onSessionExpired?.();
    }
  };

  // Keep target facility synced with global FacilitySelector when facility scope changes
  useEffect(() => {
    setTargetMallId(selectedMallId ?? '');
    setActiveJobId(null);
  }, [selectedMallId]);

  const availableFloors = useMemo(() => {
    if (targetMallId === '') return floors;
    return floors.filter((f) => f.mall_id === Number(targetMallId));
  }, [floors, targetMallId]);

  useEffect(() => {
    if (
      targetFloorId !== '' &&
      !availableFloors.some((f) => f.id === Number(targetFloorId))
    ) {
      setTargetFloorId(availableFloors[0]?.id ?? '');
    }
  }, [availableFloors, targetFloorId]);

  // 1. Upload & discovery configuration
  const { data: config = DEFAULT_CONFIG } = useQuery({
    queryKey: adminQueryKeys.spaceDiscoveryConfig,
    queryFn: ({ signal }) => discoveryApi.getConfig(signal),
    staleTime: 60000,
    retry: false,
  });

  // 2. Owned jobs list scoped cleanly by facility
  const {
    data: jobsList = [],
    isLoading: isJobsListLoading,
    error: jobsListError,
    refetch: refetchJobs,
  } = useQuery({
    queryKey: adminQueryKeys.spaceDiscoveryJobs(mallScope),
    queryFn: ({ signal }) => discoveryApi.listJobs(selectedMallId, 20, signal),
    staleTime: 3000,
    retry: false,
  });

  useEffect(() => {
    if (jobsListError) handleApiError(jobsListError);
  }, [jobsListError]);

  // Auto-select latest job in facility scope only if user hasn't cleared/selected another
  useEffect(() => {
    if (!activeJobId && jobsList.length > 0) {
      setActiveJobId(jobsList[0].job_id);
    } else if (
      activeJobId &&
      jobsList.length > 0 &&
      !jobsList.some((j) => j.job_id === activeJobId) &&
      !isJobsListLoading
    ) {
      // Do not keep stale job from another facility scope
      setActiveJobId(jobsList[0].job_id);
    }
  }, [jobsList, activeJobId, isJobsListLoading]);

  // 3. Active job details (polls strictly while QUEUED or ANALYZING, stops automatically otherwise)
  const {
    data: activeJob = null,
    isLoading: isJobLoading,
    error: jobError,
  } = useQuery({
    queryKey: adminQueryKeys.spaceDiscoveryJob(mallScope, activeJobId),
    queryFn: ({ signal }) => discoveryApi.getJob(activeJobId!, signal),
    enabled: Boolean(activeJobId),
    refetchInterval: (query) => {
      const st = query.state.data?.status;
      return st === 'QUEUED' || st === 'ANALYZING' ? 2000 : false;
    },
    retry: false,
  });

  useEffect(() => {
    if (jobError) handleApiError(jobError);
  }, [jobError]);

  // 4. Saved draft query (retrieves prior human decisions when returning to a reviewed job)
  const { data: savedDraft = null } = useQuery<SavedDraftLayout | null>({
    queryKey: adminQueryKeys.spaceDiscoveryDraft(mallScope, activeJobId),
    queryFn: ({ signal }) => discoveryApi.getDraft(activeJobId!, signal),
    enabled: Boolean(
      activeJobId &&
        activeJob &&
        (activeJob.status === 'COMPLETED' || Boolean(activeJob.draft_summary))
    ),
    staleTime: 5000,
    retry: false,
  });

  // Reset local review state whenever switching jobs so ZERO stale candidates leak across jobs
  useEffect(() => {
    setSelectedCandidateId(null);
    setLocalDecisions({});
    setIsEditingVertices(false);
    setServerGeoValidation(null);
    setRejectReasonInput('');
    setDraftNotes('');
    setDraftFeedback(null);
    setStatusFilter('ALL');
  }, [activeJobId]);

  // Select first candidate cleanly once active job loads candidates
  useEffect(() => {
    const cands = activeJob?.candidates || [];
    if (cands.length > 0 && (!selectedCandidateId || !cands.some((c) => c.candidate_id === selectedCandidateId))) {
      const firstPreferred = cands.find((c) => c.status === 'PROPOSED') || cands[0];
      setSelectedCandidateId(firstPreferred.candidate_id);
    }
  }, [activeJob?.job_id, activeJob?.candidates, selectedCandidateId]);

  // Hydrate saved draft decisions when returning to a saved draft
  useEffect(() => {
    if (!savedDraft || !activeJob || savedDraft.job_id !== activeJob.job_id) return;
    const restored: Record<string, DraftDecisionInput> = {};
    for (const dec of savedDraft.decisions || []) {
      restored[dec.candidate_id] = {
        candidate_id: dec.candidate_id,
        decision: dec.decision,
        corrected_polygon_norm:
          dec.decision === 'CORRECTED_AND_ACCEPTED'
            ? dec.corrected_polygon_norm || dec.active_polygon_norm
            : undefined,
        note: dec.note || undefined,
      };
    }
    setLocalDecisions(restored);
    setDraftNotes(savedDraft.notes || '');
  }, [savedDraft, activeJob?.job_id]);

  // Fetch protected representative frame, evidence artifacts, and inspection video as Blob URLs
  useEffect(() => {
    const controller = new AbortController();
    const createdUrls: string[] = [];

    setRepFrameBlobUrl(null);
    setArtifactBlobUrls({});
    setVideoBlobUrl(null);
    setIsVideoPlaying(false);

    if (!activeJob) {
      return () => controller.abort();
    }

    const loadMedia = async () => {
      try {
        if (activeJob.video_url) {
          const vUrl = await discoveryApi.fetchProtectedBlobUrl(
            activeJob.video_url,
            controller.signal
          );
          if (!controller.signal.aborted) {
            createdUrls.push(vUrl);
            setVideoBlobUrl(vUrl);
          } else {
            URL.revokeObjectURL(vUrl);
          }
        }

        const artUrls = activeJob.artifact_urls || {};
        if (artUrls.representative_frame) {
          const repUrl = await discoveryApi.fetchProtectedBlobUrl(
            artUrls.representative_frame,
            controller.signal
          );
          if (!controller.signal.aborted) {
            createdUrls.push(repUrl);
            setRepFrameBlobUrl(repUrl);
          } else {
            URL.revokeObjectURL(repUrl);
          }
        }

        const loadedArtifacts: Record<string, string> = {};
        for (const tab of ARTIFACT_TABS) {
          const url = artUrls[tab.key];
          if (!url || controller.signal.aborted) continue;
          try {
            const bUrl = await discoveryApi.fetchProtectedBlobUrl(url, controller.signal);
            if (!controller.signal.aborted) {
              createdUrls.push(bUrl);
              loadedArtifacts[tab.key] = bUrl;
            } else {
              URL.revokeObjectURL(bUrl);
            }
          } catch {
            // Non-fatal individual artifact failure
          }
        }
        if (!controller.signal.aborted) {
          setArtifactBlobUrls(loadedArtifacts);
        }
      } catch (err) {
        if ((err as Error)?.name !== 'AbortError') {
          handleApiError(err);
        }
      }
    };

    loadMedia();

    return () => {
      controller.abort();
      createdUrls.forEach((u) => {
        try {
          URL.revokeObjectURL(u);
        } catch {
          // ignore
        }
      });
    };
  }, [activeJob?.job_id, activeJob?.status]);

  // Cleanup active XHR upload on unmount
  useEffect(() => {
    return () => {
      uploadAbortRef.current?.abort();
    };
  }, []);

  // File Selection & Pre-Upload Validation
  const handleSelectFile = (file: File | null) => {
    setUploadError(null);
    setSelectedFile(file);
    if (!file) {
      setFileValidationError(null);
      return;
    }
    const validation = validateClientVideoFile(
      file,
      config.max_upload_bytes,
      config.allowed_extensions
    );
    setFileValidationError(validation.valid ? null : validation.error || 'Invalid video file');
  };

  const handleUploadAndOptionallyStart = async (autoAnalyze: boolean) => {
    if (!selectedFile) return;
    const validation = validateClientVideoFile(
      selectedFile,
      config.max_upload_bytes,
      config.allowed_extensions
    );
    if (!validation.valid) {
      setFileValidationError(validation.error || 'Invalid video file');
      return;
    }

    setUploadError(null);
    setUploadProgress(0);
    setIsUploading(true);
    const abortCtrl = new AbortController();
    uploadAbortRef.current = abortCtrl;

    try {
      const uploaded = await discoveryApi.uploadVideo(selectedFile, {
        mallId: targetMallId === '' ? null : Number(targetMallId),
        floorId: targetFloorId === '' ? null : Number(targetFloorId),
        onProgress: (pct) => setUploadProgress(pct),
        signal: abortCtrl.signal,
      });

      queryClient.invalidateQueries({ queryKey: adminQueryKeys.spaceDiscoveryJobs(mallScope) });
      setActiveJobId(uploaded.job_id);
      setSelectedFile(null);
      if (fileInputRef.current) fileInputRef.current.value = '';

      if (autoAnalyze && uploaded.status === 'UPLOADED') {
        const queued = await discoveryApi.startAnalysis(uploaded.job_id, 12);
        queryClient.setQueryData(
          adminQueryKeys.spaceDiscoveryJob(mallScope, uploaded.job_id),
          queued
        );
        queryClient.invalidateQueries({ queryKey: adminQueryKeys.spaceDiscoveryJobs(mallScope) });
      }
    } catch (err: any) {
      if (err?.name === 'AbortError') {
        setUploadError('Upload cancelled by administrator.');
      } else {
        handleApiError(err);
        setUploadError(err?.message || 'Failed to upload parking lot video.');
      }
    } finally {
      setIsUploading(false);
      uploadAbortRef.current = null;
    }
  };

  const analyzeMutation = useMutation({
    mutationFn: (jobId: string) => discoveryApi.startAnalysis(jobId, 12),
    onSuccess: (updated) => {
      queryClient.setQueryData(
        adminQueryKeys.spaceDiscoveryJob(mallScope, updated.job_id),
        updated
      );
      queryClient.invalidateQueries({ queryKey: adminQueryKeys.spaceDiscoveryJobs(mallScope) });
    },
    onError: (err: any) => {
      handleApiError(err);
      setUploadError(err?.message || 'Could not start boundary discovery analysis.');
    },
  });

  const cancelMutation = useMutation({
    mutationFn: (jobId: string) => discoveryApi.cancelJob(jobId),
    onSuccess: (updated) => {
      queryClient.setQueryData(
        adminQueryKeys.spaceDiscoveryJob(mallScope, updated.job_id),
        updated
      );
      queryClient.invalidateQueries({ queryKey: adminQueryKeys.spaceDiscoveryJobs(mallScope) });
    },
    onError: (err: any) => {
      handleApiError(err);
    },
  });

  const saveDraftMutation = useMutation({
    mutationFn: async () => {
      if (!activeJob) throw new Error('No active discovery job selected');
      const decisions = Object.values(localDecisions);
      return discoveryApi.saveDraft(activeJob.job_id, {
        mall_id: targetMallId === '' ? activeJob.mall_id ?? null : Number(targetMallId),
        floor_id: targetFloorId === '' ? activeJob.floor_id ?? null : Number(targetFloorId),
        decisions,
        notes: draftNotes.trim() || undefined,
      });
    },
    onSuccess: (saved) => {
      setDraftFeedback({
        type: 'success',
        text: `Draft layout ${saved.draft_id} saved cleanly (${saved.summary_counts.approved_total_count} isolated draft bays: ${saved.approved_bays
          .map((b) => b.draft_slot_id)
          .join(', ') || 'None'}). Production slots untouched.`,
      });
      queryClient.setQueryData(
        adminQueryKeys.spaceDiscoveryDraft(mallScope, saved.job_id),
        saved
      );
      queryClient.invalidateQueries({
        queryKey: adminQueryKeys.spaceDiscoveryJob(mallScope, saved.job_id),
      });
      queryClient.invalidateQueries({
        queryKey: adminQueryKeys.spaceDiscoveryJobs(mallScope),
      });
    },
    onError: (err: any) => {
      handleApiError(err);
      setDraftFeedback({
        type: 'error',
        text: err?.message || 'Failed to save draft parking layout.',
      });
    },
  });

  // Derived candidates, counters, and active editing validation
  const candidates = useMemo(
    () => activeJob?.candidates ?? [],
    [activeJob?.candidates]
  );

  const reviewCounts = useMemo(() => {
    let aiProposed = 0;
    let accepted = 0;
    let correctedAccepted = 0;
    let needsReview = 0;
    let rejected = 0;

    for (const c of candidates) {
      if (c.status === 'PROPOSED') aiProposed += 1;
      const dec = localDecisions[c.candidate_id]?.decision;
      if (dec === 'ACCEPTED') {
        accepted += 1;
      } else if (dec === 'CORRECTED_AND_ACCEPTED') {
        correctedAccepted += 1;
      } else if (dec === 'REJECTED') {
        rejected += 1;
      } else if (dec === 'NEEDS_REVIEW') {
        needsReview += 1;
      } else if (c.status === 'REJECTED') {
        rejected += 1;
      } else {
        needsReview += 1;
      }
    }

    return {
      total: candidates.length,
      aiProposed,
      accepted,
      correctedAccepted,
      needsReview,
      rejected,
    };
  }, [candidates, localDecisions]);

  const filteredCandidates = useMemo(() => {
    return candidates.filter((c) => {
      const dec = localDecisions[c.candidate_id]?.decision;
      if (statusFilter === 'ALL') return true;
      if (statusFilter === 'PROPOSED') return c.status === 'PROPOSED';
      if (statusFilter === 'ACCEPTED') {
        return dec === 'ACCEPTED' || dec === 'CORRECTED_AND_ACCEPTED';
      }
      if (statusFilter === 'NEEDS_REVIEW') {
        return dec === 'NEEDS_REVIEW' || (!dec && c.status === 'NEEDS_REVIEW');
      }
      if (statusFilter === 'REJECTED') {
        return dec === 'REJECTED' || (!dec && c.status === 'REJECTED');
      }
      return true;
    });
  }, [candidates, localDecisions, statusFilter]);

  const visibleIdSet = useMemo(
    () => new Set(filteredCandidates.map((c) => c.candidate_id)),
    [filteredCandidates]
  );

  const selectedCandidate: DiscoveryCandidate | null =
    candidates.find((c) => c.candidate_id === selectedCandidateId) || null;

  const selectedDecision = selectedCandidate
    ? localDecisions[selectedCandidate.candidate_id]
    : undefined;

  const activePolygonForSelected = useMemo(
    () =>
      selectedCandidate
        ? selectedDecision?.corrected_polygon_norm || selectedCandidate.polygon_norm
        : [],
    [selectedCandidate, selectedDecision?.corrected_polygon_norm]
  );

  const clientPolyCheck = useMemo(
    () => validatePolygonNormClient(activePolygonForSelected),
    [activePolygonForSelected]
  );

  const applyCandidateDecision = async (
    cand: DiscoveryCandidate,
    decision: AdminDecision,
    options?: { polygonNorm?: number[][]; note?: string }
  ) => {
    setDraftFeedback(null);
    if (decision === 'ACCEPTED' || decision === 'CORRECTED_AND_ACCEPTED') {
      const targetPoly = options?.polygonNorm || selectedDecision?.corrected_polygon_norm || cand.polygon_norm;
      const clientCheck = validatePolygonNormClient(targetPoly);
      if (!clientCheck.valid) {
        setDraftFeedback({
          type: 'error',
          text: `Cannot accept ${cand.candidate_id}: invalid geometry (${clientCheck.reason}).`,
        });
        return;
      }
      if (activeJob) {
        try {
          const srvCheck = await discoveryApi.validatePolygon(activeJob.job_id, targetPoly);
          setServerGeoValidation(srvCheck);
          if (!srvCheck.valid) {
            setDraftFeedback({
              type: 'error',
              text: `Server geometry check failed for ${cand.candidate_id}: ${srvCheck.reason}`,
            });
            return;
          }
        } catch (err: any) {
          handleApiError(err);
          setDraftFeedback({
            type: 'error',
            text: err?.message || 'Polygon validation request failed.',
          });
          return;
        }
      }
    }

    setLocalDecisions((prev) => ({
      ...prev,
      [cand.candidate_id]: {
        candidate_id: cand.candidate_id,
        decision,
        corrected_polygon_norm:
          decision === 'CORRECTED_AND_ACCEPTED'
            ? options?.polygonNorm || prev[cand.candidate_id]?.corrected_polygon_norm || cand.polygon_norm
            : undefined,
        note:
          options?.note ??
          (decision === 'REJECTED'
            ? rejectReasonInput.trim() || 'Rejected during admin layout review'
            : undefined),
      },
    }));

    if (decision !== 'CORRECTED_AND_ACCEPTED') {
      setIsEditingVertices(false);
    }
  };

  const handleVerticesLiveChange = (candidateId: string, newPoly: number[][]) => {
    setServerGeoValidation(null);
    setLocalDecisions((prev) => ({
      ...prev,
      [candidateId]: {
        candidate_id: candidateId,
        decision: prev[candidateId]?.decision || 'NEEDS_REVIEW',
        corrected_polygon_norm: newPoly,
        note: prev[candidateId]?.note,
      },
    }));
  };

  const handleVerticesCommit = async (candidateId: string, polyNorm: number[][]) => {
    if (!activeJob) return;
    try {
      const res = await discoveryApi.validatePolygon(activeJob.job_id, polyNorm);
      setServerGeoValidation(res);
    } catch (err) {
      handleApiError(err);
    }
  };

  const handleResetPolygonToOriginal = (cand: DiscoveryCandidate) => {
    setServerGeoValidation(null);
    setLocalDecisions((prev) => ({
      ...prev,
      [cand.candidate_id]: {
        candidate_id: cand.candidate_id,
        decision: cand.status === 'REJECTED' ? 'REJECTED' : 'NEEDS_REVIEW',
        corrected_polygon_norm: undefined,
        note: 'Reset to original AI geometry',
      },
    }));
  };

  const seekInspectionVideo = (seconds: number) => {
    setWorkspaceTab('video');
    window.setTimeout(() => {
      if (videoRef.current) {
        videoRef.current.currentTime = seconds;
      }
    }, 40);
  };

  return (
    <div className="space-y-6" data-testid="space-discovery-page">
      {/* Header Banner */}
      <div className="p-5 rounded-2xl bg-gradient-to-r from-[#131A26] via-[#182232] to-[#131A26] border border-[#1F2937] flex flex-col lg:flex-row lg:items-center justify-between gap-4 shadow-xl">
        <div>
          <div className="flex items-center gap-2">
            <Sparkles className="w-4 h-4 text-[#14B8A6]" />
            <span className="text-xs font-bold uppercase tracking-wider text-[#14B8A6]">
              Offline Geometric Boundary Discovery • Draft Review Only
            </span>
          </div>
          <h2 className="text-xl font-bold text-white mt-1">
            AI Parking Space Discovery
          </h2>
          <p className="text-xs text-[#94A3B8] mt-0.5 max-w-2xl">
            Upload a parking lot recording to detect painted bay boundaries, visually inspect heuristic candidates, edit polygon vertices cleanly, and save isolated <span className="font-mono text-white">DRAFT-A*</span> configurations.
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-2 text-[11px]">
          <span className="px-3 py-1.5 rounded-xl bg-[#101722] border border-[#1F2937] text-[#94A3B8] font-mono">
            Facility Scope: <strong className="text-white">{selectedMallName}</strong>
          </span>
          <button
            type="button"
            onClick={() => refetchJobs()}
            className="px-3 py-1.5 rounded-xl bg-[#182232] hover:bg-[#1F2937] border border-[#1F2937] text-white font-semibold flex items-center gap-1.5 transition-colors"
          >
            <RefreshCw className="w-3.5 h-3.5 text-[#14B8A6]" />
            <span>Refresh Jobs</span>
          </button>
        </div>
      </div>

      {/* Explicit Isolation & Safety Notice */}
      <div className="px-4 py-3 rounded-2xl bg-amber-950/30 border border-amber-500/30 flex items-start gap-2.5 text-xs text-amber-200/90">
        <ShieldAlert className="w-4 h-4 text-amber-400 shrink-0 mt-0.5" />
        <div>
          <strong className="text-amber-100">Human Review Required:</strong> Proposal scores are heuristic geometric metrics (not calibrated probabilities). Geometry validity does not mean human approval, and saving a draft does <strong className="text-white">not</strong> create production parking slots or camera mappings.
        </div>
      </div>

      {sessionExpiredMsg && (
        <div
          role="alert"
          data-testid="session-expired-banner"
          className="p-4 rounded-2xl bg-red-950/60 border border-red-500/50 text-xs text-red-200 flex items-center gap-2.5"
        >
          <ShieldAlert className="w-4 h-4 text-red-400 shrink-0" />
          <span>{sessionExpiredMsg}</span>
        </div>
      )}

      {/* Top Grid: Video Upload + Job Selector & Lifecycle */}
      <div className="grid grid-cols-1 xl:grid-cols-3 gap-6">
        {/* Video Upload Card */}
        <div className="xl:col-span-2 bg-[#131A26] rounded-3xl p-6 border border-[#1F2937] shadow-xl space-y-4">
          <div className="flex items-center justify-between">
            <div>
              <h3 className="text-sm font-extrabold text-white">1. Upload Parking Footage</h3>
              <p className="text-[11px] text-[#94A3B8] mt-0.5">
                Supported formats: {config.allowed_extensions.map((e) => e.toUpperCase()).join(', ')} • Max size: {config.max_upload_mb} MB • Max duration: {config.max_duration_seconds}s
              </p>
            </div>
            <span className="text-[10px] font-mono px-2.5 py-1 rounded-full bg-[#182232] border border-[#1F2937] text-[#14B8A6]">
              Content-Verified Stream
            </span>
          </div>

          {/* Target Facility & Floor Selectors */}
          <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
            <div>
              <label className="block text-[10px] font-bold uppercase text-[#94A3B8] mb-1">
                Target Facility (Optional Draft Context)
              </label>
              <select
                aria-label="Target Facility"
                value={targetMallId}
                onChange={(e) => setTargetMallId(e.target.value ? Number(e.target.value) : '')}
                className="w-full px-3 py-2 rounded-xl bg-[#101722] border border-[#1F2937] text-xs text-white focus:outline-none focus:border-[#14B8A6]"
              >
                <option value="">Unassigned / Experimental</option>
                {malls.map((m) => (
                  <option key={m.id} value={m.id}>
                    {m.name} ({m.city})
                  </option>
                ))}
              </select>
            </div>
            <div>
              <label className="block text-[10px] font-bold uppercase text-[#94A3B8] mb-1">
                Target Floor (Optional)
              </label>
              <select
                aria-label="Target Floor"
                value={targetFloorId}
                onChange={(e) => setTargetFloorId(e.target.value ? Number(e.target.value) : '')}
                className="w-full px-3 py-2 rounded-xl bg-[#101722] border border-[#1F2937] text-xs text-white focus:outline-none focus:border-[#14B8A6]"
              >
                <option value="">Unassigned</option>
                {availableFloors.map((f) => (
                  <option key={f.id} value={f.id}>
                    {f.floor_code} — {f.name}
                  </option>
                ))}
              </select>
            </div>
          </div>

          {/* Drag & Drop Dropzone */}
          <div
            data-testid="video-dropzone"
            onDragOver={(e) => {
              e.preventDefault();
              setIsDragging(true);
            }}
            onDragLeave={() => setIsDragging(false)}
            onDrop={(e) => {
              e.preventDefault();
              setIsDragging(false);
              const dropped = e.dataTransfer.files?.[0] || null;
              handleSelectFile(dropped);
            }}
            className={`border-2 border-dashed rounded-2xl p-6 text-center transition-all ${
              isDragging
                ? 'border-[#14B8A6] bg-[#14B8A6]/10'
                : 'border-[#1F2937] bg-[#101722]/70 hover:border-[#14B8A6]/50'
            }`}
          >
            <input
              ref={fileInputRef}
              type="file"
              data-testid="video-file-input"
              aria-label="Select parking video file"
              accept=".mp4,.avi,.mov,video/mp4,video/x-msvideo,video/quicktime"
              className="hidden"
              onChange={(e) => handleSelectFile(e.target.files?.[0] || null)}
            />
            <UploadCloud className="w-9 h-9 text-[#14B8A6] mx-auto mb-2" />
            <div className="text-xs font-bold text-white">
              Drag and drop parking footage here, or{' '}
              <button
                type="button"
                onClick={() => fileInputRef.current?.click()}
                className="text-[#2DD4BF] underline hover:text-white"
              >
                browse file
              </button>
            </div>
            <p className="text-[11px] text-[#64748B] mt-1">
              Validates magic bytes, OpenCV decoding, FPS, resolution, and duration before analysis.
            </p>

            {selectedFile && (
              <div
                data-testid="selected-file-meta"
                className="mt-4 inline-flex items-center gap-3 px-4 py-2 rounded-xl bg-[#182232] border border-[#1F2937] text-xs"
              >
                <Film className="w-4 h-4 text-[#14B8A6]" />
                <span className="font-bold text-white">{selectedFile.name}</span>
                <span className="text-[#94A3B8] font-mono">
                  {formatFileSize(selectedFile.size)}
                </span>
              </div>
            )}
          </div>

          {fileValidationError && (
            <div
              role="alert"
              data-testid="file-validation-error"
              className="p-3 rounded-xl bg-red-950/60 border border-red-500/40 text-xs text-red-200 flex items-center gap-2"
            >
              <AlertTriangle className="w-4 h-4 text-red-400 shrink-0" />
              <span>{fileValidationError}</span>
            </div>
          )}

          {uploadError && (
            <div
              role="alert"
              data-testid="upload-error-banner"
              className="p-3 rounded-xl bg-red-950/60 border border-red-500/40 text-xs text-red-200 flex items-center gap-2"
            >
              <XCircle className="w-4 h-4 text-red-400 shrink-0" />
              <span>{uploadError}</span>
            </div>
          )}

          {isUploading && (
            <div data-testid="upload-progress-bar" className="space-y-1.5">
              <div className="flex justify-between text-[11px] font-mono text-[#94A3B8]">
                <span>Uploading video securely...</span>
                <span>{uploadProgress}%</span>
              </div>
              <div className="w-full h-2 rounded-full bg-[#101722] overflow-hidden border border-[#1F2937]">
                <div
                  className="h-full bg-[#14B8A6] transition-all duration-150"
                  style={{ width: `${uploadProgress}%` }}
                />
              </div>
            </div>
          )}

          <div className="flex flex-wrap items-center gap-3">
            <button
              type="button"
              data-testid="upload-and-analyze-btn"
              disabled={!selectedFile || Boolean(fileValidationError) || isUploading}
              onClick={() => handleUploadAndOptionallyStart(true)}
              className="px-4 py-2.5 rounded-xl bg-[#14B8A6] hover:bg-[#0D9488] disabled:opacity-45 text-xs font-bold text-white flex items-center gap-2 transition-all shadow-lg shadow-teal-500/20"
            >
              {isUploading ? <Loader2 className="w-4 h-4 animate-spin" /> : <Sparkles className="w-4 h-4" />}
              <span>{isUploading ? 'Uploading...' : 'Upload & Start AI Discovery'}</span>
            </button>

            <button
              type="button"
              data-testid="upload-only-btn"
              disabled={!selectedFile || Boolean(fileValidationError) || isUploading}
              onClick={() => handleUploadAndOptionallyStart(false)}
              className="px-4 py-2.5 rounded-xl bg-[#182232] hover:bg-[#1F2937] disabled:opacity-45 border border-[#1F2937] text-xs font-bold text-white transition-colors"
            >
              Upload Only
            </button>

            {isUploading && (
              <button
                type="button"
                data-testid="cancel-upload-btn"
                onClick={() => uploadAbortRef.current?.abort()}
                className="px-4 py-2.5 rounded-xl bg-red-950/60 hover:bg-red-900/60 border border-red-500/40 text-xs font-bold text-red-200 flex items-center gap-1.5"
              >
                <Ban className="w-3.5 h-3.5" />
                <span>Cancel Upload</span>
              </button>
            )}
          </div>
        </div>

        {/* Discovery Jobs History & State Machine Card */}
        <div className="bg-[#131A26] rounded-3xl p-6 border border-[#1F2937] shadow-xl flex flex-col justify-between space-y-4">
          <div className="space-y-3">
            <div className="flex items-center justify-between">
              <h3 className="text-sm font-extrabold text-white">2. Discovery Jobs</h3>
              <span className="text-[11px] font-mono text-[#94A3B8]">
                {jobsList.length} job(s)
              </span>
            </div>

            {isJobsListLoading ? (
              <div className="py-8 text-center text-xs text-[#94A3B8]">Loading discovery jobs...</div>
            ) : jobsList.length === 0 ? (
              <div
                data-testid="empty-jobs-state"
                className="py-8 px-4 rounded-2xl bg-[#101722] border border-[#1F2937] text-center text-xs text-[#94A3B8]"
              >
                No parking-space discovery jobs found for this facility scope. Upload a video to begin.
              </div>
            ) : (
              <div className="space-y-2 max-h-60 overflow-y-auto pr-1">
                {jobsList.map((j) => {
                  const isCurrent = j.job_id === activeJobId;
                  return (
                    <button
                      key={j.job_id}
                      type="button"
                      data-testid={`job-item-${j.job_id}`}
                      onClick={() => setActiveJobId(j.job_id)}
                      className={`w-full text-left p-3 rounded-2xl border transition-all ${
                        isCurrent
                          ? 'bg-[#182232] border-[#14B8A6] shadow-md'
                          : 'bg-[#101722] border-[#1F2937] hover:border-[#334155]'
                      }`}
                    >
                      <div className="flex items-center justify-between gap-2">
                        <span className="text-xs font-bold text-white truncate">
                          {j.video.original_filename}
                        </span>
                        <span
                          className={`text-[10px] font-mono font-bold px-2 py-0.5 rounded-full border shrink-0 ${statusBadgeClasses(
                            j.status
                          )}`}
                        >
                          {j.status}
                        </span>
                      </div>
                      <div className="text-[10px] font-mono text-[#94A3B8] mt-1 flex items-center justify-between">
                        <span>{j.job_id}</span>
                        <span>
                          {j.video.width}×{j.video.height}
                        </span>
                      </div>
                    </button>
                  );
                })}
              </div>
            )}
          </div>

          {/* Active Job Lifecycle & Controls */}
          {activeJob && (
            <div
              data-testid="active-job-status-card"
              className="p-4 rounded-2xl bg-[#101722] border border-[#1F2937] space-y-3"
            >
              <div className="flex items-center justify-between">
                <span className="text-[11px] font-mono text-[#94A3B8]">{activeJob.job_id}</span>
                <span
                  data-testid="active-job-status-badge"
                  className={`text-[10px] font-mono font-bold px-2.5 py-0.5 rounded-full border ${statusBadgeClasses(
                    activeJob.status
                  )}`}
                >
                  {activeJob.status}
                </span>
              </div>

              <div className="text-xs font-semibold text-white">{activeJob.stage_label}</div>

              {/* 5-step primary lifecycle visualizer */}
              <div className="grid grid-cols-5 gap-1">
                {LIFECYCLE_STEPS.map((st) => {
                  const idx = LIFECYCLE_STEPS.indexOf(st);
                  const curIdx = LIFECYCLE_STEPS.indexOf(activeJob.status);
                  const active = activeJob.status === st;
                  const passed = curIdx >= idx && curIdx !== -1;
                  return (
                    <div key={st} className="space-y-1 text-center">
                      <div
                        className={`h-1.5 rounded-full ${
                          activeJob.status === 'FAILED'
                            ? 'bg-red-500/60'
                            : activeJob.status === 'CANCELLED'
                            ? 'bg-slate-600'
                            : active
                            ? 'bg-[#14B8A6] animate-pulse'
                            : passed
                            ? 'bg-emerald-500'
                            : 'bg-[#1F2937]'
                        }`}
                      />
                      <div className="text-[8px] font-mono text-[#94A3B8] truncate">{st}</div>
                    </div>
                  );
                })}
              </div>

              {activeJob.error_message && (
                <div
                  data-testid="job-error-message"
                  className="p-2.5 rounded-xl bg-red-950/60 border border-red-500/40 text-[11px] text-red-200"
                >
                  {activeJob.error_message}
                </div>
              )}

              <div className="flex flex-wrap gap-2">
                {activeJob.status === 'UPLOADED' && (
                  <button
                    type="button"
                    data-testid="start-analysis-btn"
                    disabled={analyzeMutation.isPending}
                    onClick={() => analyzeMutation.mutate(activeJob.job_id)}
                    className="px-3 py-1.5 rounded-xl bg-[#14B8A6] hover:bg-[#0D9488] text-xs font-bold text-white flex items-center gap-1.5"
                  >
                    <Sparkles className="w-3.5 h-3.5" />
                    <span>Start Analysis</span>
                  </button>
                )}

                {(activeJob.status === 'UPLOADED' ||
                  activeJob.status === 'QUEUED' ||
                  activeJob.status === 'ANALYZING') && (
                  <button
                    type="button"
                    data-testid="cancel-job-btn"
                    disabled={cancelMutation.isPending}
                    onClick={() => cancelMutation.mutate(activeJob.job_id)}
                    className="px-3 py-1.5 rounded-xl bg-red-950/60 hover:bg-red-900/60 border border-red-500/40 text-xs font-bold text-red-200 flex items-center gap-1.5"
                  >
                    <Ban className="w-3.5 h-3.5" />
                    <span>Cancel Job</span>
                  </button>
                )}
              </div>
            </div>
          )}
        </div>
      </div>

      {/* Main Visual Inspection & Polygon Review Workspace */}
      {isJobLoading && activeJobId && (
        <div className="p-8 rounded-3xl bg-[#131A26] border border-[#1F2937] text-center text-xs text-[#94A3B8]">
          Loading job inspection workspace...
        </div>
      )}

      {activeJob && (activeJob.status === 'REVIEW_REQUIRED' || activeJob.status === 'COMPLETED' || videoBlobUrl) && (
        <div className="space-y-6" data-testid="review-workspace">
          {/* Metrics & Counts Strip */}
          <div className="grid grid-cols-2 sm:grid-cols-3 lg:grid-cols-6 gap-3">
            <div className="p-3.5 rounded-2xl bg-[#131A26] border border-[#1F2937]">
              <div className="text-[10px] font-bold uppercase text-[#94A3B8]">AI Proposed</div>
              <div data-testid="count-proposed" className="text-lg font-black text-emerald-400 mt-0.5">
                {reviewCounts.aiProposed}
              </div>
            </div>
            <div className="p-3.5 rounded-2xl bg-[#131A26] border border-[#1F2937]">
              <div className="text-[10px] font-bold uppercase text-[#94A3B8]">Accepted</div>
              <div data-testid="count-accepted" className="text-lg font-black text-teal-400 mt-0.5">
                {reviewCounts.accepted}
              </div>
            </div>
            <div className="p-3.5 rounded-2xl bg-[#131A26] border border-[#1F2937]">
              <div className="text-[10px] font-bold uppercase text-[#94A3B8]">Corrected & Accepted</div>
              <div data-testid="count-corrected" className="text-lg font-black text-cyan-400 mt-0.5">
                {reviewCounts.correctedAccepted}
              </div>
            </div>
            <div className="p-3.5 rounded-2xl bg-[#131A26] border border-[#1F2937]">
              <div className="text-[10px] font-bold uppercase text-[#94A3B8]">Needs Review</div>
              <div data-testid="count-needs-review" className="text-lg font-black text-amber-400 mt-0.5">
                {reviewCounts.needsReview}
              </div>
            </div>
            <div className="p-3.5 rounded-2xl bg-[#131A26] border border-[#1F2937]">
              <div className="text-[10px] font-bold uppercase text-[#94A3B8]">Rejected</div>
              <div data-testid="count-rejected" className="text-lg font-black text-rose-400 mt-0.5">
                {reviewCounts.rejected}
              </div>
            </div>
            <div className="p-3.5 rounded-2xl bg-[#131A26] border border-[#1F2937]">
              <div className="text-[10px] font-bold uppercase text-[#94A3B8]">Source Resolution</div>
              <div className="text-sm font-mono font-bold text-white mt-1">
                {activeJob.video.width}×{activeJob.video.height}
              </div>
              <div className="text-[10px] font-mono text-[#64748B]">
                {activeJob.video.fps} FPS • {activeJob.video.duration_seconds}s
              </div>
            </div>
          </div>

          <div className="grid grid-cols-1 xl:grid-cols-3 gap-6">
            {/* Left 2 Columns: Overlay Canvas / Artifact Gallery / Inspection Video Player */}
            <div className="xl:col-span-2 bg-[#131A26] rounded-3xl p-6 border border-[#1F2937] shadow-xl space-y-4">
              <div className="flex flex-wrap items-center justify-between gap-3 pb-3 border-b border-[#1F2937]">
                <div className="flex items-center gap-2">
                  <button
                    type="button"
                    data-testid="tab-overlay"
                    onClick={() => setWorkspaceTab('overlay')}
                    className={`px-3 py-1.5 rounded-xl text-xs font-bold flex items-center gap-1.5 ${
                      workspaceTab === 'overlay'
                        ? 'bg-[#14B8A6] text-white'
                        : 'bg-[#182232] text-[#94A3B8] hover:text-white'
                    }`}
                  >
                    <Layers className="w-3.5 h-3.5" />
                    <span>Polygon Overlay</span>
                  </button>
                  <button
                    type="button"
                    data-testid="tab-artifacts"
                    onClick={() => setWorkspaceTab('artifacts')}
                    className={`px-3 py-1.5 rounded-xl text-xs font-bold flex items-center gap-1.5 ${
                      workspaceTab === 'artifacts'
                        ? 'bg-[#14B8A6] text-white'
                        : 'bg-[#182232] text-[#94A3B8] hover:text-white'
                    }`}
                  >
                    <ImageIcon className="w-3.5 h-3.5" />
                    <span>Evidence Artifacts</span>
                  </button>
                  <button
                    type="button"
                    data-testid="tab-video"
                    onClick={() => setWorkspaceTab('video')}
                    className={`px-3 py-1.5 rounded-xl text-xs font-bold flex items-center gap-1.5 ${
                      workspaceTab === 'video'
                        ? 'bg-[#14B8A6] text-white'
                        : 'bg-[#182232] text-[#94A3B8] hover:text-white'
                    }`}
                  >
                    <Film className="w-3.5 h-3.5" />
                    <span>Inspection Video</span>
                  </button>
                </div>

                <span className="text-[10px] font-mono text-[#94A3B8]">
                  SHA-256: {activeJob.video.sha256.slice(0, 12)}...
                </span>
              </div>

              {workspaceTab === 'overlay' && (
                <div className="space-y-3">
                  <SpaceDiscoveryCanvas
                    imageUrl={repFrameBlobUrl}
                    frameWidth={activeJob.video.width}
                    frameHeight={activeJob.video.height}
                    candidates={candidates}
                    visibleCandidateIds={visibleIdSet}
                    localDecisions={localDecisions}
                    selectedCandidateId={selectedCandidateId}
                    isEditingVertices={isEditingVertices}
                    onSelectCandidate={(cid) => {
                      setSelectedCandidateId(cid);
                      setIsEditingVertices(false);
                      setServerGeoValidation(null);
                    }}
                    onChangeVertices={handleVerticesLiveChange}
                    onCommitVertices={handleVerticesCommit}
                  />
                  <div className="flex flex-wrap items-center justify-between gap-2 text-[11px] text-[#94A3B8]">
                    <span>
                      Click any polygon to inspect boundaries or drag handles in Edit mode.
                    </span>
                    <div className="flex items-center gap-3 font-mono text-[10px]">
                      <span className="text-emerald-400">■ Accepted</span>
                      <span className="text-teal-400">■ Corrected</span>
                      <span className="text-amber-400">■ Needs Review</span>
                      <span className="text-rose-400">■ Rejected</span>
                    </div>
                  </div>
                </div>
              )}

              {workspaceTab === 'artifacts' && (
                <div className="space-y-3">
                  <div className="flex flex-wrap gap-1.5">
                    {ARTIFACT_TABS.map((tab) => (
                      <button
                        key={tab.key}
                        type="button"
                        onClick={() => setActiveArtifactKey(tab.key)}
                        className={`px-2.5 py-1 rounded-lg text-[11px] font-semibold ${
                          activeArtifactKey === tab.key
                            ? 'bg-[#14B8A6] text-white'
                            : 'bg-[#101722] text-[#94A3B8] border border-[#1F2937]'
                        }`}
                      >
                        {tab.label}
                      </button>
                    ))}
                  </div>
                  <div
                    className="rounded-2xl overflow-hidden border border-[#1F2937] bg-[#0B0F17]"
                    style={{ aspectRatio: `${activeJob.video.width} / ${activeJob.video.height}` }}
                  >
                    {artifactBlobUrls[activeArtifactKey] ? (
                      <img
                        src={artifactBlobUrls[activeArtifactKey]}
                        alt={`Discovery artifact ${activeArtifactKey}`}
                        className="w-full h-full object-contain"
                      />
                    ) : (
                      <div className="h-full flex items-center justify-center text-xs text-[#94A3B8]">
                        Artifact image not available yet.
                      </div>
                    )}
                  </div>
                </div>
              )}

              {workspaceTab === 'video' && (
                <div className="space-y-3">
                  <div className="px-3 py-2 rounded-xl bg-[#101722] border border-[#1F2937] text-[11px] text-[#94A3B8] flex items-center justify-between">
                    <span>
                      Video playback is for candidate boundary inspection only (no live occupancy updates in this phase).
                    </span>
                    <button
                      type="button"
                      onClick={() => {
                        if (!videoRef.current) return;
                        if (videoRef.current.paused) {
                          videoRef.current.play().catch(() => {});
                          setIsVideoPlaying(true);
                        } else {
                          videoRef.current.pause();
                          setIsVideoPlaying(false);
                        }
                      }}
                      className="px-2.5 py-1 rounded-lg bg-[#182232] text-white text-[11px] font-bold flex items-center gap-1"
                    >
                      {isVideoPlaying ? <Pause className="w-3 h-3" /> : <Play className="w-3 h-3" />}
                      <span>{isVideoPlaying ? 'Pause' : 'Play'}</span>
                    </button>
                  </div>
                  {videoBlobUrl ? (
                    <video
                      ref={videoRef}
                      data-testid="inspection-video-player"
                      src={videoBlobUrl}
                      controls
                      onPlay={() => setIsVideoPlaying(true)}
                      onPause={() => setIsVideoPlaying(false)}
                      className="w-full rounded-2xl border border-[#1F2937] bg-black"
                      style={{ aspectRatio: `${activeJob.video.width} / ${activeJob.video.height}` }}
                    />
                  ) : (
                    <div className="py-12 text-center text-xs text-[#94A3B8]">
                      Loading protected inspection stream...
                    </div>
                  )}
                </div>
              )}
            </div>

            {/* Right Column: Candidate Filter, List, Inspector & Admin Actions */}
            <div className="bg-[#131A26] rounded-3xl p-5 border border-[#1F2937] shadow-xl flex flex-col justify-between space-y-4">
              <div className="space-y-3">
                <div className="flex items-center justify-between">
                  <h3 className="text-sm font-extrabold text-white flex items-center gap-1.5">
                    <Filter className="w-4 h-4 text-[#14B8A6]" />
                    <span>3. Candidate Review</span>
                  </h3>
                  <span className="text-[11px] font-mono text-[#94A3B8]">
                    Showing {filteredCandidates.length}/{candidates.length}
                  </span>
                </div>

                {/* Filter Buttons */}
                <div className="flex flex-wrap gap-1.5">
                  {(['ALL', 'PROPOSED', 'NEEDS_REVIEW', 'ACCEPTED', 'REJECTED'] as StatusFilter[]).map(
                    (flt) => (
                      <button
                        key={flt}
                        type="button"
                        data-testid={`filter-${flt}`}
                        onClick={() => setStatusFilter(flt)}
                        className={`px-2.5 py-1 rounded-lg text-[10px] font-bold transition-colors ${
                          statusFilter === flt
                            ? 'bg-[#14B8A6] text-white'
                            : 'bg-[#101722] border border-[#1F2937] text-[#94A3B8] hover:text-white'
                        }`}
                      >
                        {flt.replace('_', ' ')}
                      </button>
                    )
                  )}
                </div>

                {/* Candidate Selector List */}
                <div className="space-y-1.5 max-h-44 overflow-y-auto pr-1">
                  {filteredCandidates.map((c) => {
                    const dec = localDecisions[c.candidate_id]?.decision;
                    const isSel = c.candidate_id === selectedCandidateId;
                    return (
                      <button
                        key={c.candidate_id}
                        type="button"
                        data-testid={`candidate-row-${c.candidate_id}`}
                        onClick={() => {
                          setSelectedCandidateId(c.candidate_id);
                          setIsEditingVertices(false);
                          setServerGeoValidation(null);
                        }}
                        className={`w-full text-left px-3 py-2 rounded-xl border text-xs flex items-center justify-between gap-2 ${
                          isSel
                            ? 'bg-[#182232] border-[#14B8A6]'
                            : 'bg-[#101722] border-[#1F2937] hover:border-[#334155]'
                        }`}
                      >
                        <div>
                          <div className="font-bold text-white flex items-center gap-1.5">
                            <span>{c.candidate_id}</span>
                            <span className="text-[10px] font-mono text-[#94A3B8]">
                              {c.row_id}
                            </span>
                          </div>
                          <div className="text-[10px] text-[#94A3B8]">
                            Heuristic score: {c.proposal_score.toFixed(2)} • {c.visibility}
                          </div>
                        </div>
                        <span className="text-[10px] font-mono px-2 py-0.5 rounded-full bg-[#131A26] border border-[#1F2937] text-white shrink-0">
                          {dec ? dec : `AI:${c.status}`}
                        </span>
                      </button>
                    );
                  })}
                </div>
              </div>

              {/* Selected Candidate Inspector & Edit Controls */}
              {selectedCandidate && (
                <div
                  data-testid="selected-candidate-inspector"
                  className="p-4 rounded-2xl bg-[#101722] border border-[#1F2937] space-y-3"
                >
                  <div className="flex items-center justify-between">
                    <div>
                      <div className="text-xs font-extrabold text-white">
                        {selectedCandidate.candidate_id}
                      </div>
                      <div className="text-[10px] text-[#94A3B8]">
                        AI Status: <strong>{selectedCandidate.status}</strong> • Decision:{' '}
                        <strong data-testid="selected-candidate-decision">
                          {selectedDecision?.decision || 'UNREVIEWED'}
                        </strong>
                      </div>
                    </div>
                    <div className="text-right">
                      <div className="text-xs font-mono font-bold text-[#14B8A6]">
                        {selectedCandidate.proposal_score.toFixed(3)}
                      </div>
                      <div className="text-[9px] text-[#64748B]">Heuristic score</div>
                    </div>
                  </div>

                  {/* Metadata & Boundary Quality */}
                  <div className="grid grid-cols-2 gap-2 text-[10px] text-[#94A3B8] bg-[#131A26] p-2.5 rounded-xl border border-[#1F2937]">
                    <div>Visibility: <strong className="text-white">{selectedCandidate.visibility}</strong></div>
                    <div>Quality: <strong className="text-white">{selectedCandidate.boundary_quality}</strong></div>
                    <div>AI Geometry: <strong className={selectedCandidate.geometry_valid ? 'text-emerald-400' : 'text-red-400'}>{selectedCandidate.geometry_valid ? 'Valid' : 'Invalid'}</strong></div>
                    <div>Area (norm): <strong className="text-white">{selectedCandidate.area_norm.toFixed(4)}</strong></div>
                  </div>

                  {selectedCandidate.review_reasons.length > 0 && (
                    <div className="text-[10px] text-amber-300 bg-amber-950/30 border border-amber-500/20 rounded-xl p-2">
                      Notes: {selectedCandidate.review_reasons.join(', ')}
                    </div>
                  )}

                  {/* Evidence Timestamps for Video Seeking */}
                  {selectedCandidate.evidence_timestamps.length > 0 && (
                    <div className="space-y-1">
                      <div className="text-[10px] font-bold uppercase text-[#94A3B8] flex items-center gap-1">
                        <Clock className="w-3 h-3 text-[#14B8A6]" />
                        <span>Evidence Timestamps (Seek Video)</span>
                      </div>
                      <div className="flex flex-wrap gap-1">
                        {selectedCandidate.evidence_timestamps.slice(0, 6).map((ts) => (
                          <button
                            key={ts}
                            type="button"
                            onClick={() => seekInspectionVideo(ts)}
                            className="px-2 py-0.5 rounded-md bg-[#182232] hover:bg-[#14B8A6] text-[10px] font-mono text-white transition-colors"
                          >
                            @{ts.toFixed(2)}s
                          </button>
                        ))}
                      </div>
                    </div>
                  )}

                  {/* Vertex Coordinate Editor + Real-Time Validation */}
                  {isEditingVertices && (
                    <div
                      data-testid="vertex-editor-panel"
                      className="p-2.5 rounded-xl bg-[#131A26] border border-[#14B8A6]/40 space-y-2"
                    >
                      <div className="text-[10px] font-bold text-[#2DD4BF]">
                        Vertex Coordinates (Normalized 0.000–1.000)
                      </div>
                      <div className="space-y-1.5">
                        {activePolygonForSelected.map((pt, idx) => (
                          <div key={idx} className="flex items-center gap-1.5 text-[10px]">
                            <span className="font-mono text-[#94A3B8] w-6">V{idx + 1}</span>
                            <input
                              type="number"
                              step="0.01"
                              min="0"
                              max="1"
                              aria-label={`Vertex ${idx + 1} X`}
                              data-testid={`vertex-input-x-${idx}`}
                              value={pt[0]}
                              onChange={(e) => {
                                const val = Number(e.target.value);
                                const next = activePolygonForSelected.map((v, i) =>
                                  i === idx ? [val, v[1]] : v
                                );
                                handleVerticesLiveChange(selectedCandidate.candidate_id, next);
                              }}
                              className="w-20 px-2 py-1 rounded bg-[#0B0F17] border border-[#1F2937] font-mono text-white"
                            />
                            <input
                              type="number"
                              step="0.01"
                              min="0"
                              max="1"
                              aria-label={`Vertex ${idx + 1} Y`}
                              data-testid={`vertex-input-y-${idx}`}
                              value={pt[1]}
                              onChange={(e) => {
                                const val = Number(e.target.value);
                                const next = activePolygonForSelected.map((v, i) =>
                                  i === idx ? [v[0], val] : v
                                );
                                handleVerticesLiveChange(selectedCandidate.candidate_id, next);
                              }}
                              className="w-20 px-2 py-1 rounded bg-[#0B0F17] border border-[#1F2937] font-mono text-white"
                            />
                          </div>
                        ))}
                      </div>

                      {!clientPolyCheck.valid && (
                        <div
                          data-testid="invalid-polygon-feedback"
                          className="p-2 rounded-lg bg-red-950/60 border border-red-500/40 text-[10px] font-bold text-red-200"
                        >
                          Invalid polygon geometry: {clientPolyCheck.reason}
                        </div>
                      )}

                      {serverGeoValidation && !serverGeoValidation.valid && (
                        <div className="p-2 rounded-lg bg-red-950/60 border border-red-500/40 text-[10px] font-bold text-red-200">
                          Server rejected geometry: {serverGeoValidation.reason}
                        </div>
                      )}

                      <div className="flex flex-wrap gap-1.5 pt-1">
                        <button
                          type="button"
                          data-testid="apply-edit-btn"
                          disabled={!clientPolyCheck.valid}
                          onClick={() =>
                            applyCandidateDecision(selectedCandidate, 'CORRECTED_AND_ACCEPTED', {
                              polygonNorm: activePolygonForSelected,
                              note: 'Vertices adjusted and validated',
                            })
                          }
                          className="px-2.5 py-1.5 rounded-lg bg-[#14B8A6] disabled:opacity-40 text-[11px] font-bold text-white"
                        >
                          Save Corrected Polygon
                        </button>
                        <button
                          type="button"
                          onClick={() => handleResetPolygonToOriginal(selectedCandidate)}
                          className="px-2.5 py-1.5 rounded-lg bg-[#182232] border border-[#1F2937] text-[11px] font-bold text-[#94A3B8] hover:text-white flex items-center gap-1"
                        >
                          <RotateCcw className="w-3 h-3" />
                          <span>Reset</span>
                        </button>
                      </div>
                    </div>
                  )}

                  {/* Admin Decision Buttons */}
                  <div className="grid grid-cols-2 gap-2">
                    <button
                      type="button"
                      data-testid="action-accept-btn"
                      onClick={() => applyCandidateDecision(selectedCandidate, 'ACCEPTED')}
                      className="px-3 py-2 rounded-xl bg-emerald-600/80 hover:bg-emerald-600 text-xs font-bold text-white flex items-center justify-center gap-1.5"
                    >
                      <Check className="w-3.5 h-3.5" />
                      <span>Accept</span>
                    </button>

                    <button
                      type="button"
                      data-testid="action-edit-btn"
                      onClick={() => setIsEditingVertices((v) => !v)}
                      className={`px-3 py-2 rounded-xl border text-xs font-bold flex items-center justify-center gap-1.5 ${
                        isEditingVertices
                          ? 'bg-[#14B8A6] border-[#14B8A6] text-white'
                          : 'bg-[#182232] border-[#1F2937] text-white hover:border-[#14B8A6]'
                      }`}
                    >
                      <Edit3 className="w-3.5 h-3.5" />
                      <span>{isEditingVertices ? 'Done Editing' : 'Edit'}</span>
                    </button>

                    <button
                      type="button"
                      data-testid="action-needs-review-btn"
                      onClick={() =>
                        applyCandidateDecision(selectedCandidate, 'NEEDS_REVIEW', {
                          note: 'Kept pending further verification',
                        })
                      }
                      className="px-3 py-2 rounded-xl bg-amber-950/60 hover:bg-amber-900/60 border border-amber-500/40 text-xs font-bold text-amber-200 flex items-center justify-center gap-1.5"
                    >
                      <HelpCircle className="w-3.5 h-3.5" />
                      <span>Needs Review</span>
                    </button>

                    <button
                      type="button"
                      data-testid="action-reject-btn"
                      onClick={() => applyCandidateDecision(selectedCandidate, 'REJECTED')}
                      className="px-3 py-2 rounded-xl bg-red-950/60 hover:bg-red-900/60 border border-red-500/40 text-xs font-bold text-red-200 flex items-center justify-center gap-1.5"
                    >
                      <XCircle className="w-3.5 h-3.5" />
                      <span>Reject</span>
                    </button>
                  </div>

                  <input
                    type="text"
                    value={rejectReasonInput}
                    onChange={(e) => setRejectReasonInput(e.target.value)}
                    placeholder="Optional rejection/review reason..."
                    className="w-full px-3 py-1.5 rounded-xl bg-[#131A26] border border-[#1F2937] text-[11px] text-white placeholder-[#64748B]"
                  />
                </div>
              )}

              {/* Draft Save Bar */}
              <div className="pt-3 border-t border-[#1F2937] space-y-2.5">
                <input
                  type="text"
                  value={draftNotes}
                  onChange={(e) => setDraftNotes(e.target.value)}
                  placeholder="Optional draft layout note..."
                  className="w-full px-3 py-2 rounded-xl bg-[#101722] border border-[#1F2937] text-xs text-white placeholder-[#64748B]"
                />
                <button
                  type="button"
                  data-testid="save-draft-btn"
                  disabled={
                    saveDraftMutation.isPending ||
                    (activeJob.status !== 'REVIEW_REQUIRED' && activeJob.status !== 'COMPLETED')
                  }
                  onClick={() => saveDraftMutation.mutate()}
                  className="w-full py-2.5 px-4 rounded-xl bg-[#14B8A6] hover:bg-[#0D9488] disabled:opacity-45 text-xs font-bold text-white flex items-center justify-center gap-2 shadow-lg shadow-teal-500/20"
                >
                  {saveDraftMutation.isPending ? (
                    <Loader2 className="w-4 h-4 animate-spin" />
                  ) : (
                    <Save className="w-4 h-4" />
                  )}
                  <span>Save Draft Parking Layout</span>
                </button>

                {draftFeedback && (
                  <div
                    data-testid="draft-feedback-banner"
                    className={`p-3 rounded-xl border text-[11px] flex items-start gap-2 ${
                      draftFeedback.type === 'success'
                        ? 'bg-emerald-950/60 border-emerald-500/40 text-emerald-200'
                        : 'bg-red-950/60 border-red-500/40 text-red-200'
                    }`}
                  >
                    {draftFeedback.type === 'success' ? (
                      <CheckCircle2 className="w-4 h-4 text-emerald-400 shrink-0 mt-0.5" />
                    ) : (
                      <AlertTriangle className="w-4 h-4 text-red-400 shrink-0 mt-0.5" />
                    )}
                    <span>{draftFeedback.text}</span>
                  </div>
                )}
              </div>
            </div>
          </div>

          {/* Saved Draft Retrieval Summary Panel */}
          {savedDraft && (
            <div
              data-testid="saved-draft-panel"
              className="bg-[#131A26] rounded-3xl p-6 border border-emerald-500/30 shadow-xl space-y-4"
            >
              <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-2">
                <div>
                  <span className="text-[10px] font-mono uppercase tracking-wider text-emerald-400 font-bold">
                    Isolated Draft Layout Saved (Non-Production)
                  </span>
                  <h3 className="text-base font-extrabold text-white mt-0.5">
                    Draft {savedDraft.draft_id} • {savedDraft.approved_bays.length} Approved Draft Bays
                  </h3>
                </div>
                <div className="text-[11px] font-mono text-[#94A3B8]">
                  Reviewer: {savedDraft.reviewer.email} • SHA: {savedDraft.source_video_sha256.slice(0, 12)}...
                </div>
              </div>

              {savedDraft.approved_bays.length === 0 ? (
                <div className="text-xs text-[#94A3B8]">
                  No candidates were approved into draft bays yet. Accept candidates above and save again.
                </div>
              ) : (
                <div className="overflow-x-auto">
                  <table className="w-full text-left text-xs">
                    <thead>
                      <tr className="text-[10px] font-mono uppercase text-[#94A3B8] border-b border-[#1F2937]">
                        <th className="py-2 pr-4">Draft Slot ID</th>
                        <th className="py-2 pr-4">Source Candidate</th>
                        <th className="py-2 pr-4">Decision</th>
                        <th className="py-2 pr-4">Geometry</th>
                        <th className="py-2 pr-4">Production Slot</th>
                      </tr>
                    </thead>
                    <tbody className="divide-y divide-[#1F2937]/60">
                      {savedDraft.approved_bays.map((bay) => (
                        <tr key={bay.candidate_id}>
                          <td className="py-2 pr-4 font-mono font-bold text-[#2DD4BF]">
                            {bay.draft_slot_id}
                          </td>
                          <td className="py-2 pr-4 font-mono text-white">{bay.candidate_id}</td>
                          <td className="py-2 pr-4 text-emerald-300">{bay.decision}</td>
                          <td className="py-2 pr-4 text-emerald-400">
                            {bay.geometry_validation.valid ? 'Valid' : 'Invalid'}
                          </td>
                          <td className="py-2 pr-4 font-mono text-[#94A3B8]">
                            None (Draft Isolated)
                          </td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              )}
            </div>
          )}

          {/* Synchronized Occupancy Playback Section (for Saved Drafts) */}
          {activeJob && savedDraft && (
            <OccupancyPlaybackPanel
              job={activeJob}
              savedDraft={savedDraft}
              completedJobs={jobsList.filter((j) => j.status === 'COMPLETED' && Boolean(j.draft_summary))}
              onSelectJob={(jid) => setActiveJobId(jid)}
              videoBlobUrl={videoBlobUrl}
              mallScope={mallScope}
              discoveryApi={discoveryApi}
              onSessionExpired={handleApiError}
            />
          )}
        </div>
      )}
    </div>
  );
};
