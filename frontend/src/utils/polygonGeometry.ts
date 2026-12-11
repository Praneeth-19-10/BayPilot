import {
  OccupancyReplayTimeline,
  OccupancySpaceSnapshot,
  OccupancySummaryCounts,
  OccupancyTransitionEvent,
} from '../types/spaceDiscovery';

export const ALLOWED_DISCOVERY_EXTENSIONS = ['mp4', 'avi', 'mov'] as const;
export const MIN_NORMALIZED_POLYGON_AREA = 1e-6;

export interface ClientFileValidation {
  valid: boolean;
  extension?: string;
  error?: string;
}

export function validateClientVideoFile(
  file: { name: string; size: number; type?: string },
  maxUploadBytes: number,
  allowedExtensions: readonly string[] = ALLOWED_DISCOVERY_EXTENSIONS
): ClientFileValidation {
  if (!file || !file.name) {
    return { valid: false, error: 'Select a parking lot video file before uploading.' };
  }
  const parts = file.name.split('.');
  const ext = parts.length > 1 ? parts[parts.length - 1].toLowerCase().trim() : '';
  if (!ext || !allowedExtensions.includes(ext)) {
    return {
      valid: false,
      extension: ext,
      error: `Unsupported format '.${ext || 'unknown'}'. Supported formats: ${allowedExtensions
        .map((e) => e.toUpperCase())
        .join(', ')}.`,
    };
  }

  // Reject blatantly invalid browser-reported non-video MIME types (empty MIME allowed because OS/AVI varies)
  const mime = (file.type || '').toLowerCase().trim();
  if (
    mime &&
    !mime.startsWith('video/') &&
    mime !== 'application/octet-stream' &&
    mime !== 'application/mp4'
  ) {
    return {
      valid: false,
      extension: ext,
      error: `Invalid file MIME type '${file.type}'. Expected a supported video recording.`,
    };
  }

  if (!Number.isFinite(file.size) || file.size <= 0) {
    return { valid: false, extension: ext, error: 'Selected video file is empty (0 bytes).' };
  }

  if (file.size > maxUploadBytes) {
    const limitMb = Math.round((maxUploadBytes / (1024 * 1024)) * 10) / 10;
    return {
      valid: false,
      extension: ext,
      error: `File size (${formatFileSize(file.size)}) exceeds maximum allowed limit of ${limitMb} MB.`,
    };
  }

  return { valid: true, extension: ext };
}

export function clamp01(v: number): number {
  if (!Number.isFinite(v)) return 0;
  return Math.max(0, Math.min(1, v));
}

function orient(a: number[], b: number[], c: number[]): number {
  return (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0]);
}

function onSegment(a: number[], b: number[], p: number[]): boolean {
  return (
    Math.min(a[0], b[0]) - 1e-9 <= p[0] &&
    p[0] <= Math.max(a[0], b[0]) + 1e-9 &&
    Math.min(a[1], b[1]) - 1e-9 <= p[1] &&
    p[1] <= Math.max(a[1], b[1]) + 1e-9
  );
}

function segmentsIntersect(p1: number[], p2: number[], p3: number[], p4: number[]): boolean {
  const o1 = orient(p1, p2, p3);
  const o2 = orient(p1, p2, p4);
  const o3 = orient(p3, p4, p1);
  const o4 = orient(p3, p4, p2);

  if (((o1 > 1e-9 && o2 < -1e-9) || (o1 < -1e-9 && o2 > 1e-9)) && ((o3 > 1e-9 && o4 < -1e-9) || (o3 < -1e-9 && o4 > 1e-9))) {
    return true;
  }
  if (Math.abs(o1) <= 1e-9 && onSegment(p1, p2, p3)) return true;
  if (Math.abs(o2) <= 1e-9 && onSegment(p1, p2, p4)) return true;
  if (Math.abs(o3) <= 1e-9 && onSegment(p3, p4, p1)) return true;
  if (Math.abs(o4) <= 1e-9 && onSegment(p3, p4, p2)) return true;
  return false;
}

export interface ClientPolygonValidation {
  valid: boolean;
  reason: string | null;
  areaNorm: number;
}

export function validatePolygonNormClient(polygon: number[][]): ClientPolygonValidation {
  if (!Array.isArray(polygon) || polygon.length < 3) {
    return { valid: false, reason: 'TOO_FEW_POLYGON_POINTS', areaNorm: 0 };
  }

  for (const pt of polygon) {
    if (!Array.isArray(pt) || pt.length !== 2) {
      return { valid: false, reason: 'MALFORMED_POLYGON_POINT', areaNorm: 0 };
    }
    const [x, y] = pt;
    if (typeof x !== 'number' || typeof y !== 'number' || !Number.isFinite(x) || !Number.isFinite(y)) {
      return { valid: false, reason: 'NON_FINITE_COORDINATE', areaNorm: 0 };
    }
    if (x < 0 || x > 1 || y < 0 || y > 1) {
      return { valid: false, reason: 'OUT_OF_NORMALIZED_BOUNDS', areaNorm: 0 };
    }
  }

  const n = polygon.length;
  for (let i = 0; i < n; i++) {
    const a1 = polygon[i];
    const a2 = polygon[(i + 1) % n];
    for (let j = i + 1; j < n; j++) {
      if (Math.abs(i - j) <= 1 || (i === 0 && j === n - 1)) continue;
      const b1 = polygon[j];
      const b2 = polygon[(j + 1) % n];
      if (segmentsIntersect(a1, a2, b1, b2)) {
        return { valid: false, reason: 'SELF_INTERSECTING_POLYGON', areaNorm: 0 };
      }
    }
  }

  let twiceArea = 0;
  for (let i = 0; i < n; i++) {
    const [x1, y1] = polygon[i];
    const [x2, y2] = polygon[(i + 1) % n];
    twiceArea += x1 * y2 - x2 * y1;
  }
  const areaNorm = Math.abs(twiceArea) / 2;
  if (areaNorm < MIN_NORMALIZED_POLYGON_AREA) {
    return { valid: false, reason: 'ZERO_OR_DEGENERATE_AREA', areaNorm };
  }

  return { valid: true, reason: null, areaNorm };
}

export function computePolygonCentroid(polygon: number[][]): [number, number] {
  if (!polygon || polygon.length === 0) return [0, 0];
  let sx = 0;
  let sy = 0;
  for (const [x, y] of polygon) {
    sx += x;
    sy += y;
  }
  return [sx / polygon.length, sy / polygon.length];
}

export function formatFileSize(bytes: number): string {
  if (!Number.isFinite(bytes) || bytes < 0) return '0 B';
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(2)} MB`;
}

export function summarizeOccupancyStates(
  states: Record<string, OccupancySpaceSnapshot>
): OccupancySummaryCounts {
  const entries = Object.values(states);
  let available = 0;
  let occupied = 0;
  let unknown = 0;
  for (const st of entries) {
    if (st.occupancy_state === 'AVAILABLE') available += 1;
    else if (st.occupancy_state === 'OCCUPIED') occupied += 1;
    else unknown += 1;
  }
  return {
    total_approved: entries.length,
    available,
    occupied,
    unknown,
  };
}

export interface ReconstructedReplayView {
  timestampSeconds: number;
  frameIndex: number;
  detectionStatus: string;
  states: Record<string, OccupancySpaceSnapshot>;
  summaryCounts: OccupancySummaryCounts;
  transitionsToTime: OccupancyTransitionEvent[];
}

export function reconstructReplayStateAtTime(
  timeline: OccupancyReplayTimeline | null | undefined,
  playbackTimeSeconds: number
): ReconstructedReplayView {
  if (!timeline) {
    return {
      timestampSeconds: 0,
      frameIndex: 0,
      detectionStatus: 'UNAVAILABLE',
      states: {},
      summaryCounts: { total_approved: 0, available: 0, occupied: 0, unknown: 0 },
      transitionsToTime: [],
    };
  }

  const t =
    typeof playbackTimeSeconds === 'number' && Number.isFinite(playbackTimeSeconds)
      ? Math.max(0, playbackTimeSeconds)
      : 0;
  const snapshots = timeline.snapshots || [];
  const initial = timeline.initial_states || {};
  const transitions = timeline.transitions || [];

  if (snapshots.length === 0) {
    return {
      timestampSeconds: t,
      frameIndex: 0,
      detectionStatus: 'UNAVAILABLE',
      states: initial,
      summaryCounts: summarizeOccupancyStates(initial),
      transitionsToTime: [],
    };
  }

  // Binary search latest snapshot where timestamp_seconds <= t + 1e-6
  let lo = 0;
  let hi = snapshots.length - 1;
  let matchIdx = -1;
  while (lo <= hi) {
    const mid = (lo + hi) >> 1;
    if (snapshots[mid].timestamp_seconds <= t + 1e-6) {
      matchIdx = mid;
      lo = mid + 1;
    } else {
      hi = mid - 1;
    }
  }

  if (matchIdx < 0) {
    return {
      timestampSeconds: t,
      frameIndex: 0,
      detectionStatus: snapshots[0]?.detection_status || 'UNKNOWN',
      states: initial,
      summaryCounts: summarizeOccupancyStates(initial),
      transitionsToTime: [],
    };
  }

  const snap = snapshots[matchIdx];
  const pastTransitions = transitions.filter((tr) => tr.timestamp_seconds <= t + 1e-6);
  return {
    timestampSeconds: snap.timestamp_seconds,
    frameIndex: snap.frame_index,
    detectionStatus: snap.detection_status,
    states: snap.states,
    summaryCounts: snap.summary_counts || summarizeOccupancyStates(snap.states),
    transitionsToTime: pastTransitions,
  };
}

