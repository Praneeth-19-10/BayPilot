export type DiscoveryJobStatus =
  | 'UPLOADED'
  | 'QUEUED'
  | 'ANALYZING'
  | 'REVIEW_REQUIRED'
  | 'COMPLETED'
  | 'FAILED'
  | 'CANCELLED';

export type CandidateStatus = 'PROPOSED' | 'NEEDS_REVIEW' | 'REJECTED';

export type AdminDecision =
  | 'ACCEPTED'
  | 'CORRECTED_AND_ACCEPTED'
  | 'NEEDS_REVIEW'
  | 'REJECTED';

export interface DiscoveryConfig {
  max_upload_mb: number;
  max_upload_bytes: number;
  max_duration_seconds: number;
  max_concurrent_jobs: number;
  allowed_extensions: string[];
  lifecycle_states: DiscoveryJobStatus[];
  score_method: string;
  prototype_disclaimer: string;
}

export interface DiscoveryVideoMeta {
  original_filename: string;
  format: string;
  size_bytes: number;
  sha256: string;
  width: number;
  height: number;
  fps: number;
  frame_count: number;
  duration_seconds: number;
}

export interface DiscoveryCandidate {
  candidate_id: string;
  row_id: string;
  polygon_norm: number[][];
  polygon_px: number[][];
  area_px: number;
  area_norm: number;
  geometry_valid: boolean;
  geometry_reason?: string | null;
  visibility: string;
  boundary_quality: string;
  evidence_timestamps: number[];
  proposal_score: number;
  score_method: string;
  status: CandidateStatus;
  edge_support: Record<string, number>;
  review_reasons: string[];
}

export interface DiscoverySummary {
  total_candidates: number;
  proposed_count: number;
  needs_review_count: number;
  rejected_count: number;
  geometry_valid_count: number;
  raw_line_segments: number;
  diagonal_rails_grouped: number;
  spine_lines_detected: number;
}

export interface DiscoveryDraftSummaryMeta {
  draft_id: string;
  approved_count: number;
  rejected_count: number;
  pending_count: number;
  reviewed_at: string;
  reviewer_email?: string | null;
  is_production_mapping: boolean;
}

export interface DiscoveryJob {
  job_id: string;
  status: DiscoveryJobStatus;
  stage_label?: string | null;
  progress_pct: number;
  cancel_requested: boolean;
  duplicate_reused: boolean;
  mall_id?: number | null;
  mall_name?: string | null;
  floor_id?: number | null;
  floor_code?: string | null;
  floor_name?: string | null;
  video: DiscoveryVideoMeta;
  video_url: string;
  discovery_summary?: DiscoverySummary | null;
  rows: Array<{
    row_id: string;
    dominant_angle_deg: number;
    rail_count: number;
    typical_bay_pitch_px: number;
    y_band: number[];
  }>;
  temporal_sampling?: {
    sampled_frames_count: number;
    timestamps_seconds: number[];
  } | null;
  score_method: string;
  prototype_disclaimer: string;
  artifact_urls: Record<string, string>;
  draft_summary?: DiscoveryDraftSummaryMeta | null;
  error_message?: string | null;
  created_at: string;
  updated_at: string;
  completed_at?: string | null;
  candidates?: DiscoveryCandidate[];
}

export interface PolygonValidationResult {
  valid: boolean;
  reason?: string | null;
  normalized_polygon?: number[][] | null;
}

export interface DraftDecisionInput {
  candidate_id: string;
  decision: AdminDecision;
  corrected_polygon_norm?: number[][] | null;
  note?: string | null;
}

export interface DraftDecisionRecord {
  candidate_id: string;
  draft_slot_id?: string;
  row_id?: string | null;
  ai_original_status?: CandidateStatus;
  proposal_score?: number;
  score_method?: string;
  decision: AdminDecision;
  original_polygon_norm: number[][];
  corrected_polygon_norm?: number[][] | null;
  active_polygon_norm: number[][];
  geometry_validation: {
    valid: boolean;
    reason?: string | null;
  };
  note?: string | null;
  review_timestamp: string;
  reviewer_id: number;
  reviewer_email: string;
  is_production_mapping?: boolean;
}

export interface SavedDraftLayout {
  schema_version: string;
  draft_id: string;
  job_id: string;
  is_production_mapping: boolean;
  creates_production_slots: boolean;
  source_video_sha256: string;
  frame_dimensions: {
    width: number;
    height: number;
  };
  facility_context: {
    mall_id?: number | null;
    mall_name?: string | null;
    floor_id?: number | null;
    floor_code?: string | null;
    floor_name?: string | null;
  };
  reviewed_at: string;
  reviewer: {
    user_id: number;
    email: string;
  };
  notes?: string | null;
  summary_counts: {
    total_candidates: number;
    ai_proposed_count: number;
    accepted_count: number;
    corrected_and_accepted_count: number;
    approved_total_count: number;
    needs_review_count: number;
    rejected_count: number;
  };
  approved_bays: DraftDecisionRecord[];
  rejected_entries: DraftDecisionRecord[];
  pending_entries: DraftDecisionRecord[];
  decisions: DraftDecisionRecord[];
}

export type OccupancyReplayStatus =
  | 'QUEUED'
  | 'ANALYZING'
  | 'READY'
  | 'FAILED'
  | 'CANCELLED';

export type OccupancyStateValue = 'UNKNOWN' | 'AVAILABLE' | 'OCCUPIED';

export interface TriggeringDetection {
  class: string;
  confidence: number;
  box: number[];
  norm_box: number[];
}

export interface OccupancySpaceSnapshot {
  draft_space_id: string;
  source_candidate_id?: string | null;
  occupancy_state: OccupancyStateValue;
  confidence?: number | null;
  last_transition_timestamp?: number | null;
  transition_reason: string;
  triggering_detection?: TriggeringDetection | null;
}

export interface OccupancySummaryCounts {
  total_approved: number;
  available: number;
  occupied: number;
  unknown: number;
}

export interface OccupancyTimelineSnapshot {
  frame_index: number;
  sampled_index: number;
  timestamp_seconds: number;
  detection_status: string;
  reliable_vehicle_count: number;
  uncertain_vehicle_count: number;
  summary_counts: OccupancySummaryCounts;
  states: Record<string, OccupancySpaceSnapshot>;
}

export interface OccupancyTransitionEvent {
  draft_space_id: string;
  source_candidate_id?: string | null;
  timestamp_seconds: number;
  frame_index: number;
  previous_state: OccupancyStateValue;
  new_state: OccupancyStateValue;
  detection_status: string;
  confidence?: number | null;
  triggering_detection?: TriggeringDetection | null;
  transition_reason: string;
}

export interface OccupancyReplayJob {
  replay_id: string;
  job_id: string;
  draft_id?: string | null;
  source_type: 'UPLOADED_VIDEO_REPLAY';
  is_live_cctv: boolean;
  status: OccupancyReplayStatus;
  stage_label?: string | null;
  progress_pct: number;
  frames_processed: number;
  total_sampled_frames: number;
  cancel_requested: boolean;
  duplicate_reused: boolean;
  processing_fps: number;
  approved_spaces_count: number;
  transition_count: number;
  latest_snapshot?: OccupancyTimelineSnapshot | null;
  performance_metrics?: {
    frames_processed?: number;
    total_processing_seconds?: number;
    processing_fps?: number;
    avg_inference_latency_ms?: number;
    peak_traced_memory_mb?: number;
    note?: string;
  } | null;
  error_message?: string | null;
  created_at: string;
  updated_at: string;
  completed_at?: string | null;
}

export interface ApprovedReplaySpace {
  draft_space_id: string;
  source_candidate_id?: string | null;
  decision: AdminDecision;
  polygon_norm: number[][];
}

export interface OccupancyReplayTimeline {
  schema_version: string;
  source_type: 'UPLOADED_VIDEO_REPLAY';
  is_live_cctv: boolean;
  is_production_mapping: boolean;
  creates_production_events: boolean;
  job_id: string;
  draft_id: string;
  video: {
    filename: string;
    sha256: string;
    width: number;
    height: number;
    fps: number;
    total_frames: number;
    duration_seconds: number;
    sample_every_n_frames: number;
    effective_sampled_fps: number;
  };
  detector_config: {
    model_name: string;
    model_sha256?: string | null;
    detection_mode: string;
    confidence_threshold: number;
    low_confidence_floor: number;
    confirmation_threshold: number;
    min_overlap_ratio: number;
    unknown_threshold: number;
  };
  approved_spaces: ApprovedReplaySpace[];
  initial_states: Record<string, OccupancySpaceSnapshot>;
  latest_snapshot: OccupancyTimelineSnapshot;
  snapshots: OccupancyTimelineSnapshot[];
  transitions: OccupancyTransitionEvent[];
  performance_metrics: {
    frames_processed: number;
    total_processing_seconds: number;
    processing_fps: number;
    avg_inference_latency_ms: number;
    peak_traced_memory_mb: number;
    note?: string;
  };
}

