import json
import logging
from typing import List, Dict, Any, Optional, FrozenSet
from fastapi import WebSocket
from starlette.websockets import WebSocketState

logger = logging.getLogger("parksmart.websocket")

VALID_SCOPE_TYPES: FrozenSet[str] = frozenset({"FACILITY_SCOPED", "GLOBAL_SYSTEM", "UNKNOWN_SCOPE"})

# Strictly allow-listed non-PII, non-financial keys safe for general customer /ws/parking subscribers.
# Excludes vehicle_plate, customer_name, customer_email, user_id, qr_token, reservation_code,
# reservation_id, session_id, session_code, total_fee, overstay_penalty_fee, payment_status, audit details.
PUBLIC_PARKING_EVENT_KEYS: FrozenSet[str] = frozenset({
    "event_id",
    "event_type",
    "type",
    "legacy_type",
    "slot_id",
    "slot_code",
    "mall_id",
    "mall_name",
    "floor_id",
    "floor_code",
    "physical_occupancy_status",
    "physical_status",
    "previous_status",
    "reservation_status",
    "is_reserved",
    "barrier_open",
    "barrier_action",
    "decision",
    "authorized",
    "gate_id",
    "timestamp",
    "message",
    "disclaimer",
})


def sanitize_public_parking_event(data: Dict[str, Any]) -> Dict[str, Any]:
    """Strip PII, financial figures, and admin-only telemetry before broadcasting to customer /ws/parking."""
    return {k: v for k, v in data.items() if k in PUBLIC_PARKING_EVENT_KEYS}


def sanitize_global_system_event(data: Dict[str, Any]) -> Dict[str, Any]:
    """Ensure GLOBAL_SYSTEM telemetry omits sensitive customer/PII/QR fields."""
    blocked = {
        "vehicle_plate", "customer_name", "customer_email", "qr_token",
        "token", "password", "hashed_password", "secret", "api_key"
    }
    return {k: v for k, v in data.items() if k not in blocked}


class AdminConnection:
    """Represents an authenticated, facility-scoped administrative WebSocket session."""
    def __init__(self, websocket: WebSocket, user_id: int, user_email: str, mall_id: Optional[int] = None):
        self.websocket = websocket
        self.user_id = user_id
        self.user_email = user_email
        self.mall_id = mall_id  # None designates portfolio-wide / ALL_FACILITIES scope

    @property
    def scope_label(self) -> str:
        return f"FACILITY_{self.mall_id}" if self.mall_id is not None else "ALL_FACILITIES"


class ConnectionManager:
    def __init__(self):
        # Active connections partitioned by channel
        self.parking_connections: List[WebSocket] = []
        self.admin_connections: List[AdminConnection] = []

    async def connect_parking(self, websocket: WebSocket):
        import uuid
        from datetime import datetime, timezone
        if websocket.client_state == WebSocketState.CONNECTING:
            await websocket.accept()
        self.parking_connections.append(websocket)
        logger.info(f"Client connected to /ws/parking. Total: {len(self.parking_connections)}")
        try:
            await websocket.send_text(json.dumps({
                "event_id": str(uuid.uuid4()),
                "event_type": "CONNECTION_ESTABLISHED",
                "type": "CONNECTION_ESTABLISHED",
                "message": "Connected to ParkSmart authoritative real-time channel",
                "timestamp": datetime.now(timezone.utc).isoformat()
            }))
        except Exception as e:
            logger.warning(f"Could not send initial handshake: {e}")

    def disconnect_parking(self, websocket: WebSocket):
        if websocket in self.parking_connections:
            self.parking_connections.remove(websocket)
            logger.info(f"Client disconnected from /ws/parking. Total: {len(self.parking_connections)}")

    async def connect_admin(
        self,
        websocket: WebSocket,
        user_id: int,
        user_email: str,
        mall_id: Optional[int] = None
    ) -> AdminConnection:
        import uuid
        from datetime import datetime, timezone
        if websocket.client_state == WebSocketState.CONNECTING:
            await websocket.accept()

        conn = AdminConnection(
            websocket=websocket,
            user_id=user_id,
            user_email=user_email,
            mall_id=mall_id
        )
        self.admin_connections.append(conn)
        logger.info(
            f"Admin connected to /ws/admin (user_id={user_id}, email={user_email}, "
            f"scope={conn.scope_label}). Total active admins: {len(self.admin_connections)}"
        )
        try:
            await websocket.send_text(json.dumps({
                "event_id": str(uuid.uuid4()),
                "event_type": "CONNECTION_ESTABLISHED",
                "type": "CONNECTION_ESTABLISHED",
                "message": f"Connected to ParkSmart admin telemetry channel ({conn.scope_label})",
                "scope": conn.scope_label,
                "mall_id": mall_id,
                "user_id": user_id,
                "timestamp": datetime.now(timezone.utc).isoformat()
            }))
        except Exception as e:
            logger.warning(f"Could not send initial admin handshake: {e}")

        return conn

    def disconnect_admin(self, websocket: WebSocket):
        initial_len = len(self.admin_connections)
        self.admin_connections = [c for c in self.admin_connections if c.websocket != websocket]
        if len(self.admin_connections) != initial_len:
            logger.info(f"Admin disconnected from /ws/admin. Total active admins: {len(self.admin_connections)}")

    async def broadcast_parking_update(self, data: Dict[str, Any]):
        """Broadcast sanitized occupancy or availability change to customer parking apps."""
        safe_payload = sanitize_public_parking_event(data)
        message = json.dumps(safe_payload)
        stale = []
        for connection in list(self.parking_connections):
            try:
                await connection.send_text(message)
            except Exception as e:
                logger.warning(f"Error sending to parking ws client: {e}")
                stale.append(connection)
        for dead in stale:
            self.disconnect_parking(dead)

    async def broadcast_admin_update(
        self,
        data: Dict[str, Any],
        mall_id: Optional[int] = None,
        scope_type: str = "FACILITY_SCOPED"
    ):
        """
        Broadcast updates to admin dashboard with strict server-side facility isolation.

        Scope classifications:
        - FACILITY_SCOPED: Deliver to connections matching mall_id OR portfolio-wide admins (mall_id is None).
        - GLOBAL_SYSTEM: Deliver only to portfolio-wide admin connections (mall_id is None).
        - UNKNOWN_SCOPE: Dropped with safe diagnostic log; never delivered to facility-scoped connections.
        """
        effective_scope = scope_type if scope_type in VALID_SCOPE_TYPES else "UNKNOWN_SCOPE"
        target_mall_id = mall_id if mall_id is not None else data.get("mall_id")

        if effective_scope == "FACILITY_SCOPED" and target_mall_id is None:
            effective_scope = "UNKNOWN_SCOPE"

        if effective_scope == "UNKNOWN_SCOPE":
            logger.warning(
                f"[WS ISOLATION] Dropping UNKNOWN_SCOPE event to prevent cross-facility leakage: "
                f"type={data.get('event_type') or data.get('type')}, event_id={data.get('event_id')}"
            )
            return

        payload = dict(data)
        if effective_scope == "FACILITY_SCOPED":
            # Authoritatively stamp backend-resolved mall_id into payload
            payload["mall_id"] = target_mall_id
        elif effective_scope == "GLOBAL_SYSTEM":
            payload = sanitize_global_system_event(payload)

        message = json.dumps(payload)
        stale = []
        for conn in list(self.admin_connections):
            should_deliver = False
            if effective_scope == "GLOBAL_SYSTEM":
                # Global system events only go to portfolio-wide admin connections
                should_deliver = (conn.mall_id is None)
            elif effective_scope == "FACILITY_SCOPED":
                # Facility-scoped events go to matching facility subscribers OR portfolio-wide admins
                should_deliver = (conn.mall_id is None) or (conn.mall_id == target_mall_id)

            if should_deliver:
                try:
                    await conn.websocket.send_text(message)
                except Exception as e:
                    logger.warning(f"Error sending to admin ws client (user={conn.user_id}): {e}")
                    stale.append(conn.websocket)

        for dead in stale:
            self.disconnect_admin(dead)

    async def broadcast_all(
        self,
        data: Dict[str, Any],
        mall_id: Optional[int] = None,
        scope_type: str = "FACILITY_SCOPED"
    ):
        await self.broadcast_parking_update(data)
        await self.broadcast_admin_update(data, mall_id=mall_id, scope_type=scope_type)


ws_manager = ConnectionManager()
