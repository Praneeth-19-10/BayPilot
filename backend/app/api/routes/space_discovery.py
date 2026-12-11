"""
Authenticated administrator-only API routes for uploading parking videos,
managing asynchronous AI space-discovery jobs, inspecting candidate evidence,
revalidating edited polygons, and saving isolated draft parking layouts.
"""
import os
import re
from typing import Optional

from fastapi import (
    APIRouter,
    Body,
    Depends,
    File,
    Form,
    Header,
    HTTPException,
    Query,
    Request,
    UploadFile,
    status,
)
from fastapi.responses import FileResponse, Response, StreamingResponse
from sqlalchemy.orm import Session

from backend.app.core.dependencies import get_current_active_admin
from backend.app.database.session import get_db
from backend.app.models.entities import AuditLog, User
from backend.app.schemas.schemas import (
    ManualVehicleTrackInput,
    ManualVehicleTracksSaveRequest,
    OccupancyReplayStartRequest,
    SpaceDiscoveryAnalyzeRequest,
    SpaceDiscoveryApproveRequest,
    SpaceDiscoveryDraftSaveRequest,
    SpaceDiscoveryForkManualMapRequest,
    SpaceDiscoveryPublishRequest,
    SpaceDiscoveryUploadCompleteRequest,
    SpaceDiscoveryUploadInitRequest,
    SpaceDiscoveryValidatePolygonRequest,
)
from backend.app.services.occupancy_replay_service import (
    OccupancyReplayService,
    get_occupancy_replay_service,
)
from backend.app.services.space_discovery_service import (
    SpaceDiscoveryService,
    get_space_discovery_service,
)

router = APIRouter(
    prefix="/api/admin/space-discovery",
    tags=["Admin AI Space Discovery"],
)

_RANGE_HEADER_RE = re.compile(r"^bytes=(\d*)-(\d*)$")


def _record_audit(
    db: Session,
    *,
    user_id: int,
    action: str,
    entity_id: str,
    details: str,
) -> None:
    try:
        db.add(
            AuditLog(
                user_id=user_id,
                action=action,
                entity_type="SpaceDiscoveryJob",
                entity_id=entity_id,
                details=details[:1000],
            )
        )
        db.commit()
    except Exception:
        db.rollback()


@router.get("/config")
def get_discovery_config(
    admin_user: User = Depends(get_current_active_admin),
    svc: SpaceDiscoveryService = Depends(get_space_discovery_service),
):
    """Return safe upload constraints and lifecycle metadata for administrators."""
    return svc.get_public_config()


@router.get("/jobs")
def list_discovery_jobs(
    mall_id: Optional[int] = Query(None, description="Optional facility scope filter"),
    limit: int = Query(20, ge=1, le=100),
    admin_user: User = Depends(get_current_active_admin),
    db: Session = Depends(get_db),
    svc: SpaceDiscoveryService = Depends(get_space_discovery_service),
):
    """List space-discovery jobs belonging to the authenticated administrator."""
    return svc.list_jobs(
        owner_admin_id=admin_user.id,
        db=db,
        mall_id=mall_id,
        limit=limit,
    )


@router.post("/upload", status_code=status.HTTP_201_CREATED)
async def upload_discovery_video(
    file: UploadFile = File(...),
    mall_id: Optional[int] = Form(None),
    floor_id: Optional[int] = Form(None),
    allow_duplicate: bool = Form(False),
    admin_user: User = Depends(get_current_active_admin),
    db: Session = Depends(get_db),
    svc: SpaceDiscoveryService = Depends(get_space_discovery_service),
):
    """
    Stream and validate an uploaded parking video (MP4/AVI/MOV), returning a
    server-generated job ID in `UPLOADED` state. Never runs full CPU analysis
    synchronously inside the HTTP request.
    """
    job_payload = await svc.handle_video_upload(
        file,
        owner_admin_id=admin_user.id,
        owner_admin_email=admin_user.email,
        db=db,
        mall_id=mall_id,
        floor_id=floor_id,
        allow_duplicate=allow_duplicate,
    )
    _record_audit(
        db,
        user_id=admin_user.id,
        action="SPACE_DISCOVERY_VIDEO_UPLOADED",
        entity_id=job_payload["job_id"],
        details=(
            f"Admin {admin_user.email} uploaded '{job_payload['video']['original_filename']}' "
            f"({job_payload['video']['width']}x{job_payload['video']['height']}, "
            f"{job_payload['video']['duration_seconds']}s, duplicate_reused={job_payload['duplicate_reused']})"
        ),
    )
    return job_payload


@router.post("/upload/init", status_code=status.HTTP_200_OK)
def init_chunked_discovery_upload(
    body: SpaceDiscoveryUploadInitRequest,
    admin_user: User = Depends(get_current_active_admin),
    db: Session = Depends(get_db),
    svc: SpaceDiscoveryService = Depends(get_space_discovery_service),
):
    """Initialize or resume a checksum-verified chunked video upload session."""
    return svc.init_chunked_upload(
        filename=body.filename,
        total_bytes=body.total_bytes,
        sha256=body.sha256,
        owner_admin_id=admin_user.id,
        db=db,
        mall_id=body.mall_id,
        floor_id=body.floor_id,
        chunk_size=body.chunk_size,
        allow_duplicate=body.allow_duplicate,
        workflow_type=body.workflow_type,
        map_name=body.map_name,
    )


@router.post("/jobs/{job_id}/fork-manual-map", status_code=status.HTTP_201_CREATED)
def fork_manual_map_from_existing_video(
    job_id: str,
    body: Optional[SpaceDiscoveryForkManualMapRequest] = Body(default=None),
    admin_user: User = Depends(get_current_active_admin),
    db: Session = Depends(get_db),
    svc: SpaceDiscoveryService = Depends(get_space_discovery_service),
):
    """Create a fresh, isolated New Map session reusing an already uploaded parking video."""
    req = body or SpaceDiscoveryForkManualMapRequest()
    job_payload = svc.fork_manual_map_from_job(
        job_id,
        owner_admin_id=admin_user.id,
        owner_admin_email=admin_user.email,
        db=db,
        mall_id=req.mall_id,
        floor_id=req.floor_id,
        map_name=req.map_name,
    )
    _record_audit(
        db,
        user_id=admin_user.id,
        action="NEW_MANUAL_MAP_INITIALIZED",
        entity_id=job_payload["job_id"],
        details=(
            f"Admin {admin_user.email} started New Map '{job_payload.get('map_name') or job_payload['job_id']}' "
            f"from existing video job {job_id}"
        ),
    )
    return job_payload


@router.put("/upload/{upload_session_id}/chunk")
async def upload_discovery_chunk(
    upload_session_id: str,
    request: Request,
    offset: int = Query(..., ge=0),
    admin_user: User = Depends(get_current_active_admin),
    svc: SpaceDiscoveryService = Depends(get_space_discovery_service),
):
    """Append or retry a contiguous byte chunk for an initialized upload session."""
    raw_bytes = await request.body()
    return svc.receive_upload_chunk(
        upload_session_id=upload_session_id,
        offset=offset,
        chunk_bytes=raw_bytes,
        owner_admin_id=admin_user.id,
    )


@router.post("/upload/{upload_session_id}/complete", status_code=status.HTTP_201_CREATED)
def complete_chunked_discovery_upload(
    upload_session_id: str,
    body: Optional[SpaceDiscoveryUploadCompleteRequest] = Body(default=None),
    admin_user: User = Depends(get_current_active_admin),
    db: Session = Depends(get_db),
    svc: SpaceDiscoveryService = Depends(get_space_discovery_service),
):
    """Verify full byte size and SHA-256 checksum, probe media stream, and register job."""
    req = body or SpaceDiscoveryUploadCompleteRequest()
    job_payload = svc.complete_chunked_upload(
        upload_session_id=upload_session_id,
        expected_sha256=req.sha256,
        owner_admin_id=admin_user.id,
        owner_admin_email=admin_user.email,
        db=db,
        allow_duplicate=req.allow_duplicate,
    )
    _record_audit(
        db,
        user_id=admin_user.id,
        action="SPACE_DISCOVERY_VIDEO_UPLOADED",
        entity_id=job_payload["job_id"],
        details=(
            f"Admin {admin_user.email} uploaded chunked video '{job_payload['video']['original_filename']}' "
            f"({job_payload['video']['width']}x{job_payload['video']['height']}, "
            f"{job_payload['video']['duration_seconds']}s, duplicate_reused={job_payload['duplicate_reused']})"
        ),
    )
    return job_payload


@router.delete("/upload/{upload_session_id}")
def cancel_chunked_discovery_upload(
    upload_session_id: str,
    admin_user: User = Depends(get_current_active_admin),
    svc: SpaceDiscoveryService = Depends(get_space_discovery_service),
):
    """Abort an incomplete chunked upload and clean temporary staging bytes."""
    return svc.cancel_chunked_upload(
        upload_session_id=upload_session_id,
        owner_admin_id=admin_user.id,
    )


@router.post("/jobs/{job_id}/retry", status_code=status.HTTP_202_ACCEPTED)
def retry_discovery_analysis(
    job_id: str,
    body: Optional[SpaceDiscoveryAnalyzeRequest] = Body(default=None),
    admin_user: User = Depends(get_current_active_admin),
    db: Session = Depends(get_db),
    svc: SpaceDiscoveryService = Depends(get_space_discovery_service),
):
    """Re-queue a FAILED or CANCELLED discovery job cleanly without re-uploading."""
    sample_count = body.sample_count if body is not None else 12
    job_payload = svc.retry_analysis(
        job_id,
        owner_admin_id=admin_user.id,
        sample_count=sample_count,
    )
    _record_audit(
        db,
        user_id=admin_user.id,
        action="SPACE_DISCOVERY_ANALYSIS_RETRIED",
        entity_id=job_payload["job_id"],
        details=f"Admin {admin_user.email} retried discovery analysis (sample_count={sample_count})",
    )
    return job_payload


@router.get("/jobs/{job_id}/frame")
def get_discovery_video_frame(
    job_id: str,
    timestamp_seconds: float = Query(0.0, ge=0.0),
    admin_user: User = Depends(get_current_active_admin),
    svc: SpaceDiscoveryService = Depends(get_space_discovery_service),
):
    """Extract an upright oriented JPEG frame at the requested timestamp for manual review or replay fallback."""
    jpeg_bytes = svc.extract_job_frame_jpeg(
        job_id,
        timestamp_seconds=timestamp_seconds,
        owner_admin_id=admin_user.id,
    )
    return Response(
        content=jpeg_bytes,
        media_type="image/jpeg",
        headers={"Cache-Control": "private, no-store"},
    )


@router.post("/jobs/{job_id}/analyze", status_code=status.HTTP_202_ACCEPTED)
def start_discovery_analysis(
    job_id: str,
    body: Optional[SpaceDiscoveryAnalyzeRequest] = Body(default=None),
    admin_user: User = Depends(get_current_active_admin),
    db: Session = Depends(get_db),
    svc: SpaceDiscoveryService = Depends(get_space_discovery_service),
):
    """Enqueue background geometric parking-space discovery for an uploaded video."""
    sample_count = body.sample_count if body is not None else 12
    job_payload = svc.start_analysis(
        job_id,
        owner_admin_id=admin_user.id,
        sample_count=sample_count,
    )
    _record_audit(
        db,
        user_id=admin_user.id,
        action="SPACE_DISCOVERY_ANALYSIS_QUEUED",
        entity_id=job_payload["job_id"],
        details=f"Admin {admin_user.email} queued space discovery (status={job_payload['status']}, sample_count={sample_count})",
    )
    return job_payload


@router.get("/jobs/{job_id}")
def get_discovery_job(
    job_id: str,
    admin_user: User = Depends(get_current_active_admin),
    svc: SpaceDiscoveryService = Depends(get_space_discovery_service),
):
    """Retrieve status, metadata, candidates, and artifact URLs for an owned job."""
    return svc.get_job(job_id, owner_admin_id=admin_user.id)


@router.post("/jobs/{job_id}/cancel")
def cancel_discovery_job(
    job_id: str,
    admin_user: User = Depends(get_current_active_admin),
    db: Session = Depends(get_db),
    svc: SpaceDiscoveryService = Depends(get_space_discovery_service),
):
    """Cancel an UPLOADED, QUEUED, or ANALYZING job owned by the current admin."""
    job_payload = svc.cancel_job(job_id, owner_admin_id=admin_user.id)
    _record_audit(
        db,
        user_id=admin_user.id,
        action="SPACE_DISCOVERY_JOB_CANCELLED",
        entity_id=job_payload["job_id"],
        details=f"Admin {admin_user.email} cancelled space discovery job",
    )
    return job_payload


@router.get("/jobs/{job_id}/video")
def stream_discovery_video(
    job_id: str,
    range_header: Optional[str] = Header(default=None, alias="Range"),
    admin_user: User = Depends(get_current_active_admin),
    svc: SpaceDiscoveryService = Depends(get_space_discovery_service),
):
    """
    Authenticated streaming of an uploaded video for candidate inspection only
    (supports HTTP Range requests and never exposes server paths).
    """
    vpath, media_type = svc.get_video_file_info(job_id, owner_admin_id=admin_user.id)
    file_size = os.path.getsize(vpath)

    def _iter_file(start: int, length: int):
        chunk_size = 65536
        with open(vpath, "rb") as fh:
            fh.seek(start)
            remaining = length
            while remaining > 0:
                chunk = fh.read(min(chunk_size, remaining))
                if not chunk:
                    break
                remaining -= len(chunk)
                yield chunk

    common_headers = {
        "Accept-Ranges": "bytes",
        "Cache-Control": "private, no-store",
    }

    if range_header:
        match = _RANGE_HEADER_RE.match(range_header.strip())
        if not match:
            raise HTTPException(
                status_code=status.HTTP_416_RANGE_NOT_SATISFIABLE,
                detail="Malformed Range header",
            )
        start_str, end_str = match.groups()
        start = int(start_str) if start_str else 0
        end = int(end_str) if end_str else file_size - 1
        if start >= file_size or end < start or end >= file_size:
            raise HTTPException(
                status_code=status.HTTP_416_RANGE_NOT_SATISFIABLE,
                detail="Requested byte range out of bounds",
            )
        content_len = end - start + 1
        headers = {
            **common_headers,
            "Content-Range": f"bytes {start}-{end}/{file_size}",
            "Content-Length": str(content_len),
        }
        return StreamingResponse(
            _iter_file(start, content_len),
            status_code=status.HTTP_206_PARTIAL_CONTENT,
            media_type=media_type,
            headers=headers,
        )

    headers = {
        **common_headers,
        "Content-Length": str(file_size),
    }
    return StreamingResponse(
        _iter_file(0, file_size),
        status_code=status.HTTP_200_OK,
        media_type=media_type,
        headers=headers,
    )


@router.get("/jobs/{job_id}/artifacts/{artifact_key}")
def get_discovery_artifact(
    job_id: str,
    artifact_key: str,
    admin_user: User = Depends(get_current_active_admin),
    svc: SpaceDiscoveryService = Depends(get_space_discovery_service),
):
    """Serve allowlisted discovery evidence artifacts exclusively to the owning admin."""
    fpath, media_type = svc.get_artifact_path(
        job_id,
        artifact_key,
        owner_admin_id=admin_user.id,
    )
    return FileResponse(
        path=fpath,
        media_type=media_type,
        headers={"Cache-Control": "private, no-store"},
    )


@router.post("/jobs/{job_id}/validate-polygon")
def validate_candidate_polygon_endpoint(
    job_id: str,
    body: SpaceDiscoveryValidatePolygonRequest,
    admin_user: User = Depends(get_current_active_admin),
    svc: SpaceDiscoveryService = Depends(get_space_discovery_service),
):
    """Authoritatively validate edited normalized polygon coordinates against frame geometry."""
    return svc.validate_candidate_polygon(
        job_id,
        owner_admin_id=admin_user.id,
        polygon_norm=body.polygon_norm,
        other_polygons=body.other_polygons,
    )


@router.post("/jobs/{job_id}/draft")
def save_discovery_draft(
    job_id: str,
    body: SpaceDiscoveryDraftSaveRequest,
    admin_user: User = Depends(get_current_active_admin),
    db: Session = Depends(get_db),
    svc: SpaceDiscoveryService = Depends(get_space_discovery_service),
):
    """
    Validate and save an administrator-reviewed draft parking layout.
    Assigns temporary `DRAFT-A*` identifiers cleanly isolated from production
    ParkingSlot and CameraSlotMapping records.
    """
    draft_payload = svc.save_draft(
        job_id,
        owner_admin_id=admin_user.id,
        owner_admin_email=admin_user.email,
        db=db,
        mall_id=body.mall_id,
        floor_id=body.floor_id,
        camera_id=body.camera_id,
        camera_code=body.camera_code,
        reference_timestamp_seconds=body.reference_timestamp_seconds,
        reject_overlaps=body.reject_overlaps,
        decisions=[d.model_dump() for d in body.decisions],
        manual_bays=[m.model_dump() for m in body.manual_bays],
        notes=body.notes,
        map_name=body.map_name,
        workflow_type=body.workflow_type,
    )
    counts = draft_payload["summary_counts"]
    _record_audit(
        db,
        user_id=admin_user.id,
        action="SPACE_DISCOVERY_DRAFT_SAVED",
        entity_id=draft_payload["draft_id"],
        details=(
            f"Admin {admin_user.email} saved isolated draft layout {draft_payload['draft_id']} "
            f"(approved={counts['approved_total_count']}, rejected={counts['rejected_count']}, "
            f"pending={counts['needs_review_count']})"
        ),
    )
    return draft_payload


@router.get("/jobs/{job_id}/draft")
def get_discovery_draft(
    job_id: str,
    admin_user: User = Depends(get_current_active_admin),
    svc: SpaceDiscoveryService = Depends(get_space_discovery_service),
):
    """Retrieve an existing administrator-reviewed draft layout."""
    return svc.get_draft(job_id, owner_admin_id=admin_user.id)


@router.post("/jobs/{job_id}/approve")
def approve_discovery_layout(
    job_id: str,
    body: Optional[SpaceDiscoveryApproveRequest] = Body(default=None),
    admin_user: User = Depends(get_current_active_admin),
    db: Session = Depends(get_db),
    svc: SpaceDiscoveryService = Depends(get_space_discovery_service),
):
    """Promote a reviewed draft layout to explicit administrator APPROVED status (isolated from live inventory)."""
    req = body or SpaceDiscoveryApproveRequest()
    draft_payload = svc.approve_draft(
        job_id,
        owner_admin_id=admin_user.id,
        owner_admin_email=admin_user.email,
        db=db,
        mall_id=req.mall_id,
        floor_id=req.floor_id,
    )
    counts = draft_payload["summary_counts"]
    _record_audit(
        db,
        user_id=admin_user.id,
        action="SPACE_DISCOVERY_LAYOUT_APPROVED",
        entity_id=draft_payload["draft_id"],
        details=(
            f"Admin {admin_user.email} approved layout {draft_payload['draft_id']} "
            f"for mall_id={draft_payload['facility_context']['mall_id']}, "
            f"floor_id={draft_payload['facility_context']['floor_id']} "
            f"(bays={counts['approved_total_count']})"
        ),
    )
    return draft_payload


@router.post("/jobs/{job_id}/publish")
def publish_discovery_layout(
    job_id: str,
    body: Optional[SpaceDiscoveryPublishRequest] = Body(default=None),
    admin_user: User = Depends(get_current_active_admin),
    db: Session = Depends(get_db),
    svc: SpaceDiscoveryService = Depends(get_space_discovery_service),
):
    """Publish an administrator-approved bay layout into parking_slots and camera_slot_mappings."""
    req = body or SpaceDiscoveryPublishRequest()
    return svc.publish_draft(
        job_id,
        owner_admin_id=admin_user.id,
        owner_admin_email=admin_user.email,
        db=db,
        mall_id=req.mall_id,
        floor_id=req.floor_id,
        camera_id=req.camera_id,
        camera_code=req.camera_code,
        zone_id=req.zone_id,
    )


@router.get("/jobs/{job_id}/manual-tracks")
def get_manual_tracks(
    job_id: str,
    admin_user: User = Depends(get_current_active_admin),
    disc_svc: SpaceDiscoveryService = Depends(get_space_discovery_service),
    replay_svc: OccupancyReplayService = Depends(get_occupancy_replay_service),
):
    """List administrator-authored manual vehicle tracks & keyframes for a discovery job."""
    return replay_svc.list_manual_tracks(
        job_id,
        owner_admin_id=admin_user.id,
        discovery_svc=disc_svc,
    )


@router.put("/jobs/{job_id}/manual-tracks")
def replace_manual_tracks(
    job_id: str,
    body: ManualVehicleTracksSaveRequest,
    admin_user: User = Depends(get_current_active_admin),
    db: Session = Depends(get_db),
    disc_svc: SpaceDiscoveryService = Depends(get_space_discovery_service),
    replay_svc: OccupancyReplayService = Depends(get_occupancy_replay_service),
):
    """Save/replace the full list of manual vehicle tracks and keyframes for a discovery job."""
    payload = replay_svc.save_manual_tracks(
        job_id,
        [t.model_dump() for t in body.manual_tracks],
        owner_admin_id=admin_user.id,
        discovery_svc=disc_svc,
    )
    _record_audit(
        db,
        user_id=admin_user.id,
        action="SPACE_DISCOVERY_MANUAL_TRACKS_SAVED",
        entity_id=job_id,
        details=f"Admin {admin_user.email} saved {payload['count']} manual vehicle track(s) on job {job_id}",
    )
    return payload


@router.post("/jobs/{job_id}/manual-tracks")
def upsert_manual_track(
    job_id: str,
    body: ManualVehicleTrackInput,
    admin_user: User = Depends(get_current_active_admin),
    db: Session = Depends(get_db),
    disc_svc: SpaceDiscoveryService = Depends(get_space_discovery_service),
    replay_svc: OccupancyReplayService = Depends(get_occupancy_replay_service),
):
    """Create or update an individual manual vehicle track and its position keyframes."""
    payload = replay_svc.upsert_manual_track(
        job_id,
        body.model_dump(),
        owner_admin_id=admin_user.id,
        discovery_svc=disc_svc,
    )
    _record_audit(
        db,
        user_id=admin_user.id,
        action="SPACE_DISCOVERY_MANUAL_TRACK_UPSERTED",
        entity_id=f"{job_id}:{body.manual_track_id}",
        details=f"Admin {admin_user.email} upserted manual track {body.manual_track_id} ({body.vehicle_class}, keyframes={len(body.keyframes)})",
    )
    return payload


@router.delete("/jobs/{job_id}/manual-tracks/{manual_track_id}")
def delete_manual_track(
    job_id: str,
    manual_track_id: str,
    admin_user: User = Depends(get_current_active_admin),
    db: Session = Depends(get_db),
    disc_svc: SpaceDiscoveryService = Depends(get_space_discovery_service),
    replay_svc: OccupancyReplayService = Depends(get_occupancy_replay_service),
):
    """Delete an individual manual vehicle track from a discovery job."""
    payload = replay_svc.delete_manual_track(
        job_id,
        manual_track_id,
        owner_admin_id=admin_user.id,
        discovery_svc=disc_svc,
    )
    _record_audit(
        db,
        user_id=admin_user.id,
        action="SPACE_DISCOVERY_MANUAL_TRACK_DELETED",
        entity_id=f"{job_id}:{manual_track_id}",
        details=f"Admin {admin_user.email} deleted manual track {manual_track_id} on job {job_id}",
    )
    return payload


@router.post("/jobs/{job_id}/occupancy-replay", status_code=status.HTTP_202_ACCEPTED)
def start_occupancy_replay(
    job_id: str,
    body: Optional[OccupancyReplayStartRequest] = Body(default=None),
    admin_user: User = Depends(get_current_active_admin),
    db: Session = Depends(get_db),
    disc_svc: SpaceDiscoveryService = Depends(get_space_discovery_service),
    replay_svc: OccupancyReplayService = Depends(get_occupancy_replay_service),
):
    """
    Start offline YOLOv8n + MultiFrameSlotMatcher occupancy replay for a reviewed
    draft layout (supports AUTOMATIC, MANUAL, and HYBRID tracking modes).
    Never mutates production parking slots or broadcasts WebSockets.
    """
    req = body or OccupancyReplayStartRequest()
    payload = replay_svc.start_replay(
        job_id,
        owner_admin_id=admin_user.id,
        owner_admin_email=admin_user.email,
        processing_fps=req.processing_fps,
        processing_imgsz=req.processing_imgsz,
        confidence_threshold=req.confidence_threshold,
        confirmation_threshold=req.confirmation_threshold,
        unknown_threshold=req.unknown_threshold,
        tracking_mode=req.tracking_mode,
        manual_tracks_override=[t.model_dump() for t in req.manual_tracks] if req.manual_tracks is not None else None,
        discovery_svc=disc_svc,
    )
    _record_audit(
        db,
        user_id=admin_user.id,
        action="SPACE_DISCOVERY_OCCUPANCY_REPLAY_QUEUED",
        entity_id=payload["replay_id"],
        details=(
            f"Admin {admin_user.email} queued {payload.get('tracking_mode', 'AUTOMATIC')} UPLOADED_VIDEO_REPLAY on job {job_id} "
            f"(approved_bays={payload['approved_spaces_count']}, manual_tracks={payload.get('manual_track_count', 0)}, fps={req.processing_fps})"
        ),
    )
    return payload


@router.get("/jobs/{job_id}/occupancy-replays")
def list_occupancy_replays(
    job_id: str,
    admin_user: User = Depends(get_current_active_admin),
    disc_svc: SpaceDiscoveryService = Depends(get_space_discovery_service),
    replay_svc: OccupancyReplayService = Depends(get_occupancy_replay_service),
):
    """List offline occupancy replay runs belonging to the owned discovery job."""
    return replay_svc.list_replays(
        job_id,
        owner_admin_id=admin_user.id,
        discovery_svc=disc_svc,
    )


@router.get("/jobs/{job_id}/occupancy-replay/{replay_id}")
def get_occupancy_replay_status(
    job_id: str,
    replay_id: str,
    admin_user: User = Depends(get_current_active_admin),
    disc_svc: SpaceDiscoveryService = Depends(get_space_discovery_service),
    replay_svc: OccupancyReplayService = Depends(get_occupancy_replay_service),
):
    """Retrieve status, progress, latest snapshot, and performance metrics for a replay job."""
    return replay_svc.get_replay_job(
        job_id,
        replay_id,
        owner_admin_id=admin_user.id,
        discovery_svc=disc_svc,
    )


@router.get("/jobs/{job_id}/occupancy-replay/{replay_id}/timeline")
def get_occupancy_replay_timeline(
    job_id: str,
    replay_id: str,
    admin_user: User = Depends(get_current_active_admin),
    disc_svc: SpaceDiscoveryService = Depends(get_space_discovery_service),
    replay_svc: OccupancyReplayService = Depends(get_occupancy_replay_service),
):
    """Retrieve generated deterministic timestamped occupancy timeline (READY jobs only)."""
    return replay_svc.get_replay_timeline(
        job_id,
        replay_id,
        owner_admin_id=admin_user.id,
        discovery_svc=disc_svc,
    )


@router.get("/jobs/{job_id}/occupancy-replay/{replay_id}/snapshot")
def get_occupancy_replay_snapshot(
    job_id: str,
    replay_id: str,
    timestamp_seconds: Optional[float] = Query(default=None, ge=0.0),
    admin_user: User = Depends(get_current_active_admin),
    disc_svc: SpaceDiscoveryService = Depends(get_space_discovery_service),
    replay_svc: OccupancyReplayService = Depends(get_occupancy_replay_service),
):
    """Retrieve latest snapshot or reconstructed occupancy snapshot at `timestamp_seconds`."""
    return replay_svc.get_replay_snapshot(
        job_id,
        replay_id,
        owner_admin_id=admin_user.id,
        timestamp_seconds=timestamp_seconds,
        discovery_svc=disc_svc,
    )


@router.post("/jobs/{job_id}/occupancy-replay/{replay_id}/cancel")
def cancel_occupancy_replay(
    job_id: str,
    replay_id: str,
    admin_user: User = Depends(get_current_active_admin),
    db: Session = Depends(get_db),
    disc_svc: SpaceDiscoveryService = Depends(get_space_discovery_service),
    replay_svc: OccupancyReplayService = Depends(get_occupancy_replay_service),
):
    """Cancel an eligible QUEUED or ANALYZING occupancy replay job."""
    payload = replay_svc.cancel_replay(
        job_id,
        replay_id,
        owner_admin_id=admin_user.id,
        discovery_svc=disc_svc,
    )
    _record_audit(
        db,
        user_id=admin_user.id,
        action="SPACE_DISCOVERY_OCCUPANCY_REPLAY_CANCELLED",
        entity_id=payload["replay_id"],
        details=f"Admin {admin_user.email} cancelled occupancy replay on job {job_id}",
    )
    return payload

