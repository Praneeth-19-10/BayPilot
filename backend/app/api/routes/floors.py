from fastapi import APIRouter, Depends, HTTPException, status
from sqlalchemy.orm import Session
from backend.app.database.session import get_db
from backend.app.models.entities import Floor
from backend.app.schemas.schemas import FloorSummary
from backend.app.services.availability_service import compute_single_floor_availability

router = APIRouter(prefix="/api/floors", tags=["Floors"])


@router.get("/{floor_id}", response_model=FloorSummary)
def get_floor_details(floor_id: int, db: Session = Depends(get_db)):
    fl = db.query(Floor).filter(Floor.id == floor_id).first()
    if not fl:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Floor not found")

    floor_summary, _ = compute_single_floor_availability(db, fl)
    return floor_summary
