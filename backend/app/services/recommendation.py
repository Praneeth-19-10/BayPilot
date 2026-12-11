from typing import List, Optional, Set, Tuple
from sqlalchemy.orm import Session
from datetime import datetime, timezone
from backend.app.models.entities import ParkingSlot, Reservation, PhysicalStatus, ReservationStatus, BayType
from backend.app.schemas.schemas import RecommendedSlot, ParkingSlotResponse
from backend.app.services.availability_service import _fetch_blocking_state_by_slot, is_slot_bookable
from backend.app.services.occupancy_freshness_service import compute_effective_slot_states

def evaluate_slot_eligibility(
    slot: ParkingSlot,
    active_reservations: List[Reservation],
    need_ev: bool,
    need_accessible: bool,
    vehicle_type: str,
    *,
    effective_physical_status: Optional[str] = None,
    has_blocking_session: bool = False,
) -> Tuple[bool, float, List[str]]:
    """
    Evaluates whether a slot can be recommended and calculates a weighted score (0 - 100).
    Higher score = better recommendation.
    """
    eff_status = effective_physical_status or slot.physical_status

    # 1. Hard filters
    if not slot.is_active:
        return False, 0.0, ["Slot is inactive"]
    if eff_status == PhysicalStatus.MAINTENANCE.value or getattr(slot, "is_maintenance", False):
        return False, 0.0, ["Slot is under maintenance"]
    if eff_status == PhysicalStatus.UNKNOWN.value:
        return False, 0.0, ["Slot sensor status is unknown"]
    if eff_status == PhysicalStatus.OCCUPIED.value:
        return False, 0.0, ["Slot is physically occupied"]
    if has_blocking_session:
        return False, 0.0, ["Slot has an active parking session"]

    # Check if reserved (including CONFIRMED, CHECKED_IN, or unexpired PENDING_PAYMENT)
    is_reserved = any(
        r.slot_id == slot.id
        for r in active_reservations
    )
    if is_reserved:
        return False, 0.0, ["Slot has an active reservation"]

    reasons = []
    base_score = 60.0  # Baseline score for an available slot

    # 2. EV requirement matching
    if need_ev:
        if slot.bay_type == BayType.EV.value:
            base_score += 25.0
            reasons.append("Equipped with dedicated High-Speed EV Charging")
        else:
            # Heavily penalize non-EV if EV is explicitly required
            base_score -= 30.0
            reasons.append("Standard bay (No EV charger)")
    elif slot.bay_type == BayType.EV.value:
        # Reserve EV bays for EV vehicles if possible
        base_score -= 10.0
        reasons.append("EV priority bay reserved for electric vehicles")

    # 3. Accessible requirement matching
    if need_accessible:
        if slot.bay_type == BayType.ACCESSIBLE.value:
            base_score += 30.0
            reasons.append("Wide accessible space near elevator & barrier-free path")
        else:
            base_score -= 25.0
    elif slot.bay_type == BayType.ACCESSIBLE.value:
        # Save accessible spaces for accessible drivers
        base_score -= 15.0
        reasons.append("Designated accessible bay reserved for priority permit holders")

    # 4. Proximity / Walking distance scoring
    # Distance usually ranges 5m to 80m. Closest to entrance gets up to +15 pts.
    dist = slot.distance_to_entrance if slot.distance_to_entrance else 30.0
    distance_bonus = max(0.0, (60.0 - dist) * 0.25)
    base_score += distance_bonus

    if dist <= 15.0:
        reasons.append(f"Prime location: Only {int(dist)}m walking distance to mall entrance elevator")
    elif dist <= 30.0:
        reasons.append(f"Convenient spot: {int(dist)}m walk to main mall elevators")
    else:
        reasons.append(f"Spacious bay located {int(dist)}m from entrance")

    # 5. Vehicle type compatibility
    if vehicle_type == "motorcycle" and slot.bay_type == BayType.COMPACT.value:
        base_score += 10.0
        reasons.append("Optimized bay size for two-wheelers")
    elif vehicle_type in ["suv", "truck"] and slot.bay_type == BayType.COMPACT.value:
        base_score -= 20.0
        reasons.append("Compact bay might be tight for large vehicles")

    # Clamp score to 0 - 100
    final_score = min(100.0, max(0.0, round(base_score, 1)))
    return True, final_score, reasons


def get_parking_recommendations(
    db: Session,
    floor_id: int,
    vehicle_type: str = "car",
    need_ev: bool = False,
    need_accessible: bool = False,
    limit: int = 4
) -> Tuple[Optional[RecommendedSlot], List[RecommendedSlot], int]:
    """
    Evaluates all slots on the specified floor and returns the best recommended slot
    along with ranked alternatives.
    """
    now = datetime.now(timezone.utc)
    slots = db.query(ParkingSlot).filter(
        ParkingSlot.floor_id == floor_id,
        ParkingSlot.is_active == True
    ).all()

    slot_ids = [s.id for s in slots]
    effective_states = compute_effective_slot_states(db, slots, now=now)
    res_by_slot, active_session_slot_ids = _fetch_blocking_state_by_slot(db, slot_ids, now=now)

    evaluated_candidates: List[RecommendedSlot] = []

    for slot in slots:
        eff_status = effective_states.get(slot.id, {}).get("effective_physical_status", slot.physical_status)
        if not is_slot_bookable(slot, res_by_slot, active_session_slot_ids, effective_states=effective_states):
            continue
        eligible, score, reasons = evaluate_slot_eligibility(
            slot=slot,
            active_reservations=res_by_slot.get(slot.id, []),
            need_ev=need_ev,
            need_accessible=need_accessible,
            vehicle_type=vehicle_type,
            effective_physical_status=eff_status,
            has_blocking_session=(slot.id in active_session_slot_ids),
        )
        if eligible:
            slot_res = ParkingSlotResponse(
                id=slot.id,
                floor_id=slot.floor_id,
                zone_id=slot.zone_id,
                slot_code=slot.slot_code,
                bay_type=slot.bay_type,
                physical_status=eff_status,
                is_reserved=False,
                distance_to_entrance=slot.distance_to_entrance or 25.0,
                x_pos=slot.x_pos,
                y_pos=slot.y_pos,
                width=slot.width,
                height=slot.height,
                rotation=slot.rotation,
                is_active=slot.is_active
            )
            evaluated_candidates.append(
                RecommendedSlot(
                    slot=slot_res,
                    score=score,
                    distance=slot.distance_to_entrance or 25.0,
                    reasons=reasons
                )
            )

    # Sort candidates by score descending, then by distance ascending
    evaluated_candidates.sort(key=lambda c: (-c.score, c.distance))

    best_match = evaluated_candidates[0] if evaluated_candidates else None
    alternatives = evaluated_candidates[1:limit] if len(evaluated_candidates) > 1 else []

    return best_match, alternatives, len(evaluated_candidates)
