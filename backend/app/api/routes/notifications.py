from typing import List, Dict, Any
from fastapi import APIRouter, Depends, HTTPException, status
from sqlalchemy.orm import Session

from backend.app.database.session import get_db
from backend.app.core.dependencies import get_current_user
from backend.app.models.entities import User, Notification
from backend.app.schemas.schemas import NotificationResponse, NotificationReadUpdate

router = APIRouter(prefix="/api/notifications", tags=["Notifications"])

@router.get("", response_model=List[NotificationResponse])
def get_user_notifications(
    current_user: User = Depends(get_current_user),
    db: Session = Depends(get_db)
):
    """Retrieve notifications strictly for the authenticated customer."""
    notifications = db.query(Notification).filter(
        Notification.user_id == current_user.id
    ).order_by(Notification.created_at.desc()).all()
    return [NotificationResponse.model_validate(n) for n in notifications]

@router.patch("/{notification_id}/read", response_model=NotificationResponse)
def mark_notification_read(
    notification_id: int,
    payload: NotificationReadUpdate = NotificationReadUpdate(),
    current_user: User = Depends(get_current_user),
    db: Session = Depends(get_db)
):
    """Mark a notification as read with strict ownership verification."""
    notification = db.query(Notification).filter(
        Notification.id == notification_id,
        Notification.user_id == current_user.id
    ).first()

    if not notification:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="Notification not found or access denied."
        )

    notification.is_read = payload.is_read
    db.commit()
    db.refresh(notification)
    return NotificationResponse.model_validate(notification)

@router.patch("/read-all", response_model=Dict[str, Any])
def mark_all_notifications_read(
    current_user: User = Depends(get_current_user),
    db: Session = Depends(get_db)
):
    """Mark all unread notifications for the authenticated customer as read."""
    unread_notifications = db.query(Notification).filter(
        Notification.user_id == current_user.id,
        Notification.is_read == False
    ).all()

    count = len(unread_notifications)
    for n in unread_notifications:
        n.is_read = True

    db.commit()
    return {"success": True, "updated_count": count}
