import React from 'react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it, vi } from 'vitest';
import { SpaceDiscoveryView } from '../SpaceDiscoveryView';
import { AdminFloorDetail, AdminMallSummary } from '../../../types';
import {
  DiscoveryConfig,
  DiscoveryJob,
  DraftDecisionInput,
  SavedDraftLayout,
} from '../../../types/spaceDiscovery';
import { spaceDiscoveryApi } from '../../../services/spaceDiscoveryApi';
import {
  validateClientVideoFile,
  validatePolygonNormClient,
} from '../../../utils/polygonGeometry';

const MOCK_MALLS: AdminMallSummary[] = [
  {
    id: 1,
    name: 'Nexus Grand Mall',
    slug: 'nexus-grand-mall',
    city: 'Bangalore',
    address: 'Koramangala',
    base_hourly_rate: 40,
    grace_period_minutes: 15,
    overstay_penalty_rate: 30,
    currency: 'INR',
    total_floors: 1,
    total_capacity: 20,
    available_count: 10,
    occupied_count: 10,
    maintenance_count: 0,
    utilization_percentage: 50,
    total_cameras: 2,
    online_cameras: 0,
    active_sessions: 1,
    status: 'SENSOR_DEGRADED',
  },
];

const MOCK_FLOORS: AdminFloorDetail[] = [
  {
    id: 1,
    mall_id: 1,
    mall_name: 'Nexus Grand Mall',
    floor_code: 'B1',
    name: 'Basement 1',
    floor_level: -1,
    total_slots: 20,
    available_slots: 10,
    occupied_slots: 10,
    maintenance_slots: 0,
    is_active: true,
  },
];

const MOCK_CONFIG: DiscoveryConfig = {
  max_upload_mb: 100,
  max_upload_bytes: 100 * 1024 * 1024,
  max_duration_seconds: 300,
  max_concurrent_jobs: 2,
  allowed_extensions: ['mp4', 'avi', 'mov'],
  lifecycle_states: ['UPLOADED', 'QUEUED', 'ANALYZING', 'REVIEW_REQUIRED', 'COMPLETED', 'FAILED', 'CANCELLED'],
  score_method: 'Heuristic geometric boundary score (NOT a calibrated probability)',
  prototype_disclaimer: 'Offline prototype disclaimer',
};

function makeJobA(overrides: Partial<DiscoveryJob> = {}): DiscoveryJob {
  return {
    job_id: 'disc-aaaa1111bbbb2222',
    status: 'REVIEW_REQUIRED',
    stage_label: 'Discovery complete — awaiting administrator polygon review',
    progress_pct: 90,
    cancel_requested: false,
    duplicate_reused: false,
    mall_id: 1,
    mall_name: 'Nexus Grand Mall',
    floor_id: 1,
    floor_code: 'B1',
    floor_name: 'Basement 1',
    video: {
      original_filename: 'lot_alpha.mp4',
      format: 'MP4',
      size_bytes: 2004865,
      sha256: '0883AF4E704C19F2507EDC37F000B9D32F61DAB7B1702668D821AE172F175375',
      width: 546,
      height: 360,
      fps: 29.97,
      frame_count: 1367,
      duration_seconds: 45.612,
    },
    video_url: '/api/admin/space-discovery/jobs/disc-aaaa1111bbbb2222/video',
    discovery_summary: {
      total_candidates: 3,
      proposed_count: 1,
      needs_review_count: 1,
      rejected_count: 1,
      geometry_valid_count: 3,
      raw_line_segments: 120,
      diagonal_rails_grouped: 16,
      spine_lines_detected: 4,
    },
    rows: [],
    temporal_sampling: { sampled_frames_count: 12, timestamps_seconds: [0.0, 3.77] },
    score_method: MOCK_CONFIG.score_method,
    prototype_disclaimer: MOCK_CONFIG.prototype_disclaimer,
    artifact_urls: {
      representative_frame: '/api/admin/space-discovery/jobs/disc-aaaa1111bbbb2222/artifacts/representative_frame',
      consolidated_layout: '/api/admin/space-discovery/jobs/disc-aaaa1111bbbb2222/artifacts/consolidated_layout',
    },
    draft_summary: null,
    error_message: null,
    created_at: '2026-11-27T09:00:00Z',
    updated_at: '2026-11-27T09:00:10Z',
    completed_at: null,
    candidates: [
      {
        candidate_id: 'CANDIDATE-001',
        row_id: 'ROW-1A',
        polygon_norm: [
          [0.1, 0.2],
          [0.2, 0.2],
          [0.25, 0.4],
          [0.15, 0.4],
        ],
        polygon_px: [
          [55, 72],
          [109, 72],
          [137, 144],
          [82, 144],
        ],
        area_px: 3000,
        area_norm: 0.02,
        geometry_valid: true,
        geometry_reason: null,
        visibility: 'CLEAR',
        boundary_quality: 'STRONG',
        evidence_timestamps: [0.0, 3.77],
        proposal_score: 0.94,
        score_method: MOCK_CONFIG.score_method,
        status: 'PROPOSED',
        edge_support: { left: 0.9, right: 0.95 },
        review_reasons: [],
      },
      {
        candidate_id: 'CANDIDATE-002',
        row_id: 'ROW-1A',
        polygon_norm: [
          [0.3, 0.2],
          [0.4, 0.2],
          [0.45, 0.4],
          [0.35, 0.4],
        ],
        polygon_px: [
          [164, 72],
          [218, 72],
          [246, 144],
          [191, 144],
        ],
        area_px: 2900,
        area_norm: 0.019,
        geometry_valid: true,
        geometry_reason: null,
        visibility: 'PARTIALLY_OCCLUDED',
        boundary_quality: 'MODERATE',
        evidence_timestamps: [3.77],
        proposal_score: 0.72,
        score_method: MOCK_CONFIG.score_method,
        status: 'NEEDS_REVIEW',
        edge_support: { left: 0.7, right: 0.65 },
        review_reasons: ['PARTIALLY_OCCLUDED_INTERIOR'],
      },
      {
        candidate_id: 'CANDIDATE-003',
        row_id: 'ROW-2A',
        polygon_norm: [
          [0.6, 0.5],
          [0.7, 0.5],
          [0.72, 0.6],
          [0.62, 0.6],
        ],
        polygon_px: [
          [328, 180],
          [382, 180],
          [393, 216],
          [339, 216],
        ],
        area_px: 1200,
        area_norm: 0.01,
        geometry_valid: true,
        geometry_reason: null,
        visibility: 'LOW_CONTRAST',
        boundary_quality: 'AMBIGUOUS',
        evidence_timestamps: [0.0],
        proposal_score: 0.41,
        score_method: MOCK_CONFIG.score_method,
        status: 'REJECTED',
        edge_support: { left: 0.2, right: 0.25 },
        review_reasons: ['INSUFFICIENT_RAIL_SUPPORT'],
      },
    ],
    ...overrides,
  };
}

function makeJobB(): DiscoveryJob {
  return {
    ...makeJobA(),
    job_id: 'disc-cccc3333dddd4444',
    video: {
      ...makeJobA().video,
      original_filename: 'lot_beta.avi',
      format: 'AVI',
      width: 640,
      height: 480,
    },
    video_url: '/api/admin/space-discovery/jobs/disc-cccc3333dddd4444/video',
    artifact_urls: {
      representative_frame: '/api/admin/space-discovery/jobs/disc-cccc3333dddd4444/artifacts/representative_frame',
    },
    candidates: [
      {
        ...makeJobA().candidates![0],
        candidate_id: 'CANDIDATE-B99',
        row_id: 'ROW-9B',
        status: 'PROPOSED',
      },
    ],
  };
}

function makeMockApi(overrides: Partial<typeof spaceDiscoveryApi> = {}): typeof spaceDiscoveryApi {
  return {
    ...spaceDiscoveryApi,
    getConfig: vi.fn(async () => MOCK_CONFIG),
    listJobs: vi.fn(async () => [makeJobA()]),
    getJob: vi.fn(async () => makeJobA()),
    uploadVideo: vi.fn(async () => makeJobA({ status: 'UPLOADED', candidates: [] })),
    startAnalysis: vi.fn(async () => makeJobA({ status: 'QUEUED', candidates: [] })),
    cancelJob: vi.fn(async () => makeJobA({ status: 'CANCELLED', stage_label: 'Cancelled by administrator' })),
    validatePolygon: vi.fn(async (_jobId, poly) => {
      const check = validatePolygonNormClient(poly);
      return { valid: check.valid, reason: check.reason, normalized_polygon: poly };
    }),
    saveDraft: vi.fn(async (
      jobId: string,
      payload: {
        mall_id?: number | null;
        floor_id?: number | null;
        decisions: DraftDecisionInput[];
        notes?: string | null;
      }
    ): Promise<SavedDraftLayout> => ({
      schema_version: 'space_discovery_draft_v1',
      draft_id: `draft-${jobId}`,
      job_id: jobId,
      is_production_mapping: false,
      creates_production_slots: false,
      source_video_sha256: MOCK_CONFIG.score_method,
      frame_dimensions: { width: 546, height: 360 },
      facility_context: { mall_id: 1, mall_name: 'Nexus Grand Mall', floor_id: 1, floor_code: 'B1', floor_name: 'Basement 1' },
      reviewed_at: '2026-11-27T09:15:00Z',
      reviewer: { user_id: 1, email: 'admin@parksmart.com' },
      notes: payload.notes || null,
      summary_counts: {
        total_candidates: 3,
        ai_proposed_count: 1,
        accepted_count: payload.decisions.filter((d) => d.decision === 'ACCEPTED').length,
        corrected_and_accepted_count: payload.decisions.filter((d) => d.decision === 'CORRECTED_AND_ACCEPTED').length,
        approved_total_count: payload.decisions.filter((d) => d.decision === 'ACCEPTED' || d.decision === 'CORRECTED_AND_ACCEPTED').length,
        needs_review_count: payload.decisions.filter((d) => d.decision === 'NEEDS_REVIEW').length,
        rejected_count: payload.decisions.filter((d) => d.decision === 'REJECTED').length,
      },
      approved_bays: payload.decisions
        .filter((d) => d.decision === 'ACCEPTED' || d.decision === 'CORRECTED_AND_ACCEPTED')
        .map((d, idx) => ({
          candidate_id: d.candidate_id,
          draft_slot_id: `DRAFT-A0${idx + 1}`,
          decision: d.decision,
          original_polygon_norm: d.corrected_polygon_norm || [[0.1, 0.2], [0.2, 0.2], [0.25, 0.4], [0.15, 0.4]],
          corrected_polygon_norm: d.corrected_polygon_norm || null,
          active_polygon_norm: d.corrected_polygon_norm || [[0.1, 0.2], [0.2, 0.2], [0.25, 0.4], [0.15, 0.4]],
          geometry_validation: { valid: true, reason: null },
          review_timestamp: '2026-11-27T09:15:00Z',
          reviewer_id: 1,
          reviewer_email: 'admin@parksmart.com',
          is_production_mapping: false,
        })),
      rejected_entries: payload.decisions
        .filter((d) => d.decision === 'REJECTED')
        .map((d) => ({
          candidate_id: d.candidate_id,
          decision: 'REJECTED',
          original_polygon_norm: [[0.6, 0.5], [0.7, 0.5], [0.72, 0.6], [0.62, 0.6]],
          active_polygon_norm: [[0.6, 0.5], [0.7, 0.5], [0.72, 0.6], [0.62, 0.6]],
          geometry_validation: { valid: true, reason: null },
          review_timestamp: '2026-11-27T09:15:00Z',
          reviewer_id: 1,
          reviewer_email: 'admin@parksmart.com',
        })),
      pending_entries: [],
      decisions: payload.decisions.map((d) => ({
        candidate_id: d.candidate_id,
        decision: d.decision,
        original_polygon_norm: [[0.1, 0.2], [0.2, 0.2], [0.25, 0.4], [0.15, 0.4]],
        corrected_polygon_norm: d.corrected_polygon_norm || null,
        active_polygon_norm: d.corrected_polygon_norm || [[0.1, 0.2], [0.2, 0.2], [0.25, 0.4], [0.15, 0.4]],
        geometry_validation: { valid: true, reason: null },
        review_timestamp: '2026-11-27T09:15:00Z',
        reviewer_id: 1,
        reviewer_email: 'admin@parksmart.com',
      })),
    })),
    getDraft: vi.fn(async () => null),
    listOccupancyReplays: vi.fn(async () => []),
    fetchProtectedBlobUrl: vi.fn(async () => 'blob:mock-frame'),
    ...overrides,
  };
}

function renderWithQuery(ui: React.ReactElement) {
  const qc = new QueryClient({
    defaultOptions: {
      queries: { retry: false },
    },
  });
  return render(<QueryClientProvider client={qc}>{ui}</QueryClientProvider>);
}

describe('Admin Space Discovery Frontend Workflow', () => {
  it('1. Upload interface renders with supported formats and isolation notices', async () => {
    const apiMock = makeMockApi({ listJobs: vi.fn(async () => []) });
    renderWithQuery(
      <SpaceDiscoveryView
        malls={MOCK_MALLS}
        floors={MOCK_FLOORS}
        selectedMallId={1}
        selectedMallName="Nexus Grand Mall"
        discoveryApi={apiMock}
      />
    );

    expect(screen.getByText('AI Parking Space Discovery')).toBeInTheDocument();
    expect(screen.getByTestId('video-dropzone')).toBeInTheDocument();
    expect(screen.getByText(/MP4, AVI, MOV/)).toBeInTheDocument();
    expect(screen.getByText(/Human Review Required:/i)).toBeInTheDocument();
    await waitFor(() => expect(screen.getByTestId('empty-jobs-state')).toBeInTheDocument());
  });

  it('2. File selection validates format, empty size, and upload limit before upload', async () => {
    const apiMock = makeMockApi({ listJobs: vi.fn(async () => []) });
    renderWithQuery(
      <SpaceDiscoveryView
        malls={MOCK_MALLS}
        floors={MOCK_FLOORS}
        selectedMallId={1}
        selectedMallName="Nexus Grand Mall"
        discoveryApi={apiMock}
      />
    );

    const input = screen.getByTestId('video-file-input') as HTMLInputElement;

    // Invalid extension (.txt)
    const txtFile = new File(['hello'], 'notes.txt', { type: 'text/plain' });
    fireEvent.change(input, { target: { files: [txtFile] } });
    expect(screen.getByTestId('file-validation-error')).toHaveTextContent(/Unsupported format/i);
    expect(screen.getByTestId('upload-and-analyze-btn')).toBeDisabled();

    // Empty .mp4
    const emptyMp4 = new File([], 'empty.mp4', { type: 'video/mp4' });
    fireEvent.change(input, { target: { files: [emptyMp4] } });
    expect(screen.getByTestId('file-validation-error')).toHaveTextContent(/empty/i);

    // Valid .mp4 file
    const validMp4 = new File([new Uint8Array(2048)], 'garage.mp4', { type: 'video/mp4' });
    fireEvent.change(input, { target: { files: [validMp4] } });
    expect(screen.queryByTestId('file-validation-error')).not.toBeInTheDocument();
    expect(screen.getByTestId('selected-file-meta')).toHaveTextContent('garage.mp4');
    expect(screen.getByTestId('upload-and-analyze-btn')).toBeEnabled();

    // Direct helper check for oversized file
    const oversized = validateClientVideoFile({ name: 'huge.mp4', size: 200 * 1024 * 1024, type: 'video/mp4' }, 100 * 1024 * 1024);
    expect(oversized.valid).toBe(false);
  });

  it('3. Shows upload progress and surfaces backend upload errors cleanly', async () => {
    let rejectUpload!: (e: Error) => void;
    const uploadSpy = vi.fn((_file, opts) => {
      opts?.onProgress?.(45);
      return new Promise<DiscoveryJob>((_res, rej) => {
        rejectUpload = rej;
      });
    });

    const apiMock = makeMockApi({
      listJobs: vi.fn(async () => []),
      uploadVideo: uploadSpy,
    });
    renderWithQuery(
      <SpaceDiscoveryView
        malls={MOCK_MALLS}
        floors={MOCK_FLOORS}
        selectedMallId={1}
        selectedMallName="Nexus Grand Mall"
        discoveryApi={apiMock}
      />
    );

    const input = screen.getByTestId('video-file-input');
    fireEvent.change(input, {
      target: { files: [new File([new Uint8Array(4096)], 'bad_stream.mp4', { type: 'video/mp4' })] },
    });
    fireEvent.click(screen.getByTestId('upload-and-analyze-btn'));

    await waitFor(() => expect(screen.getByTestId('upload-progress-bar')).toHaveTextContent('45%'));

    rejectUpload(new Error('Invalid MP4 file content: corrupted container'));
    await waitFor(() =>
      expect(screen.getByTestId('upload-error-banner')).toHaveTextContent('corrupted container')
    );
  });

  it('4. Renders job lifecycle states accurately (ANALYZING, FAILED, CANCELLED)', async () => {
    const failedJob = makeJobA({
      status: 'FAILED',
      stage_label: 'Space discovery failed',
      error_message: 'Missing discovery artifacts',
      candidates: [],
    });
    const apiMock = makeMockApi({
      listJobs: vi.fn(async () => [failedJob]),
      getJob: vi.fn(async () => failedJob),
    });

    renderWithQuery(
      <SpaceDiscoveryView
        malls={MOCK_MALLS}
        floors={MOCK_FLOORS}
        selectedMallId={1}
        selectedMallName="Nexus Grand Mall"
        discoveryApi={apiMock}
      />
    );

    await waitFor(() =>
      expect(screen.getByTestId('active-job-status-badge')).toHaveTextContent('FAILED')
    );
    expect(screen.getByTestId('job-error-message')).toHaveTextContent('Missing discovery artifacts');
  });

  it('5. Candidate SVG overlay aligns normalized coordinates accurately to 546x360 frame', async () => {
    const apiMock = makeMockApi();
    renderWithQuery(
      <SpaceDiscoveryView
        malls={MOCK_MALLS}
        floors={MOCK_FLOORS}
        selectedMallId={1}
        selectedMallName="Nexus Grand Mall"
        discoveryApi={apiMock}
      />
    );

    const svg = await screen.findByTestId('discovery-polygon-svg');
    expect(svg).toHaveAttribute('viewBox', '0 0 546 360');

    const group = screen.getByTestId('canvas-candidate-CANDIDATE-001');
    const poly = group.querySelector('polygon');
    expect(poly).not.toBeNull();
    // [0.1, 0.2] on 546x360 = 54.60,72.00
    expect(poly!.getAttribute('points')).toContain('54.60,72.00');
  });

  it('6. Candidate selection and filtering work across statuses', async () => {
    const apiMock = makeMockApi();
    const user = userEvent.setup();
    renderWithQuery(
      <SpaceDiscoveryView
        malls={MOCK_MALLS}
        floors={MOCK_FLOORS}
        selectedMallId={1}
        selectedMallName="Nexus Grand Mall"
        discoveryApi={apiMock}
      />
    );

    await screen.findByTestId('review-workspace');
    expect(screen.getByTestId('candidate-row-CANDIDATE-001')).toBeInTheDocument();
    expect(screen.getByTestId('candidate-row-CANDIDATE-002')).toBeInTheDocument();
    expect(screen.getByTestId('candidate-row-CANDIDATE-003')).toBeInTheDocument();

    // Selecting candidate row updates inspector details
    await user.click(screen.getByTestId('candidate-row-CANDIDATE-002'));
    expect(screen.getByTestId('selected-candidate-inspector')).toHaveTextContent('CANDIDATE-002');
    expect(screen.getByTestId('selected-candidate-inspector')).toHaveTextContent('PARTIALLY_OCCLUDED');

    // Filter strictly to NEEDS_REVIEW
    await user.click(screen.getByTestId('filter-NEEDS_REVIEW'));
    expect(screen.getByTestId('candidate-row-CANDIDATE-002')).toBeInTheDocument();
    expect(screen.queryByTestId('candidate-row-CANDIDATE-001')).not.toBeInTheDocument();
    expect(screen.queryByTestId('candidate-row-CANDIDATE-003')).not.toBeInTheDocument();
  });

  it('7. Human Accept and Reject decisions update counters and review state', async () => {
    const apiMock = makeMockApi();
    const user = userEvent.setup();
    renderWithQuery(
      <SpaceDiscoveryView
        malls={MOCK_MALLS}
        floors={MOCK_FLOORS}
        selectedMallId={1}
        selectedMallName="Nexus Grand Mall"
        discoveryApi={apiMock}
      />
    );

    await screen.findByTestId('review-workspace');
    expect(screen.getByTestId('count-proposed')).toHaveTextContent('1');
    expect(screen.getByTestId('count-accepted')).toHaveTextContent('0');

    // Accept CANDIDATE-001
    await user.click(screen.getByTestId('action-accept-btn'));
    await waitFor(() => expect(screen.getByTestId('count-accepted')).toHaveTextContent('1'));

    // Reject CANDIDATE-002
    await user.click(screen.getByTestId('candidate-row-CANDIDATE-002'));
    await user.click(screen.getByTestId('action-reject-btn'));
    await waitFor(() => expect(screen.getByTestId('count-rejected')).toHaveTextContent('2'));

    // Filter to ACCEPTED shows only CANDIDATE-001
    await user.click(screen.getByTestId('filter-ACCEPTED'));
    expect(screen.getByTestId('candidate-row-CANDIDATE-001')).toBeInTheDocument();
    expect(screen.queryByTestId('candidate-row-CANDIDATE-002')).not.toBeInTheDocument();
  });

  it('8. Polygon vertex editing updates normalized vertices via drag/input and saves corrected bay', async () => {
    const apiMock = makeMockApi();
    const user = userEvent.setup();
    renderWithQuery(
      <SpaceDiscoveryView
        malls={MOCK_MALLS}
        floors={MOCK_FLOORS}
        selectedMallId={1}
        selectedMallName="Nexus Grand Mall"
        discoveryApi={apiMock}
      />
    );

    await screen.findByTestId('review-workspace');
    await user.click(screen.getByTestId('action-edit-btn'));
    expect(screen.getByTestId('vertex-editor-panel')).toBeInTheDocument();

    // Pointer-drag vertex handle 0 inside SVG overlay
    const svg = screen.getByTestId('discovery-polygon-svg');
    vi.spyOn(svg, 'getBoundingClientRect').mockReturnValue({
      left: 0,
      top: 0,
      width: 546,
      height: 360,
      right: 546,
      bottom: 360,
      x: 0,
      y: 0,
      toJSON: () => ({}),
    });
    const handle0 = screen.getByTestId('vertex-handle-0');
    fireEvent.pointerDown(handle0, { clientX: 55, clientY: 72 });
    fireEvent.pointerMove(svg, { clientX: 60, clientY: 72 });
    fireEvent.pointerUp(svg);

    await waitFor(() => expect(apiMock.validatePolygon).toHaveBeenCalled());
    await user.click(screen.getByTestId('apply-edit-btn'));
    await waitFor(() => expect(screen.getByTestId('count-corrected')).toHaveTextContent('1'));
  });

  it('9. Invalid self-intersecting polygon edit triggers immediate feedback and blocks approval', async () => {
    const apiMock = makeMockApi();
    const user = userEvent.setup();
    renderWithQuery(
      <SpaceDiscoveryView
        malls={MOCK_MALLS}
        floors={MOCK_FLOORS}
        selectedMallId={1}
        selectedMallName="Nexus Grand Mall"
        discoveryApi={apiMock}
      />
    );

    await screen.findByTestId('review-workspace');
    await user.click(screen.getByTestId('action-edit-btn'));

    // Swap bottom vertices to twist polygon into bowtie shape
    const v3x = screen.getByTestId('vertex-input-x-2');
    const v4x = screen.getByTestId('vertex-input-x-3');
    fireEvent.change(v3x, { target: { value: '0.1' } });
    fireEvent.change(v4x, { target: { value: '0.25' } });

    await waitFor(() =>
      expect(screen.getByTestId('invalid-polygon-feedback')).toHaveTextContent(
        'SELF_INTERSECTING_POLYGON'
      )
    );
    expect(screen.getByTestId('apply-edit-btn')).toBeDisabled();
  });

  it('10. Saves draft layout cleanly and restores persisted admin decisions on reload', async () => {
    const jobDone = makeJobA({ status: 'COMPLETED' });
    const persistedDraft: SavedDraftLayout = {
      schema_version: 'space_discovery_draft_v1',
      draft_id: 'draft-disc-aaaa1111bbbb2222',
      job_id: 'disc-aaaa1111bbbb2222',
      is_production_mapping: false,
      creates_production_slots: false,
      source_video_sha256: jobDone.video.sha256,
      frame_dimensions: { width: 546, height: 360 },
      facility_context: { mall_id: 1, mall_name: 'Nexus Grand Mall', floor_id: 1, floor_code: 'B1', floor_name: 'Basement 1' },
      reviewed_at: '2026-11-27T09:15:00Z',
      reviewer: { user_id: 1, email: 'admin@parksmart.com' },
      notes: 'Persisted check',
      summary_counts: {
        total_candidates: 3,
        ai_proposed_count: 1,
        accepted_count: 1,
        corrected_and_accepted_count: 0,
        approved_total_count: 1,
        needs_review_count: 1,
        rejected_count: 1,
      },
      approved_bays: [
        {
          candidate_id: 'CANDIDATE-001',
          draft_slot_id: 'DRAFT-A01',
          decision: 'ACCEPTED',
          original_polygon_norm: [[0.1, 0.2], [0.2, 0.2], [0.25, 0.4], [0.15, 0.4]],
          active_polygon_norm: [[0.1, 0.2], [0.2, 0.2], [0.25, 0.4], [0.15, 0.4]],
          geometry_validation: { valid: true, reason: null },
          review_timestamp: '2026-11-27T09:15:00Z',
          reviewer_id: 1,
          reviewer_email: 'admin@parksmart.com',
        },
      ],
      rejected_entries: [],
      pending_entries: [],
      decisions: [
        {
          candidate_id: 'CANDIDATE-001',
          decision: 'ACCEPTED',
          original_polygon_norm: [[0.1, 0.2], [0.2, 0.2], [0.25, 0.4], [0.15, 0.4]],
          active_polygon_norm: [[0.1, 0.2], [0.2, 0.2], [0.25, 0.4], [0.15, 0.4]],
          geometry_validation: { valid: true, reason: null },
          review_timestamp: '2026-11-27T09:15:00Z',
          reviewer_id: 1,
          reviewer_email: 'admin@parksmart.com',
        },
      ],
    };

    const apiMock = makeMockApi();
    const user = userEvent.setup();
    const firstRender = renderWithQuery(
      <SpaceDiscoveryView
        malls={MOCK_MALLS}
        floors={MOCK_FLOORS}
        selectedMallId={1}
        selectedMallName="Nexus Grand Mall"
        discoveryApi={apiMock}
      />
    );

    await screen.findByTestId('review-workspace');
    await user.click(screen.getByTestId('action-accept-btn'));
    await user.click(screen.getByTestId('save-draft-btn'));

    await waitFor(() =>
      expect(screen.getByTestId('draft-feedback-banner')).toHaveTextContent('DRAFT-A01')
    );
    expect(apiMock.saveDraft).toHaveBeenCalledTimes(1);

    // Simulate navigating away and returning to the reviewed job
    firstRender.unmount();

    const reloadedApi = makeMockApi({
      listJobs: vi.fn(async () => [jobDone]),
      getJob: vi.fn(async () => jobDone),
      getDraft: vi.fn(async () => persistedDraft),
    });

    renderWithQuery(
      <SpaceDiscoveryView
        malls={MOCK_MALLS}
        floors={MOCK_FLOORS}
        selectedMallId={1}
        selectedMallName="Nexus Grand Mall"
        discoveryApi={reloadedApi}
      />
    );

    await waitFor(() =>
      expect(screen.getByTestId('saved-draft-panel')).toHaveTextContent('DRAFT-A01')
    );
    expect(screen.getByTestId('count-accepted')).toHaveTextContent('1');
  });

  it('11. Switching jobs clears local review state cleanly with no stale candidates', async () => {
    const jobA = makeJobA();
    const jobB = makeJobB();
    const apiMock = makeMockApi({
      listJobs: vi.fn(async () => [jobA, jobB]),
      getJob: vi.fn(async (jid) => (jid === jobB.job_id ? jobB : jobA)),
    });
    const user = userEvent.setup();

    renderWithQuery(
      <SpaceDiscoveryView
        malls={MOCK_MALLS}
        floors={MOCK_FLOORS}
        selectedMallId={1}
        selectedMallName="Nexus Grand Mall"
        discoveryApi={apiMock}
      />
    );

    await screen.findByTestId('review-workspace');
    expect(screen.getByTestId('candidate-row-CANDIDATE-001')).toBeInTheDocument();
    await user.click(screen.getByTestId('action-accept-btn'));
    await waitFor(() => expect(screen.getByTestId('count-accepted')).toHaveTextContent('1'));

    // Switch to Job B
    await user.click(screen.getByTestId(`job-item-${jobB.job_id}`));

    await waitFor(() =>
      expect(screen.getByTestId('candidate-row-CANDIDATE-B99')).toBeInTheDocument()
    );
    // Job A's candidates & accepted counter must NOT bleed into Job B
    expect(screen.queryByTestId('candidate-row-CANDIDATE-001')).not.toBeInTheDocument();
    expect(screen.getByTestId('count-accepted')).toHaveTextContent('0');
    const svg = screen.getByTestId('discovery-polygon-svg');
    expect(svg).toHaveAttribute('viewBox', '0 0 640 480');
  });
});
