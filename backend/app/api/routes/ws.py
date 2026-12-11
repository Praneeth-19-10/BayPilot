import json
import asyncio
import logging
from typing import Optional, Tuple
from fastapi import APIRouter, WebSocket, WebSocketDisconnect, Query
from starlette.concurrency import run_in_threadpool
from backend.app.websocket.manager import ws_manager
from backend.app.core.security import decode_access_token
from backend.app.database.session import get_db
from backend.app.models.entities import User, UserRole, Mall

router = APIRouter(tags=["Real-Time WebSockets"])
logger = logging.getLogger("parksmart.ws")

FORBIDDEN_CLIENT_ACTIONS = {
    "SUBSCRIBE",
    "UNSUBSCRIBE",
    "SWITCH_FACILITY",
    "SWITCH_MALL",
    "AUTHENTICATE",
    "PARKING_SLOT_UPDATED",
    "SLOT_OCCUPANCY_CHANGED",
    "RESERVATION_CREATED",
    "PARKING_SESSION_STARTED",
    "PARKING_SESSION_COMPLETED",
}


@router.websocket("/ws/parking")
@router.websocket("/api/ws/parking")
async def websocket_parking_endpoint(websocket: WebSocket):
    await ws_manager.connect_parking(websocket)
    try:
        while True:
            # Keep connection open; receive optional heartbeats or client pings
            data = await websocket.receive_text()
            if data == "ping":
                await websocket.send_text("pong")
    except WebSocketDisconnect:
        ws_manager.disconnect_parking(websocket)
    except Exception as e:
        logger.warning(f"WebSocket error in /ws/parking: {e}")
        ws_manager.disconnect_parking(websocket)


async def safe_ws_close(websocket: WebSocket, code: int, reason: str):
    """Safely send a WebSocket close frame without raising if client already disconnected."""
    try:
        await websocket.close(code=code, reason=reason)
    except Exception:
        pass


@router.websocket("/ws/admin")
@router.websocket("/api/ws/admin")
async def websocket_admin_endpoint(
    websocket: WebSocket,
    token: Optional[str] = Query(None),
    mall_id: Optional[str] = Query(None)
):
    """
    Authenticated administrative WebSocket endpoint with strict facility-level isolation.
    Supports in-band AUTHENTICATE frame (preferred, avoids token in URL/logs) and query param
    compatibility. Rejects unauthorized, unauthenticated, or invalid facility subscriptions with
    WebSocket close code 1008 (Policy Violation). Never logs JWT credentials or PII.
    """
    await websocket.accept()

    auth_token = token
    raw_mall_id = mall_id

    # If token was not provided in query string, await in-band AUTHENTICATE frame within 3 seconds
    if not auth_token:
        try:
            raw_msg = await asyncio.wait_for(websocket.receive_text(), timeout=3.0)
            data = json.loads(raw_msg)
            if isinstance(data, dict) and data.get("type") == "AUTHENTICATE":
                auth_token = data.get("token")
                # Only use in-band mall_id when query string did not already supply one
                if raw_mall_id is None and "mall_id" in data and data.get("mall_id") is not None:
                    raw_mall_id = str(data.get("mall_id"))
            else:
                await safe_ws_close(websocket, 1008, "Authentication token required")
                return
        except WebSocketDisconnect:
            return
        except Exception:
            await safe_ws_close(websocket, 1008, "Authentication token required")
            return

    if not auth_token or not isinstance(auth_token, str):
        await safe_ws_close(websocket, 1008, "Authentication token required")
        return

    # Decode and validate JWT
    payload = decode_access_token(auth_token)
    if not payload:
        await safe_ws_close(websocket, 1008, "Invalid or expired authentication token")
        return

    user_id = payload.get("sub")
    if not user_id:
        await safe_ws_close(websocket, 1008, "Invalid token credentials")
        return

    # Normalize & validate mall_id format before DB query
    target_mall_id: Optional[int] = None
    if raw_mall_id is not None:
        raw_str = str(raw_mall_id).strip()
        if raw_str == "":
            await safe_ws_close(websocket, 1008, "Invalid facility identifier")
            return
        try:
            target_mall_id = int(raw_str)
        except (ValueError, TypeError):
            await safe_ws_close(websocket, 1008, "Invalid facility identifier")
            return

    try:
        parsed_uid = int(user_id)
    except (ValueError, TypeError):
        await safe_ws_close(websocket, 1008, "Invalid token credentials")
        return

    def _validate_ws_admin_and_mall(
        db_dependency, uid: int, m_id: Optional[int]
    ) -> Tuple[Optional[Tuple[int, str]], Optional[str]]:
        db_gen = db_dependency()
        db = next(db_gen)
        try:
            user = db.query(User).filter(User.id == uid).first()
            if not user or not getattr(user, "is_active", True) or user.role != UserRole.ADMIN.value:
                return None, "Administrative privileges required"
            if m_id is not None:
                mall = db.query(Mall).filter(Mall.id == m_id, Mall.is_active == True).first()
                if not mall:
                    return None, "Facility does not exist or is inactive"
            return (user.id, user.email), None
        finally:
            db_gen.close()

    # Offload synchronous SQLAlchemy lookup to AnyIO worker threadpool so the main asyncio
    # event loop never deadlocks against QueuePool connection checkout/cleanup.
    db_dep = websocket.app.dependency_overrides.get(get_db, get_db)
    validated_user, err_reason = await run_in_threadpool(
        _validate_ws_admin_and_mall, db_dep, parsed_uid, target_mall_id
    )
    if err_reason or validated_user is None:
        await safe_ws_close(websocket, 1008, err_reason or "Unauthorized WebSocket connection")
        return

    user_db_id, user_email = validated_user

    # Register authenticated admin connection
    await ws_manager.connect_admin(
        websocket=websocket,
        user_id=user_db_id,
        user_email=user_email,
        mall_id=target_mall_id
    )

    try:
        while True:
            raw_incoming = await websocket.receive_text()
            if raw_incoming == "ping":
                await websocket.send_text("pong")
                continue

            # Subscription scope is strictly immutable for connection lifetime;
            # reject and never re-broadcast client-supplied events or scope changes.
            try:
                msg_obj = json.loads(raw_incoming)
                if isinstance(msg_obj, dict):
                    action = str(msg_obj.get("type") or msg_obj.get("event_type") or "").upper()
                    if action in FORBIDDEN_CLIENT_ACTIONS or "mall_id" in msg_obj:
                        logger.warning(
                            f"[WS ISOLATION] Rejected unauthorized client frame from admin user_id={user_db_id} "
                            f"(scope={'ALL_FACILITIES' if target_mall_id is None else f'FACILITY_{target_mall_id}'})"
                        )
                        await websocket.send_text(json.dumps({
                            "event_type": "ERROR",
                            "type": "ERROR",
                            "code": "SCOPE_IMMUTABLE",
                            "message": "Subscription scope is immutable and client event injection is prohibited."
                        }))
            except json.JSONDecodeError:
                pass
    except WebSocketDisconnect:
        ws_manager.disconnect_admin(websocket)
    except Exception as e:
        logger.warning(f"WebSocket error in /ws/admin: {e}")
        ws_manager.disconnect_admin(websocket)
