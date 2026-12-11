import React from 'react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it, vi } from 'vitest';
import { OccupancyPlaybackPanel } from '../OccupancyPlaybackPanel';
import { spaceDiscoveryApi } from '../../../services/spaceDiscoveryApi';
import {
  DiscoveryJob,
  OccupancyReplayJob,
  OccupancyReplayTimeline,
  SavedDraftLayout,
} from '../../../types/spaceDiscovery';

function makeDiscoveryJob(jobId = 'disc-1111222233334444'): DiscoveryJob {
  return {
    job_id: jobId,
    status: 'COMPLETED',
    stage_label: 'Draft parking layout reviewed and saved',
    progress_pct: 100,
    cancel_requested: false,
    duplicate_reused: false,
    mall_id: 1,
    mall_name: 'Nexus Grand Mall',
    floor_id: 1,
    floor_code: 'B1',
    floor_name: 'Basement 1',
    video: {
      original_filename: 'WhatsApp Video 2026-11-25 at 8.38.22 PM.mp4',
      format: 'MP4',
      size_bytes: 2004865,
      sha256: '0883AF4E704C19F2507EDC37F000B9D32F61DAB7B1702668D821AE172F175375',
      width: 546,
      height: 360,
      fps: 29.97,
      frame_count: 1367,
      duration_seconds: 45.612,
    },
    video_url: `/api/admin/space-discovery/jobs/${jobId}/video`,
    rows: [],
    score_method: 'Heuristic geometric boundary score (NOT a calibrated probability)',
    prototype_disclaimer: 'Offline prototype',
    artifact_urls: {},
    created_at: '2026-11-27T09:00:00Z',
    updated_at: '2026-11-27T09:10:00Z',
  };
}

function makeDraft(jobId = 'disc-1111222233334444'): SavedDraftLayout {
  return {
    schema_version: 'space_discovery_draft_v1',
    draft_id: `draft-${jobId}`,
    job_id: jobId,
    is_production_mapping: false,
    creates_production_slots: false,
    source_video_sha256: '0883AF4E704C19F2507EDC37F000B9D32F61DAB7B1702668D821AE172F175375',
    frame_dimensions: { width: 546, height: 360 },
    facility_context: { mall_id: 1, mall_name: 'Nexus Grand Mall', floor_id: 1, floor_code: 'B1' },
    reviewed_at: '2026-11-27T09:10:00Z',
    reviewer: { user_id: 1, email: 'admin@parksmart.com' },
    summary_counts: {
      total_candidates: 2,
      ai_proposed_count: 2,
      accepted_count: 2,
      corrected_and_accepted_count: 0,
      approved_total_count: 2,
      needs_review_count: 0,
      rejected_count: 0,
    },
    approved_bays: [
      {
        candidate_id: 'CANDIDATE-010',
        draft_slot_id: 'DRAFT-A01',
        decision: 'ACCEPTED',
        original_polygon_norm: [
          [0.3993, 0.25],
          [0.5055, 0.2444],
          [0.5861, 0.3889],
          [0.4799, 0.3889],
        ],
        active_polygon_norm: [
          [0.3993, 0.25],
          [0.5055, 0.2444],
          [0.5861, 0.3889],
          [0.4799, 0.3889],
        ],
        geometry_validation: { valid: true, reason: null },
        review_timestamp: '2026-11-27T09:10:00Z',
        reviewer_id: 1,
        reviewer_email: 'admin@parksmart.com',
      },
      {
        candidate_id: 'CANDIDATE-007',
        draft_slot_id: 'DRAFT-A02',
        decision: 'ACCEPTED',
        original_polygon_norm: [
          [0.10, 0.25],
          [0.20, 0.25],
          [0.26, 0.39],
          [0.16, 0.39],
        ],
        active_polygon_norm: [
          [0.10, 0.25],
          [0.20, 0.25],
          [0.26, 0.39],
          [0.16, 0.39],
        ],
        geometry_validation: { valid: true, reason: null },
        review_timestamp: '2026-11-27T09:10:00Z',
        reviewer_id: 1,
        reviewer_email: 'admin@parksmart.com',
      },
    ],
    rejected_entries: [],
    pending_entries: [],
    decisions: [],
  };
}

function makeReplayJob(overrides: Partial<OccupancyReplayJob> = {}): OccupancyReplayJob {
  return {
    replay_id: 'repl-aaaabbbbccccdddd',
    job_id: 'disc-1111222233334444',
    draft_id: 'draft-disc-1111222233334444',
    source_type: 'UPLOADED_VIDEO_REPLAY',
    is_live_cctv: false,
    status: 'READY',
    stage_label: 'Occupancy timeline ready for synchronized video playback',
    progress_pct: 100,
    frames_processed: 274,
    total_sampled_frames: 274,
    cancel_requested: false,
    duplicate_reused: false,
    processing_fps: 6.0,
    approved_spaces_count: 2,
    transition_count: 3,
    created_at: '2026-11-27T09:20:00Z',
    updated_at: '2026-11-27T09:20:15Z',
    ...overrides,
  };
}

function makeTimeline(jobId = 'disc-1111222233334444'): OccupancyReplayTimeline {
  return {
    schema_version: 'occupancy_replay_v1',
    source_type: 'UPLOADED_VIDEO_REPLAY',
    is_live_cctv: false,
    is_production_mapping: false,
    creates_production_events: false,
    job_id: jobId,
    draft_id: `draft-${jobId}`,
    video: {
      filename: 'WhatsApp Video 2026-11-25 at 8.38.22 PM.mp4',
      sha256: '0883AF4E704C19F2507EDC37F000B9D32F61DAB7B1702668D821AE172F175375',
      width: 546,
      height: 360,
      fps: 29.97,
      total_frames: 1367,
      duration_seconds: 45.612,
      sample_every_n_frames: 5,
      effective_sampled_fps: 5.994,
    },
    detector_config: {
      model_name: 'yolov8n.pt',
      detection_mode: 'YOLO_ACTIVE',
      confidence_threshold: 0.35,
      low_confidence_floor: 0.1,
      confirmation_threshold: 3,
      min_overlap_ratio: 0.3,
      unknown_threshold: 5,
    },
    approved_spaces: [
      {
        draft_space_id: 'DRAFT-A01',
        source_candidate_id: 'CANDIDATE-010',
        decision: 'ACCEPTED',
        polygon_norm: [
          [0.3993, 0.25],
          [0.5055, 0.2444],
          [0.5861, 0.3889],
          [0.4799, 0.3889],
        ],
      },
      {
        draft_space_id: 'DRAFT-A02',
        source_candidate_id: 'CANDIDATE-007',
        decision: 'ACCEPTED',
        polygon_norm: [
          [0.10, 0.25],
          [0.20, 0.25],
          [0.26, 0.39],
          [0.16, 0.39],
        ],
      },
    ],
    initial_states: {
      'DRAFT-A01': {
        draft_space_id: 'DRAFT-A01',
        occupancy_state: 'UNKNOWN',
        confidence: null,
        last_transition_timestamp: null,
        transition_reason: 'INITIAL_UNKNOWN_STATE',
      },
      'DRAFT-A02': {
        draft_space_id: 'DRAFT-A02',
        occupancy_state: 'UNKNOWN',
        confidence: null,
        last_transition_timestamp: null,
        transition_reason: 'INITIAL_UNKNOWN_STATE',
      },
    },
    latest_snapshot: {
      frame_index: 1315,
      sampled_index: 263,
      timestamp_seconds: 43.88,
      detection_status: 'RELIABLE_DETECTIONS',
      reliable_vehicle_count: 19,
      uncertain_vehicle_count: 0,
      summary_counts: { total_approved: 2, available: 1, occupied: 1, unknown: 0 },
      states: {
        'DRAFT-A01': {
          draft_space_id: 'DRAFT-A01',
          occupancy_state: 'OCCUPIED',
          confidence: 0.7509,
          last_transition_timestamp: 43.88,
          transition_reason: 'CONFIRMED_VEHICLE_DETECTION',
        },
        'DRAFT-A02': {
          draft_space_id: 'DRAFT-A02',
          occupancy_state: 'AVAILABLE',
          confidence: null,
          last_transition_timestamp: 0.33,
          transition_reason: 'CONFIRMED_EMPTY_OBSERVATION',
        },
      },
    },
    snapshots: [
      {
        frame_index: 0,
        sampled_index: 0,
        timestamp_seconds: 0.0,
        detection_status: 'RELIABLE_DETECTIONS',
        reliable_vehicle_count: 18,
        uncertain_vehicle_count: 0,
        summary_counts: { total_approved: 2, available: 0, occupied: 0, unknown: 2 },
        states: {
          'DRAFT-A01': {
            draft_space_id: 'DRAFT-A01',
            occupancy_state: 'UNKNOWN',
            confidence: null,
            last_transition_timestamp: null,
            transition_reason: 'INITIAL_UNKNOWN_STATE',
          },
          'DRAFT-A02': {
            draft_space_id: 'DRAFT-A02',
            occupancy_state: 'UNKNOWN',
            confidence: null,
            last_transition_timestamp: null,
            transition_reason: 'INITIAL_UNKNOWN_STATE',
          },
        },
      },
      {
        frame_index: 10,
        sampled_index: 2,
        timestamp_seconds: 0.33,
        detection_status: 'RELIABLE_DETECTIONS',
        reliable_vehicle_count: 18,
        uncertain_vehicle_count: 0,
        summary_counts: { total_approved: 2, available: 2, occupied: 0, unknown: 0 },
        states: {
          'DRAFT-A01': {
            draft_space_id: 'DRAFT-A01',
            occupancy_state: 'AVAILABLE',
            confidence: null,
            last_transition_timestamp: 0.33,
            transition_reason: 'CONFIRMED_EMPTY_OBSERVATION',
          },
          'DRAFT-A02': {
            draft_space_id: 'DRAFT-A02',
            occupancy_state: 'AVAILABLE',
            confidence: null,
            last_transition_timestamp: 0.33,
            transition_reason: 'CONFIRMED_EMPTY_OBSERVATION',
          },
        },
      },
      {
        frame_index: 1315,
        sampled_index: 263,
        timestamp_seconds: 43.88,
        detection_status: 'RELIABLE_DETECTIONS',
        reliable_vehicle_count: 19,
        uncertain_vehicle_count: 0,
        summary_counts: { total_approved: 2, available: 1, occupied: 1, unknown: 0 },
        states: {
          'DRAFT-A01': {
            draft_space_id: 'DRAFT-A01',
            occupancy_state: 'OCCUPIED',
            confidence: 0.7509,
            last_transition_timestamp: 43.88,
            transition_reason: 'CONFIRMED_VEHICLE_DETECTION',
          },
          'DRAFT-A02': {
            draft_space_id: 'DRAFT-A02',
            occupancy_state: 'AVAILABLE',
            confidence: null,
            last_transition_timestamp: 0.33,
            transition_reason: 'CONFIRMED_EMPTY_OBSERVATION',
          },
        },
      },
    ],
    transitions: [
      {
        draft_space_id: 'DRAFT-A01',
        timestamp_seconds: 0.33,
        frame_index: 10,
        previous_state: 'UNKNOWN',
        new_state: 'AVAILABLE',
        detection_status: 'RELIABLE_DETECTIONS',
        confidence: null,
        transition_reason: 'CONFIRMED_EMPTY_OBSERVATION',
      },
      {
        draft_space_id: 'DRAFT-A02',
        timestamp_seconds: 0.33,
        frame_index: 10,
        previous_state: 'UNKNOWN',
        new_state: 'AVAILABLE',
        detection_status: 'RELIABLE_DETECTIONS',
        confidence: null,
        transition_reason: 'CONFIRMED_EMPTY_OBSERVATION',
      },
      {
        draft_space_id: 'DRAFT-A01',
        timestamp_seconds: 43.88,
        frame_index: 1315,
        previous_state: 'AVAILABLE',
        new_state: 'OCCUPIED',
        detection_status: 'RELIABLE_DETECTIONS',
        confidence: 0.7509,
        transition_reason: 'CONFIRMED_VEHICLE_DETECTION',
      },
    ],
    performance_metrics: {
      frames_processed: 274,
      total_processing_seconds: 12.4,
      processing_fps: 22.1,
      avg_inference_latency_ms: 42.3,
      peak_traced_memory_mb: 18.5,
    },
  };
}

function makeReplayApiMock(overrides: Partial<typeof spaceDiscoveryApi> = {}): typeof spaceDiscoveryApi {
  return {
    ...spaceDiscoveryApi,
    listOccupancyReplays: vi.fn(async () => [makeReplayJob()]),
    getOccupancyReplayStatus: vi.fn(async () => makeReplayJob()),
    getOccupancyReplayTimeline: vi.fn(async () => makeTimeline()),
    startOccupancyReplay: vi.fn(async () => makeReplayJob({ status: 'QUEUED', progress_pct: 5 })),
    cancelOccupancyReplay: vi.fn(async () =>
      makeReplayJob({ status: 'CANCELLED', stage_label: 'Cancelled by administrator' })
    ),
    ...overrides,
  };
}

function renderPlayback(ui: React.ReactElement) {
  const qc = new QueryClient({
    defaultOptions: { queries: { retry: false } },
  });
  return { qc, ...render(<QueryClientProvider client={qc}>{ui}</QueryClientProvider>) };
}

describe('Occupancy Playback Synchronization Interface', () => {
  it('1, 3 & 4. Renders UPLOADED_VIDEO_REPLAY panel, loads authenticated video URL, and aligns SVG overlay to 546x360', async () => {
    const apiMock = makeReplayApiMock();
    renderPlayback(
      <OccupancyPlaybackPanel
        job={makeDiscoveryJob()}
        savedDraft={makeDraft()}
        videoBlobUrl="blob:auth-protected-video"
        mallScope={1}
        discoveryApi={apiMock}
      />
    );

    expect(screen.getByTestId('occupancy-playback-section')).toBeInTheDocument();
    expect(screen.getByTestId('replay-source-type-badge')).toHaveTextContent('UPLOADED_VIDEO_REPLAY');

    const videoEl = (await screen.findByTestId('occupancy-playback-video')) as HTMLVideoElement;
    expect(videoEl).toHaveAttribute('src', 'blob:auth-protected-video');

    const svg = screen.getByTestId('occupancy-polygon-svg');
    expect(svg).toHaveAttribute('viewBox', '0 0 546 360');

    const polyGroup = screen.getByTestId('occupancy-poly-DRAFT-A01');
    const polyEl = polyGroup.querySelector('polygon')!;
    // [0.3993, 0.25] * (546, 360) = 218.02, 90.00
    expect(polyEl.getAttribute('points')).toContain('218.02,90.00');
  });

  it('2. Displays replay analysis job status accurately including progress during ANALYZING', async () => {
    const analyzingJob = makeReplayJob({
      status: 'ANALYZING',
      stage_label: 'Running YOLOv8n detection & multi-frame bay state tracking',
      progress_pct: 52,
      frames_processed: 140,
      total_sampled_frames: 274,
    });
    const apiMock = makeReplayApiMock({
      listOccupancyReplays: vi.fn(async () => [analyzingJob]),
      getOccupancyReplayStatus: vi.fn(async () => analyzingJob),
    });

    renderPlayback(
      <OccupancyPlaybackPanel
        job={makeDiscoveryJob()}
        savedDraft={makeDraft()}
        videoBlobUrl="blob:video"
        mallScope={1}
        discoveryApi={apiMock}
      />
    );

    await waitFor(() =>
      expect(screen.getByTestId('replay-status-badge')).toHaveTextContent('ANALYZING')
    );
    expect(screen.getByTestId('replay-status-card')).toHaveTextContent('140 / 274 frames');
    expect(screen.getByTestId('replay-status-card')).toHaveTextContent('52%');
    expect(screen.getByTestId('cancel-replay-btn')).toBeInTheDocument();
  });

  it('5, 6, 7, 8, 10 & 11. Play, pause, seek forward/backward, UNKNOWN non-green styling, and live timestamp counters stay synchronized', async () => {
    const apiMock = makeReplayApiMock();
    const user = userEvent.setup();

    renderPlayback(
      <OccupancyPlaybackPanel
        job={makeDiscoveryJob()}
        savedDraft={makeDraft()}
        videoBlobUrl="blob:video"
        mallScope={1}
        discoveryApi={apiMock}
      />
    );

    await screen.findByTestId('occupancy-sync-workspace');
    const videoEl = screen.getByTestId('occupancy-playback-video') as HTMLVideoElement;
    vi.spyOn(videoEl, 'play').mockImplementation(async () => {});
    vi.spyOn(videoEl, 'pause').mockImplementation(() => {});

    // 10 & 11. At t = 0.0s, both bays MUST be UNKNOWN and never styled green!
    expect(screen.getByTestId('replay-count-total')).toHaveTextContent('2');
    expect(screen.getByTestId('replay-count-unknown')).toHaveTextContent('2');
    expect(screen.getByTestId('replay-count-available')).toHaveTextContent('0');
    expect(screen.getByTestId('replay-count-occupied')).toHaveTextContent('0');

    const unkPoly = screen.getByTestId('occupancy-poly-DRAFT-A01').querySelector('polygon')!;
    expect(unkPoly.getAttribute('stroke')).toBe('#F59E0B'); // neutral amber, NEVER #10B981 green
    expect(screen.getByTestId('replay-space-state-DRAFT-A01')).toHaveTextContent('UNKNOWN');

    // 5. Play + video timeUpdate advancing to t = 0.5s confirms AVAILABLE (green)
    await user.click(screen.getByTestId('replay-play-pause-btn'));
    Object.defineProperty(videoEl, 'currentTime', { writable: true, value: 0.5 });
    fireEvent.timeUpdate(videoEl);

    await waitFor(() => expect(screen.getByTestId('replay-count-available')).toHaveTextContent('2'));
    expect(screen.getByTestId('replay-count-unknown')).toHaveTextContent('0');
    expect(
      screen.getByTestId('occupancy-poly-DRAFT-A01').querySelector('polygon')!.getAttribute('stroke')
    ).toBe('#10B981');

    // 6. Pause freezes state
    await user.click(screen.getByTestId('replay-play-pause-btn'));
    expect(screen.getByTestId('replay-play-pause-btn')).toHaveTextContent('Play');
    expect(screen.getByTestId('replay-count-available')).toHaveTextContent('2');

    // 7. Seek forward to 44.0s -> DRAFT-A01 OCCUPIED (red), DRAFT-A02 AVAILABLE (green)
    const slider = screen.getByTestId('replay-seek-slider');
    fireEvent.change(slider, { target: { value: '44' } });
    await waitFor(() => expect(screen.getByTestId('replay-count-occupied')).toHaveTextContent('1'));
    expect(screen.getByTestId('replay-count-available')).toHaveTextContent('1');
    expect(screen.getByTestId('replay-space-state-DRAFT-A01')).toHaveTextContent('OCCUPIED');
    expect(
      screen.getByTestId('occupancy-poly-DRAFT-A01').querySelector('polygon')!.getAttribute('stroke')
    ).toBe('#EF4444');
    expect(screen.getByTestId('latest-transition-toast')).toHaveTextContent('DRAFT-A01');

    // 8. Seek backward to 1.0s -> reconstructs AVAILABLE/AVAILABLE with NO stale OCCUPIED carryover
    fireEvent.change(slider, { target: { value: '1' } });
    await waitFor(() => expect(screen.getByTestId('replay-count-occupied')).toHaveTextContent('0'));
    expect(screen.getByTestId('replay-count-available')).toHaveTextContent('2');
    expect(screen.getByTestId('replay-space-state-DRAFT-A01')).toHaveTextContent('AVAILABLE');

    // Seek all the way back to 0.0s -> restores UNKNOWN cleanly
    fireEvent.change(slider, { target: { value: '0' } });
    await waitFor(() => expect(screen.getByTestId('replay-count-unknown')).toHaveTextContent('2'));
  });

  it('9. Playback speed changes (0.5x, 1x, 2x) adjust playbackRate without desynchronizing map state', async () => {
    const apiMock = makeReplayApiMock();
    const user = userEvent.setup();

    renderPlayback(
      <OccupancyPlaybackPanel
        job={makeDiscoveryJob()}
        savedDraft={makeDraft()}
        videoBlobUrl="blob:video"
        mallScope={1}
        discoveryApi={apiMock}
      />
    );

    await screen.findByTestId('occupancy-sync-workspace');
    const videoEl = screen.getByTestId('occupancy-playback-video') as HTMLVideoElement;

    await user.click(screen.getByTestId('speed-btn-2x'));
    expect(videoEl.playbackRate).toBe(2);

    Object.defineProperty(videoEl, 'currentTime', { writable: true, value: 44.1 });
    fireEvent.timeUpdate(videoEl);
    await waitFor(() => expect(screen.getByTestId('replay-count-occupied')).toHaveTextContent('1'));

    await user.click(screen.getByTestId('speed-btn-0.5x'));
    expect(videoEl.playbackRate).toBe(0.5);
    expect(screen.getByTestId('replay-space-state-DRAFT-A01')).toHaveTextContent('OCCUPIED');
  });

  it('12. Switching discovery jobs resets previous playback timestamp and replay state cleanly', async () => {
    const jobA = makeDiscoveryJob('disc-1111222233334444');
    const draftA = makeDraft('disc-1111222233334444');
    const jobB = makeDiscoveryJob('disc-5555666677778888');
    const draftB = makeDraft('disc-5555666677778888');

    const replayB = makeReplayJob({
      replay_id: 'repl-9999000011112222',
      job_id: jobB.job_id,
      draft_id: draftB.draft_id,
      status: 'ANALYZING',
      progress_pct: 25,
    });

    const apiMock = makeReplayApiMock({
      listOccupancyReplays: vi.fn(async (jid) =>
        jid === jobB.job_id ? [replayB] : [makeReplayJob()]
      ),
      getOccupancyReplayStatus: vi.fn(async (jid) =>
        jid === jobB.job_id ? replayB : makeReplayJob()
      ),
    });

    const { rerender } = renderPlayback(
      <OccupancyPlaybackPanel
        job={jobA}
        savedDraft={draftA}
        videoBlobUrl="blob:video-a"
        mallScope={1}
        discoveryApi={apiMock}
      />
    );

    await screen.findByTestId('occupancy-sync-workspace');
    fireEvent.change(screen.getByTestId('replay-seek-slider'), { target: { value: '44' } });
    await waitFor(() => expect(screen.getByTestId('replay-count-occupied')).toHaveTextContent('1'));

    rerender(
      <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
        <OccupancyPlaybackPanel
          job={jobB}
          savedDraft={draftB}
          videoBlobUrl="blob:video-b"
          mallScope={1}
          discoveryApi={apiMock}
        />
      </QueryClientProvider>
    );

    // Job A's timeline & occupied state must NOT carry over into Job B
    await waitFor(() =>
      expect(screen.getByTestId('replay-status-badge')).toHaveTextContent('ANALYZING')
    );
    expect(screen.queryByTestId('occupancy-sync-workspace')).not.toBeInTheDocument();
  });

  it('13. Displays cancellation and failure states safely without showing stale timelines', async () => {
    const failedReplay = makeReplayJob({
      status: 'FAILED',
      stage_label: 'Occupancy replay failed',
      error_message: 'Stale draft checksum mismatch',
    });
    const cancelReplay = makeReplayJob({
      replay_id: 'repl-can111122223333',
      status: 'CANCELLED',
      stage_label: 'Cancelled by administrator',
    });

    const apiFail = makeReplayApiMock({
      listOccupancyReplays: vi.fn(async () => [failedReplay]),
      getOccupancyReplayStatus: vi.fn(async () => failedReplay),
    });

    const first = renderPlayback(
      <OccupancyPlaybackPanel
        job={makeDiscoveryJob()}
        savedDraft={makeDraft()}
        videoBlobUrl="blob:video"
        mallScope={1}
        discoveryApi={apiFail}
      />
    );

    await waitFor(() =>
      expect(screen.getByTestId('replay-status-badge')).toHaveTextContent('FAILED')
    );
    expect(screen.getByTestId('replay-failure-message')).toHaveTextContent('Stale draft checksum mismatch');
    expect(screen.queryByTestId('occupancy-sync-workspace')).not.toBeInTheDocument();

    first.unmount();

    const apiCancel = makeReplayApiMock({
      listOccupancyReplays: vi.fn(async () => [cancelReplay]),
      getOccupancyReplayStatus: vi.fn(async () => cancelReplay),
    });

    renderPlayback(
      <OccupancyPlaybackPanel
        job={makeDiscoveryJob()}
        savedDraft={makeDraft()}
        videoBlobUrl="blob:video"
        mallScope={1}
        discoveryApi={apiCancel}
      />
    );

    await waitFor(() =>
      expect(screen.getByTestId('replay-status-badge')).toHaveTextContent('CANCELLED')
    );
    expect(screen.queryByTestId('occupancy-sync-workspace')).not.toBeInTheDocument();
  });
});
