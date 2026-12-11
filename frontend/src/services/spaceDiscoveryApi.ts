import {
  DiscoveryConfig,
  DiscoveryJob,
  DraftDecisionInput,
  OccupancyReplayJob,
  OccupancyReplayTimeline,
  OccupancyTimelineSnapshot,
  PolygonValidationResult,
  SavedDraftLayout,
} from '../types/spaceDiscovery';

export const API_ROOT = 'http://127.0.0.1:8000';
const API_BASE = `${API_ROOT}/api/admin/space-discovery`;

export class SessionExpiredError extends Error {
  constructor(message = 'Your administrator session has expired. Please sign in again.') {
    super(message);
    this.name = 'SessionExpiredError';
  }
}

export function resolveApiUrl(pathOrUrl: string): string {
  if (!pathOrUrl) return API_ROOT;
  if (pathOrUrl.startsWith('http://') || pathOrUrl.startsWith('https://')) {
    return pathOrUrl;
  }
  return `${API_ROOT}${pathOrUrl.startsWith('/') ? pathOrUrl : `/${pathOrUrl}`}`;
}

function getAuthHeaders(isJson = true): Record<string, string> {
  const headers: Record<string, string> = {};
  if (isJson) headers['Content-Type'] = 'application/json';
  const token = localStorage.getItem('parksmart_token');
  if (token) {
    headers['Authorization'] = `Bearer ${token}`;
  }
  return headers;
}

async function parseJsonResponse<T>(res: Response): Promise<T> {
  if (res.status === 401) {
    throw new SessionExpiredError();
  }
  if (!res.ok) {
    const errorData = await res.json().catch(() => ({ detail: res.statusText }));
    throw new Error(errorData.detail || `Request failed with status ${res.status}`);
  }
  return res.json();
}

export const spaceDiscoveryApi = {
  async getConfig(signal?: AbortSignal): Promise<DiscoveryConfig> {
    const res = await fetch(`${API_BASE}/config`, {
      headers: getAuthHeaders(false),
      signal,
    });
    return parseJsonResponse<DiscoveryConfig>(res);
  },

  async listJobs(
    mallId?: number | null,
    limit = 20,
    signal?: AbortSignal
  ): Promise<DiscoveryJob[]> {
    const params = new URLSearchParams({ limit: String(limit) });
    if (mallId !== undefined && mallId !== null) {
      params.set('mall_id', String(mallId));
    }
    const res = await fetch(`${API_BASE}/jobs?${params.toString()}`, {
      headers: getAuthHeaders(false),
      signal,
    });
    return parseJsonResponse<DiscoveryJob[]>(res);
  },

  async getJob(jobId: string, signal?: AbortSignal): Promise<DiscoveryJob> {
    const res = await fetch(`${API_BASE}/jobs/${encodeURIComponent(jobId)}`, {
      headers: getAuthHeaders(false),
      signal,
    });
    return parseJsonResponse<DiscoveryJob>(res);
  },

  uploadVideo(
    file: File,
    options?: {
      mallId?: number | null;
      floorId?: number | null;
      allowDuplicate?: boolean;
      onProgress?: (pct: number) => void;
      signal?: AbortSignal;
    }
  ): Promise<DiscoveryJob> {
    const formData = new FormData();
    formData.append('file', file);
    if (options?.mallId !== undefined && options.mallId !== null) {
      formData.append('mall_id', String(options.mallId));
    }
    if (options?.floorId !== undefined && options.floorId !== null) {
      formData.append('floor_id', String(options.floorId));
    }
    if (options?.allowDuplicate) {
      formData.append('allow_duplicate', 'true');
    }

    return new Promise<DiscoveryJob>((resolve, reject) => {
      const xhr = new XMLHttpRequest();
      xhr.open('POST', `${API_BASE}/upload`, true);

      const token = localStorage.getItem('parksmart_token');
      if (token) {
        xhr.setRequestHeader('Authorization', `Bearer ${token}`);
      }

      const onAbort = () => {
        xhr.abort();
      };
      if (options?.signal) {
        if (options.signal.aborted) {
          reject(new DOMException('Upload aborted', 'AbortError'));
          return;
        }
        options.signal.addEventListener('abort', onAbort, { once: true });
      }

      const cleanup = () => {
        if (options?.signal) {
          options.signal.removeEventListener('abort', onAbort);
        }
      };

      xhr.upload.onprogress = (evt) => {
        if (evt.lengthComputable && evt.total > 0) {
          const pct = Math.min(100, Math.round((evt.loaded / evt.total) * 100));
          options?.onProgress?.(pct);
        }
      };

      xhr.onload = () => {
        cleanup();
        if (xhr.status === 401) {
          reject(new SessionExpiredError());
          return;
        }
        let parsed: any = null;
        try {
          parsed = JSON.parse(xhr.responseText || '{}');
        } catch {
          parsed = null;
        }
        if (xhr.status >= 200 && xhr.status < 300 && parsed) {
          options?.onProgress?.(100);
          resolve(parsed as DiscoveryJob);
        } else {
          reject(
            new Error(
              (parsed && parsed.detail) || xhr.statusText || `Upload failed (HTTP ${xhr.status})`
            )
          );
        }
      };

      xhr.onerror = () => {
        cleanup();
        reject(new Error('Network error while uploading video file.'));
      };

      xhr.onabort = () => {
        cleanup();
        reject(new DOMException('Upload cancelled by administrator', 'AbortError'));
      };

      xhr.send(formData);
    });
  },

  async startAnalysis(jobId: string, sampleCount = 12): Promise<DiscoveryJob> {
    const res = await fetch(`${API_BASE}/jobs/${encodeURIComponent(jobId)}/analyze`, {
      method: 'POST',
      headers: getAuthHeaders(true),
      body: JSON.stringify({ sample_count: sampleCount }),
    });
    return parseJsonResponse<DiscoveryJob>(res);
  },

  async cancelJob(jobId: string): Promise<DiscoveryJob> {
    const res = await fetch(`${API_BASE}/jobs/${encodeURIComponent(jobId)}/cancel`, {
      method: 'POST',
      headers: getAuthHeaders(false),
    });
    return parseJsonResponse<DiscoveryJob>(res);
  },

  async validatePolygon(
    jobId: string,
    polygonNorm: number[][]
  ): Promise<PolygonValidationResult> {
    const res = await fetch(`${API_BASE}/jobs/${encodeURIComponent(jobId)}/validate-polygon`, {
      method: 'POST',
      headers: getAuthHeaders(true),
      body: JSON.stringify({ polygon_norm: polygonNorm }),
    });
    return parseJsonResponse<PolygonValidationResult>(res);
  },

  async saveDraft(
    jobId: string,
    payload: {
      mall_id?: number | null;
      floor_id?: number | null;
      decisions: DraftDecisionInput[];
      notes?: string | null;
    }
  ): Promise<SavedDraftLayout> {
    const res = await fetch(`${API_BASE}/jobs/${encodeURIComponent(jobId)}/draft`, {
      method: 'POST',
      headers: getAuthHeaders(true),
      body: JSON.stringify(payload),
    });
    return parseJsonResponse<SavedDraftLayout>(res);
  },

  async getDraft(jobId: string, signal?: AbortSignal): Promise<SavedDraftLayout | null> {
    const res = await fetch(`${API_BASE}/jobs/${encodeURIComponent(jobId)}/draft`, {
      headers: getAuthHeaders(false),
      signal,
    });
    if (res.status === 404) {
      return null;
    }
    return parseJsonResponse<SavedDraftLayout>(res);
  },

  async startOccupancyReplay(
    jobId: string,
    options?: {
      processing_fps?: number;
      confidence_threshold?: number;
      confirmation_threshold?: number;
      unknown_threshold?: number;
    }
  ): Promise<OccupancyReplayJob> {
    const res = await fetch(`${API_BASE}/jobs/${encodeURIComponent(jobId)}/occupancy-replay`, {
      method: 'POST',
      headers: getAuthHeaders(true),
      body: JSON.stringify({
        processing_fps: options?.processing_fps ?? 6.0,
        confidence_threshold: options?.confidence_threshold ?? 0.35,
        confirmation_threshold: options?.confirmation_threshold ?? 3,
        unknown_threshold: options?.unknown_threshold ?? 5,
      }),
    });
    return parseJsonResponse<OccupancyReplayJob>(res);
  },

  async listOccupancyReplays(
    jobId: string,
    signal?: AbortSignal
  ): Promise<OccupancyReplayJob[]> {
    const res = await fetch(`${API_BASE}/jobs/${encodeURIComponent(jobId)}/occupancy-replays`, {
      headers: getAuthHeaders(false),
      signal,
    });
    return parseJsonResponse<OccupancyReplayJob[]>(res);
  },

  async getOccupancyReplayStatus(
    jobId: string,
    replayId: string,
    signal?: AbortSignal
  ): Promise<OccupancyReplayJob> {
    const res = await fetch(
      `${API_BASE}/jobs/${encodeURIComponent(jobId)}/occupancy-replay/${encodeURIComponent(replayId)}`,
      {
        headers: getAuthHeaders(false),
        signal,
      }
    );
    return parseJsonResponse<OccupancyReplayJob>(res);
  },

  async getOccupancyReplayTimeline(
    jobId: string,
    replayId: string,
    signal?: AbortSignal
  ): Promise<OccupancyReplayTimeline> {
    const res = await fetch(
      `${API_BASE}/jobs/${encodeURIComponent(jobId)}/occupancy-replay/${encodeURIComponent(replayId)}/timeline`,
      {
        headers: getAuthHeaders(false),
        signal,
      }
    );
    return parseJsonResponse<OccupancyReplayTimeline>(res);
  },

  async getOccupancyReplaySnapshot(
    jobId: string,
    replayId: string,
    timestampSeconds?: number,
    signal?: AbortSignal
  ): Promise<OccupancyTimelineSnapshot> {
    const qs =
      timestampSeconds !== undefined ? `?timestamp_seconds=${encodeURIComponent(timestampSeconds)}` : '';
    const res = await fetch(
      `${API_BASE}/jobs/${encodeURIComponent(jobId)}/occupancy-replay/${encodeURIComponent(replayId)}/snapshot${qs}`,
      {
        headers: getAuthHeaders(false),
        signal,
      }
    );
    return parseJsonResponse<OccupancyTimelineSnapshot>(res);
  },

  async cancelOccupancyReplay(
    jobId: string,
    replayId: string
  ): Promise<OccupancyReplayJob> {
    const res = await fetch(
      `${API_BASE}/jobs/${encodeURIComponent(jobId)}/occupancy-replay/${encodeURIComponent(replayId)}/cancel`,
      {
        method: 'POST',
        headers: getAuthHeaders(false),
      }
    );
    return parseJsonResponse<OccupancyReplayJob>(res);
  },

  async fetchProtectedBlobUrl(pathOrUrl: string, signal?: AbortSignal): Promise<string> {
    const res = await fetch(resolveApiUrl(pathOrUrl), {
      headers: getAuthHeaders(false),
      signal,
    });
    if (res.status === 401) {
      throw new SessionExpiredError();
    }
    if (!res.ok) {
      throw new Error(`Failed to load protected resource (HTTP ${res.status})`);
    }
    const blob = await res.blob();
    return URL.createObjectURL(blob);
  },
};
