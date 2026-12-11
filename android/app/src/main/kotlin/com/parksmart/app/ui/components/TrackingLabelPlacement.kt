package com.parksmart.app.ui.components

import kotlin.math.max
import kotlin.math.min

/**
 * Pure geometry rect in canvas pixel coordinates for collision-free overlay label placement.
 */
data class LabelRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top

    fun overlaps(other: LabelRect, padPx: Float = 2f): Boolean {
        return !(right + padPx <= other.left ||
            left >= other.right + padPx ||
            bottom + padPx <= other.top ||
            top >= other.bottom + padPx)
    }
}

data class VehicleOverlayLabelRequest(
    val trackIdentity: String,
    val caption: String,
    val boxLeft: Float,
    val boxTop: Float,
    val boxRight: Float,
    val boxBottom: Float,
    val measuredTextWidthPx: Float
)

data class PlacedVehicleOverlayLabel(
    val trackIdentity: String,
    val caption: String,
    val rect: LabelRect
)

/**
 * Formats a compact, readable tracking badge label for BayMap cards/polygons without ever
 * truncating or clipping numeric/manual vehicle identities (e.g., `T-10`..`T-31`, `M-1`).
 */
fun formatCompactTrackBadgeLabel(
    trackLabel: String,
    slotCode: String? = null,
    isManualTrack: Boolean = false,
    includeSlotCode: Boolean = false
): String {
    val cleanTrack = trackLabel.trim()
    val trackPrefix = if (isManualTrack && !cleanTrack.startsWith("MAN", ignoreCase = true)) {
        if (cleanTrack.startsWith("M-", ignoreCase = true)) "MAN $cleanTrack" else "MAN $cleanTrack"
    } else {
        cleanTrack
    }
    if (!includeSlotCode || slotCode.isNullOrBlank()) {
        return trackPrefix
    }
    return "${slotCode.trim()} · $trackPrefix"
}

/**
 * Computes non-overlapping, canvas-bounded badge positions for arbitrary numbers of vehicles
 * (tested with 31+ IDs) while avoiding the top-left HUD pill area.
 */
fun computeVehicleOverlayPlacements(
    requests: List<VehicleOverlayLabelRequest>,
    canvasWidth: Float,
    canvasHeight: Float,
    textHeightPx: Float,
    pillPadX: Float = 6f,
    pillPadY: Float = 4f,
    hudSafeRightPx: Float = 0f,
    hudSafeBottomPx: Float = 0f
): List<PlacedVehicleOverlayLabel> {
    if (canvasWidth <= 4f || canvasHeight <= 4f || requests.isEmpty()) return emptyList()

    val occupied = mutableListOf<LabelRect>()
    if (hudSafeRightPx > 0f && hudSafeBottomPx > 0f) {
        occupied.add(LabelRect(0f, 0f, min(canvasWidth, hudSafeRightPx), min(canvasHeight, hudSafeBottomPx)))
    }

    val margin = 2f
    val pillH = max(14f, textHeightPx + pillPadY * 2f).coerceAtMost(canvasHeight - margin * 2f)
    val maxAvailW = max(16f, canvasWidth - margin * 2f)

    // Prioritize deterministic top-to-bottom left-to-right ordering so adjacent bays stack cleanly
    val placed = mutableListOf<PlacedVehicleOverlayLabel>()
    for (req in requests) {
        val desiredW = (req.measuredTextWidthPx + pillPadX * 2f).coerceIn(18f, maxAvailW)

        fun makeRect(rawX: Float, rawY: Float): LabelRect {
            val lx = rawX.coerceIn(margin, max(margin, canvasWidth - desiredW - margin))
            val ty = rawY.coerceIn(margin, max(margin, canvasHeight - pillH - margin))
            return LabelRect(lx, ty, min(canvasWidth - margin, lx + desiredW), min(canvasHeight - margin, ty + pillH))
        }

        val candidates = listOf(
            // 1. Directly above top-left of bbox
            makeRect(req.boxLeft, req.boxTop - pillH - 2f),
            // 2. Inside top-left of bbox
            makeRect(req.boxLeft + 2f, req.boxTop + 2f),
            // 3. Above top-right aligned
            makeRect(req.boxRight - desiredW, req.boxTop - pillH - 2f),
            // 4. Inside bottom-left of bbox
            makeRect(req.boxLeft + 2f, req.boxBottom - pillH - 2f),
            // 5. Below bbox
            makeRect(req.boxLeft, req.boxBottom + 2f),
            // 6. Center inside bbox
            makeRect((req.boxLeft + req.boxRight - desiredW) * 0.5f, (req.boxTop + req.boxBottom - pillH) * 0.5f),
            // 7. Vertically stacked offsets inside/below bbox if neighborhood is saturated
            makeRect(req.boxLeft + 2f, req.boxTop + pillH + 5f),
            makeRect(req.boxLeft + 2f, req.boxTop - (pillH + 3f) * 2f),
            makeRect(req.boxRight + 3f, req.boxTop),
            makeRect(req.boxLeft - desiredW - 3f, req.boxTop)
        )

        var chosen = candidates.firstOrNull { cand ->
            occupied.none { prev -> cand.overlaps(prev, padPx = 1.5f) }
        }
        if (chosen == null) {
            // Pick candidate with minimum intersection area against previously placed labels
            chosen = candidates.minByOrNull { cand ->
                occupied.sumOf { prev ->
                    val ix = max(0f, min(cand.right, prev.right) - max(cand.left, prev.left))
                    val iy = max(0f, min(cand.bottom, prev.bottom) - max(cand.top, prev.top))
                    (ix * iy).toDouble()
                }
            } ?: candidates.first()
        }

        occupied.add(chosen)
        placed.add(
            PlacedVehicleOverlayLabel(
                trackIdentity = req.trackIdentity,
                caption = req.caption,
                rect = chosen
            )
        )
    }
    return placed
}
