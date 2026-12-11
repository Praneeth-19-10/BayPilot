import React, { useRef, useState } from 'react';
import {
  ApprovedReplaySpace,
  DiscoveryCandidate,
  DraftDecisionInput,
  OccupancySpaceSnapshot,
  OccupancyStateValue,
} from '../../types/spaceDiscovery';
import { clamp01, computePolygonCentroid, validatePolygonNormClient } from '../../utils/polygonGeometry';

interface OccupancyOverlayConfig {
  spaces: ApprovedReplaySpace[];
  states: Record<string, OccupancySpaceSnapshot>;
  selectedDraftSpaceId?: string | null;
  onSelectDraftSpace?: (draftSpaceId: string) => void;
}

interface Props {
  imageUrl: string | null;
  mediaElement?: React.ReactNode;
  frameWidth: number;
  frameHeight: number;
  candidates: DiscoveryCandidate[];
  visibleCandidateIds?: Set<string>;
  localDecisions: Record<string, DraftDecisionInput>;
  selectedCandidateId: string | null;
  isEditingVertices: boolean;
  onSelectCandidate: (candidateId: string) => void;
  onChangeVertices: (candidateId: string, newPolygonNorm: number[][]) => void;
  onCommitVertices?: (candidateId: string, polygonNorm: number[][]) => void;
  occupancyOverlay?: OccupancyOverlayConfig;
}

function getEffectivePolygon(
  cand: DiscoveryCandidate,
  decision?: DraftDecisionInput
): number[][] {
  if (decision?.corrected_polygon_norm && decision.corrected_polygon_norm.length >= 3) {
    return decision.corrected_polygon_norm;
  }
  return cand.polygon_norm;
}

function getOccupancyVisualStyle(state: OccupancyStateValue | undefined) {
  // Strictly enforce semantics: AVAILABLE=green, OCCUPIED=red, UNKNOWN=neutral amber (never green!)
  if (state === 'AVAILABLE') {
    return {
      stroke: '#10B981',
      fill: 'rgba(16, 185, 129, 0.30)',
      badgeBg: 'rgba(6, 78, 59, 0.90)',
      shortState: 'AVAIL',
    };
  }
  if (state === 'OCCUPIED') {
    return {
      stroke: '#EF4444',
      fill: 'rgba(239, 68, 68, 0.34)',
      badgeBg: 'rgba(127, 29, 29, 0.92)',
      shortState: 'OCC',
    };
  }
  return {
    stroke: '#F59E0B',
    fill: 'rgba(245, 158, 11, 0.24)',
    badgeBg: 'rgba(120, 53, 15, 0.90)',
    shortState: 'UNK',
  };
}

function getPolygonStrokeAndFill(
  cand: DiscoveryCandidate,
  decision: DraftDecisionInput | undefined,
  isSelected: boolean,
  isValidGeo: boolean
) {
  if (!isValidGeo) {
    return {
      stroke: '#EF4444',
      fill: 'rgba(239, 68, 68, 0.25)',
      strokeDasharray: '5 3',
    };
  }

  const eff = decision?.decision;
  if (eff === 'ACCEPTED') {
    return {
      stroke: '#10B981',
      fill: isSelected ? 'rgba(16, 185, 129, 0.36)' : 'rgba(16, 185, 129, 0.20)',
    };
  }
  if (eff === 'CORRECTED_AND_ACCEPTED') {
    return {
      stroke: '#14B8A6',
      fill: isSelected ? 'rgba(20, 184, 166, 0.40)' : 'rgba(20, 184, 166, 0.24)',
    };
  }
  if (eff === 'REJECTED') {
    return {
      stroke: '#F43F5E',
      fill: isSelected ? 'rgba(244, 63, 94, 0.30)' : 'rgba(244, 63, 94, 0.14)',
      strokeDasharray: '4 3',
    };
  }
  if (eff === 'NEEDS_REVIEW' || cand.status === 'NEEDS_REVIEW') {
    return {
      stroke: '#F59E0B',
      fill: isSelected ? 'rgba(245, 158, 11, 0.35)' : 'rgba(245, 158, 11, 0.18)',
    };
  }
  if (cand.status === 'REJECTED') {
    return {
      stroke: '#F43F5E',
      fill: 'rgba(244, 63, 94, 0.14)',
      strokeDasharray: '4 3',
    };
  }
  return {
    stroke: '#22C55E',
    fill: isSelected ? 'rgba(34, 197, 94, 0.34)' : 'rgba(34, 197, 94, 0.16)',
  };
}

export const SpaceDiscoveryCanvas: React.FC<Props> = ({
  imageUrl,
  mediaElement,
  frameWidth,
  frameHeight,
  candidates,
  visibleCandidateIds,
  localDecisions,
  selectedCandidateId,
  isEditingVertices,
  onSelectCandidate,
  onChangeVertices,
  onCommitVertices,
  occupancyOverlay,
}) => {
  const svgRef = useRef<SVGSVGElement | null>(null);
  const [draggingVertexIdx, setDraggingVertexIdx] = useState<number | null>(null);

  const safeW = frameWidth > 0 ? frameWidth : 546;
  const safeH = frameHeight > 0 ? frameHeight : 360;

  const clientToNorm = (clientX: number, clientY: number): [number, number] | null => {
    const svgEl = svgRef.current;
    if (!svgEl) return null;
    const rect = svgEl.getBoundingClientRect();
    if (!rect || rect.width <= 0 || rect.height <= 0) return null;
    const nx = clamp01((clientX - rect.left) / rect.width);
    const ny = clamp01((clientY - rect.top) / rect.height);
    return [Number(nx.toFixed(4)), Number(ny.toFixed(4))];
  };

  const selectedCandidate = candidates.find((c) => c.candidate_id === selectedCandidateId) || null;
  const selectedDecision = selectedCandidate ? localDecisions[selectedCandidate.candidate_id] : undefined;

  const handleSvgPointerMove = (e: React.PointerEvent<SVGSVGElement>) => {
    if (occupancyOverlay || draggingVertexIdx === null || !selectedCandidate || !isEditingVertices) {
      return;
    }
    const pt = clientToNorm(e.clientX, e.clientY);
    if (!pt) return;
    const curPoly = getEffectivePolygon(selectedCandidate, selectedDecision);
    const updated = curPoly.map((v, idx) => (idx === draggingVertexIdx ? pt : v));
    onChangeVertices(selectedCandidate.candidate_id, updated);
  };

  const handleSvgPointerUp = () => {
    if (!occupancyOverlay && draggingVertexIdx !== null && selectedCandidate && isEditingVertices) {
      const curPoly = getEffectivePolygon(selectedCandidate, localDecisions[selectedCandidate.candidate_id]);
      onCommitVertices?.(selectedCandidate.candidate_id, curPoly);
    }
    setDraggingVertexIdx(null);
  };

  return (
    <div
      data-testid={occupancyOverlay ? 'occupancy-overlay-container' : 'discovery-overlay-container'}
      className="relative w-full overflow-hidden rounded-2xl border border-[#1F2937] bg-[#0B0F17] shadow-xl"
      style={{ aspectRatio: `${safeW} / ${safeH}` }}
    >
      {mediaElement ? (
        mediaElement
      ) : imageUrl ? (
        <img
          src={imageUrl}
          alt="Representative parking lot frame for space discovery"
          data-testid="discovery-representative-image"
          className="block h-full w-full select-none object-fill"
          draggable={false}
        />
      ) : (
        <div className="flex h-full w-full items-center justify-center text-xs text-[#94A3B8]">
          Loading visual frame...
        </div>
      )}

      <svg
        ref={svgRef}
        data-testid={occupancyOverlay ? 'occupancy-polygon-svg' : 'discovery-polygon-svg'}
        viewBox={`0 0 ${safeW} ${safeH}`}
        preserveAspectRatio="none"
        onPointerMove={handleSvgPointerMove}
        onPointerUp={handleSvgPointerUp}
        onPointerLeave={handleSvgPointerUp}
        className={`absolute inset-0 h-full w-full touch-none ${
          occupancyOverlay ? 'pointer-events-none' : ''
        }`}
      >
        {occupancyOverlay
          ? occupancyOverlay.spaces.map((space) => {
              const st = occupancyOverlay.states[space.draft_space_id];
              const occState = st?.occupancy_state || 'UNKNOWN';
              const vis = getOccupancyVisualStyle(occState);
              const isSelected = occupancyOverlay.selectedDraftSpaceId === space.draft_space_id;
              const pointsStr = space.polygon_norm
                .map((p) => `${(p[0] * safeW).toFixed(2)},${(p[1] * safeH).toFixed(2)}`)
                .join(' ');
              const [cx, cy] = computePolygonCentroid(space.polygon_norm);
              const labelX = cx * safeW;
              const labelY = cy * safeH;
              const shortDraft = space.draft_space_id.replace('DRAFT-', '');

              return (
                <g
                  key={space.draft_space_id}
                  data-testid={`occupancy-poly-${space.draft_space_id}`}
                  data-occupancy-state={occState}
                  onClick={() => occupancyOverlay.onSelectDraftSpace?.(space.draft_space_id)}
                  className="cursor-pointer pointer-events-auto"
                >
                  <polygon
                    points={pointsStr}
                    fill={vis.fill}
                    stroke={isSelected ? '#FFFFFF' : vis.stroke}
                    strokeWidth={isSelected ? 2.6 : 1.8}
                  />
                  <rect
                    x={Math.max(1, labelX - 28)}
                    y={Math.max(1, labelY - 9)}
                    width={56}
                    height={16}
                    rx={3}
                    fill={vis.badgeBg}
                    stroke={vis.stroke}
                    strokeWidth={0.9}
                  />
                  <text
                    x={labelX}
                    y={labelY + 2}
                    textAnchor="middle"
                    fontSize="8"
                    fontWeight="700"
                    fill="#F8FAFC"
                  >
                    {`${shortDraft}:${vis.shortState}`}
                  </text>
                </g>
              );
            })
          : candidates.map((cand) => {
              const isVisible = !visibleCandidateIds || visibleCandidateIds.has(cand.candidate_id);
              const decision = localDecisions[cand.candidate_id];
              const activePoly = getEffectivePolygon(cand, decision);
              const geoCheck = validatePolygonNormClient(activePoly);
              const isSelected = cand.candidate_id === selectedCandidateId;
              const style = getPolygonStrokeAndFill(cand, decision, isSelected, geoCheck.valid);

              const pointsStr = activePoly
                .map((p) => `${(p[0] * safeW).toFixed(2)},${(p[1] * safeH).toFixed(2)}`)
                .join(' ');
              const [cx, cy] = computePolygonCentroid(activePoly);
              const labelX = cx * safeW;
              const labelY = cy * safeH;
              const shortId = cand.candidate_id.replace('CANDIDATE-', 'C');

              return (
                <g
                  key={cand.candidate_id}
                  data-testid={`canvas-candidate-${cand.candidate_id}`}
                  style={{ opacity: isVisible ? 1 : 0.18 }}
                  onClick={() => onSelectCandidate(cand.candidate_id)}
                  className="cursor-pointer"
                >
                  <polygon
                    points={pointsStr}
                    fill={style.fill}
                    stroke={isSelected ? '#FFFFFF' : style.stroke}
                    strokeWidth={isSelected ? 2.6 : 1.6}
                    strokeDasharray={style.strokeDasharray}
                  />
                  {isSelected && (
                    <polygon
                      points={pointsStr}
                      fill="none"
                      stroke={style.stroke}
                      strokeWidth={1.3}
                    />
                  )}
                  <rect
                    x={Math.max(1, labelX - 18)}
                    y={Math.max(1, labelY - 9)}
                    width={36}
                    height={15}
                    rx={3}
                    fill="rgba(11, 15, 23, 0.85)"
                    stroke={style.stroke}
                    strokeWidth={0.8}
                  />
                  <text
                    x={labelX}
                    y={labelY + 2}
                    textAnchor="middle"
                    fontSize="8.5"
                    fontWeight="700"
                    fill="#F8FAFC"
                  >
                    {shortId}
                  </text>
                </g>
              );
            })}

        {/* Interactive Draggable Vertex Handles for Selected Candidate in Edit Mode */}
        {!occupancyOverlay &&
          isEditingVertices &&
          selectedCandidate &&
          getEffectivePolygon(selectedCandidate, selectedDecision).map((pt, idx) => {
            const vx = pt[0] * safeW;
            const vy = pt[1] * safeH;
            return (
              <circle
                key={`${selectedCandidate.candidate_id}-v-${idx}`}
                data-testid={`vertex-handle-${idx}`}
                cx={vx}
                cy={vy}
                r={5.5}
                fill="#14B8A6"
                stroke="#FFFFFF"
                strokeWidth={1.8}
                className="cursor-grab active:cursor-grabbing"
                onPointerDown={(e) => {
                  e.stopPropagation();
                  setDraggingVertexIdx(idx);
                }}
              />
            );
          })}
      </svg>
    </div>
  );
};
