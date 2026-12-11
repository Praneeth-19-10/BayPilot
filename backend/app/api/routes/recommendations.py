from fastapi import APIRouter, Depends, Query
from sqlalchemy.orm import Session
from backend.app.database.session import get_db
from backend.app.services.recommendation import get_parking_recommendations
from backend.app.schemas.schemas import RecommendationResponse

router = APIRouter(prefix="/api/parking", tags=["Smart Allocation"])

@router.get("/recommendations", response_model=RecommendationResponse)
def get_slot_recommendation(
    floor_id: int = Query(..., description="ID of the floor"),
    vehicle_type: str = Query("car", description="car, motorcycle, ev, suv"),
    need_ev: bool = Query(False, description="Require EV charging"),
    need_accessible: bool = Query(False, description="Require accessible bay"),
    db: Session = Depends(get_db)
):
    best, alts, total_evaluated = get_parking_recommendations(
        db=db,
        floor_id=floor_id,
        vehicle_type=vehicle_type,
        need_ev=need_ev,
        need_accessible=need_accessible
    )

    return RecommendationResponse(
        recommended_slot=best,
        alternative_slots=alts,
        total_available_evaluated=total_evaluated
    )
