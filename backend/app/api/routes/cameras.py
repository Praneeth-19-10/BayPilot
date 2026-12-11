import json
import uuid
from typing import List, Optional
from datetime import datetime, timezone
from fastapi import APIRouter, Depends, HTTPException, status
from sqlalchemy.orm import Session
from backend.app.database.session import get_db
from backend.app.core.dependencies import get_current_user, get_current_active_admin
from backend.app.models.entities import AuditLog, Camera, CameraSlotMapping, CameraStatus, ParkingSlot, PhysicalStatus, User
from backend.app.schemas.schemas import (
    CameraResponse, CameraCreate, CameraUpdate, CameraSlotMappingResponse, CameraSlotMappingCreate
)
from backend.app.services.occupancy_freshness_service import transition_camera_slots_to_unknown
from backend.app.websocket.manager import ws_manager

router = APIRouter(prefix="/api/cameras", tags=["Cameras"])

def sanitize_camera_response(camera: Camera) -> CameraResponse:
    mappings = []
    for m in camera.mappings:
        poly = []
        try:
            poly = json.loads(m.polygon_coordinates)
        except Exception:
            poly = []
        mappings.append(
            CameraSlotMappingResponse(
                id=m.id,
                camera_id=m.camera_id,
                slot_id=m.slot_id,
                slot_code=m.slot.slot_code if m.slot else "N/A",
                polygon_coordinates=poly
            )
        )
    return CameraResponse(
        id=camera.id,
        mall_id=camera.mall_id,
        floor_id=camera.floor_id,
        camera_code=camera.camera_code,
        name=camera.name,
        source_type=camera.source_type,
        status=camera.status,
        confidence_threshold=camera.confidence_threshold,
        last_heartbeat=camera.last_heartbeat,
        mappings=mappings
    )

@router.get("", response_model=List[CameraResponse])
def get_cameras(
    floor_id: Optional[int] = None,
    admin_user: User = Depends(get_current_active_admin),
    db: Session = Depends(get_db)
):
    query = db.query(Camera)
    if floor_id:
        query = query.filter(Camera.floor_id == floor_id)
    cameras = query.all()
    return [sanitize_camera_response(c) for c in cameras]

@router.get("/{camera_id}", response_model=CameraResponse)
def get_camera_detail(
    camera_id: int,
    admin_user: User = Depends(get_current_active_admin),
    db: Session = Depends(get_db)
):
    cam = db.query(Camera).filter(Camera.id == camera_id).first()
    if not cam:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Camera not found")
    return sanitize_camera_response(cam)

@router.post("", response_model=CameraResponse, status_code=status.HTTP_201_CREATED)
def create_camera(
    cam_in: CameraCreate,
    admin_user: User = Depends(get_current_active_admin),
    db: Session = Depends(get_db)
):
    existing = db.query(Camera).filter(Camera.camera_code == cam_in.camera_code).first()
    if existing:
        raise HTTPException(status_code=status.HTTP_409_CONFLICT, detail="Camera code already exists")

    cam = Camera(
        mall_id=cam_in.mall_id,
        floor_id=cam_in.floor_id,
        camera_code=cam_in.camera_code,
        name=cam_in.name,
        source_type=cam_in.source_type,
        source_url=cam_in.source_url,
        confidence_threshold=cam_in.confidence_threshold or 0.35,
        status="ONLINE",
        last_heartbeat=datetime.now(timezone.utc)
    )
    db.add(cam)
    db.commit()
    db.refresh(cam)
    return sanitize_camera_response(cam)

@router.put("/{camera_id}", response_model=CameraResponse)
async def update_camera(
    camera_id: int,
    cam_up: CameraUpdate,
    admin_user: User = Depends(get_current_active_admin),
    db: Session = Depends(get_db)
):
    cam = db.query(Camera).filter(Camera.id == camera_id).first()
    if not cam:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Camera not found")

    old_status = (cam.status or "").strip().upper()
    if cam_up.name is not None:
        cam.name = cam_up.name
    if cam_up.source_type is not None:
        cam.source_type = cam_up.source_type
    if cam_up.source_url is not None:
        cam.source_url = cam_up.source_url
    if cam_up.confidence_threshold is not None:
        cam.confidence_threshold = cam_up.confidence_threshold
    if cam_up.status is not None:
        cam.status = cam_up.status.strip().upper()

    now = datetime.now(timezone.utc)
    new_status = (cam.status or "").strip().upper()
    transitioned_slots = []
    if cam_up.status is not None and new_status != CameraStatus.ONLINE.value:
        # Clear live heartbeat so background reaper does not auto-promote an OFFLINE camera back to ONLINE
        cam.last_heartbeat = None
        transitioned_slots = transition_camera_slots_to_unknown(
            db, cam, now=now, source_tag="CAMERA_OFFLINE"
        )
    elif cam_up.status is not None and new_status == CameraStatus.ONLINE.value and old_status != CameraStatus.ONLINE.value:
        # Mark recovery heartbeat timestamp without assuming AVAILABLE until live detections arrive
        cam.last_heartbeat = now

    if cam_up.status is not None and new_status != old_status:
        db.add(
            AuditLog(
                user_id=admin_user.id,
                action="CAMERA_STATUS_UPDATED",
                entity_type="Camera",
                entity_id=cam.camera_code,
                details=f"Admin {admin_user.email} updated camera {cam.camera_code} status {old_status} -> {new_status}",
            )
        )

    db.commit()
    db.refresh(cam)

    for item in transitioned_slots:
        await ws_manager.broadcast_all({
            "event_id": str(uuid.uuid4()),
            "event_type": "PARKING_SLOT_UPDATED",
            "type": "SLOT_OCCUPANCY_CHANGED",
            "slot_id": item["slot_id"],
            "slot_code": item["slot_code"],
            "floor_id": item["floor_id"],
            "mall_id": item.get("mall_id"),
            "physical_status": PhysicalStatus.UNKNOWN.value,
            "physical_occupancy_status": PhysicalStatus.UNKNOWN.value,
            "previous_status": item.get("previous_status"),
            "timestamp": now.isoformat(),
        }, mall_id=item.get("mall_id"))

    return sanitize_camera_response(cam)

@router.post("/{camera_id}/mappings", response_model=CameraSlotMappingResponse)
def save_slot_mapping(
    camera_id: int,
    mapping_in: CameraSlotMappingCreate,
    admin_user: User = Depends(get_current_active_admin),
    db: Session = Depends(get_db)
):
    cam = db.query(Camera).filter(Camera.id == camera_id).first()
    if not cam:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Camera not found")

    slot = db.query(ParkingSlot).filter(ParkingSlot.id == mapping_in.slot_id).first()
    if not slot:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Slot not found")

    existing_mapping = db.query(CameraSlotMapping).filter(
        CameraSlotMapping.camera_id == camera_id,
        CameraSlotMapping.slot_id == slot.id
    ).first()

    coords_json = json.dumps(mapping_in.polygon_coordinates)

    if existing_mapping:
        existing_mapping.polygon_coordinates = coords_json
        mapping = existing_mapping
    else:
        mapping = CameraSlotMapping(
            camera_id=camera_id,
            slot_id=slot.id,
            polygon_coordinates=coords_json
        )
        db.add(mapping)

    db.commit()
    db.refresh(mapping)

    return CameraSlotMappingResponse(
        id=mapping.id,
        camera_id=mapping.camera_id,
        slot_id=mapping.slot_id,
        slot_code=slot.slot_code,
        polygon_coordinates=mapping_in.polygon_coordinates
    )
