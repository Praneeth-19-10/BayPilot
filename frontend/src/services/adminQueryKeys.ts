export type MallScope = number | 'all';
export type FloorScope = number | 'all';

export const adminQueryKeys = {
  all: ['admin'] as const,
  malls: ['admin', 'malls'] as const,
  dashboard: (mallId: MallScope) => ['admin', 'dashboard', mallId] as const,
  analytics: (mallId: MallScope) => ['admin', 'analytics', mallId] as const,
  floors: (mallId: MallScope) => ['admin', 'floors', mallId] as const,
  slotsPrefix: (mallId: MallScope) => ['admin', 'slots', mallId] as const,
  slots: (mallId: MallScope, floorId: FloorScope) => ['admin', 'slots', mallId, floorId] as const,
  slotDetailPrefix: (mallId: MallScope) => ['admin', 'slot-detail', mallId] as const,
  slotDetail: (mallId: MallScope, slotId: number) => ['admin', 'slot-detail', mallId, slotId] as const,
  floorSlotsPrefix: (mallId: MallScope) => ['admin', 'floor-slots', mallId] as const,
  floorSlots: (mallId: MallScope, floorId: number) => ['admin', 'floor-slots', mallId, floorId] as const,
  cameras: (mallId: MallScope) => ['admin', 'cameras', mallId] as const,
  reservations: (mallId: MallScope) => ['admin', 'reservations', mallId] as const,
  sessions: (mallId: MallScope) => ['admin', 'sessions', mallId] as const,
  financials: (mallId: MallScope) => ['admin', 'financials', mallId] as const,
  alerts: (mallId: MallScope) => ['admin', 'alerts', mallId] as const,
  gates: ['admin', 'gates'] as const,
  auditLogs: ['admin', 'audit-logs'] as const,
  users: ['admin', 'users'] as const,
  systemHealth: ['admin', 'system-health'] as const,
  spaceDiscoveryConfig: ['admin', 'space-discovery', 'config'] as const,
  spaceDiscoveryJobs: (mallId: MallScope) => ['admin', 'space-discovery', 'jobs', mallId] as const,
  spaceDiscoveryJob: (mallId: MallScope, jobId: string | null) =>
    ['admin', 'space-discovery', 'job', mallId, jobId] as const,
  spaceDiscoveryDraft: (mallId: MallScope, jobId: string | null) =>
    ['admin', 'space-discovery', 'draft', mallId, jobId] as const,
  spaceDiscoveryReplays: (mallId: MallScope, jobId: string | null) =>
    ['admin', 'space-discovery', 'replays', mallId, jobId] as const,
  spaceDiscoveryReplay: (mallId: MallScope, jobId: string | null, replayId: string | null) =>
    ['admin', 'space-discovery', 'replay', mallId, jobId, replayId] as const,
  spaceDiscoveryReplayTimeline: (mallId: MallScope, jobId: string | null, replayId: string | null) =>
    ['admin', 'space-discovery', 'replay-timeline', mallId, jobId, replayId] as const,
};
