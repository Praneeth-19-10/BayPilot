from datetime import timedelta
from typing import List
from fastapi import APIRouter, Depends, HTTPException, status
from sqlalchemy.orm import Session
from backend.app.database.session import get_db
from backend.app.core.security import verify_password, get_password_hash, create_access_token
from backend.app.core.config import settings
from backend.app.core.dependencies import get_current_user
from backend.app.models.entities import User, Vehicle, UserRole, Reservation, ParkingSession, ReservationStatus, SessionStatus
from backend.app.schemas.schemas import (
    UserRegister, UserLogin, UserResponse, UserUpdate, Token, VehicleCreate, VehicleResponse, VehicleUpdate
)

router = APIRouter(prefix="/api/auth", tags=["Authentication"])

@router.post("/register", response_model=Token, status_code=status.HTTP_201_CREATED)
def register(user_in: UserRegister, db: Session = Depends(get_db)):
    existing = db.query(User).filter(User.email == user_in.email.lower()).first()
    if existing:
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="A user with this email address already exists"
        )

    # Public registration must always create a CUSTOMER account.
    # Ignore any client-supplied role (e.g., "admin") to prevent privilege escalation.
    role = UserRole.CUSTOMER.value

    user = User(
        email=user_in.email.lower(),
        hashed_password=get_password_hash(user_in.password),
        full_name=user_in.full_name,
        phone=user_in.phone,
        role=role
    )
    db.add(user)
    db.commit()
    db.refresh(user)

    access_token = create_access_token(
        data={"sub": str(user.id), "role": user.role}
    )

    return Token(
        access_token=access_token,
        token_type="bearer",
        user=UserResponse.model_validate(user)
    )

@router.post("/login", response_model=Token)
def login(login_data: UserLogin, db: Session = Depends(get_db)):
    user = db.query(User).filter(User.email == login_data.email.lower()).first()
    if not user or not verify_password(login_data.password, user.hashed_password):
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Incorrect email or password",
            headers={"WWW-Authenticate": "Bearer"},
        )

    access_token = create_access_token(
        data={"sub": str(user.id), "role": user.role}
    )

    return Token(
        access_token=access_token,
        token_type="bearer",
        user=UserResponse.model_validate(user)
    )

@router.get("/me", response_model=UserResponse)
def get_me(current_user: User = Depends(get_current_user)):
    return UserResponse.model_validate(current_user)

@router.put("/me", response_model=UserResponse)
def update_me(
    user_in: UserUpdate,
    current_user: User = Depends(get_current_user),
    db: Session = Depends(get_db)
):
    if user_in.full_name is not None and user_in.full_name.strip():
        current_user.full_name = user_in.full_name.strip()
    if user_in.phone is not None:
        current_user.phone = user_in.phone.strip() if user_in.phone.strip() else None

    db.add(current_user)
    db.commit()
    db.refresh(current_user)
    return UserResponse.model_validate(current_user)

@router.get("/vehicles", response_model=List[VehicleResponse])
def get_my_vehicles(current_user: User = Depends(get_current_user), db: Session = Depends(get_db)):
    vehicles = db.query(Vehicle).filter(Vehicle.user_id == current_user.id).all()
    return [VehicleResponse.model_validate(v) for v in vehicles]

@router.post("/vehicles", response_model=VehicleResponse, status_code=status.HTTP_201_CREATED)
def add_vehicle(v_in: VehicleCreate, current_user: User = Depends(get_current_user), db: Session = Depends(get_db)):
    # Check if duplicate plate for this user
    existing = db.query(Vehicle).filter(
        Vehicle.user_id == current_user.id,
        Vehicle.license_plate == v_in.license_plate.upper().strip()
    ).first()
    if existing:
        return VehicleResponse.model_validate(existing)

    if v_in.is_default:
        db.query(Vehicle).filter(Vehicle.user_id == current_user.id).update({Vehicle.is_default: False})

    v = Vehicle(
        user_id=current_user.id,
        license_plate=v_in.license_plate.upper().strip(),
        vehicle_type=v_in.vehicle_type,
        make=v_in.make,
        model=v_in.model,
        color=v_in.color,
        is_default=v_in.is_default or False
    )
    db.add(v)
    db.commit()
    db.refresh(v)
    return VehicleResponse.model_validate(v)

@router.put("/vehicles/{vehicle_id}", response_model=VehicleResponse)
def update_vehicle(
    vehicle_id: int,
    v_in: VehicleUpdate,
    current_user: User = Depends(get_current_user),
    db: Session = Depends(get_db)
):
    vehicle = db.query(Vehicle).filter(Vehicle.id == vehicle_id).first()
    if not vehicle:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Vehicle not found")
    if vehicle.user_id != current_user.id:
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="Access denied")

    if v_in.is_default is True:
        db.query(Vehicle).filter(
            Vehicle.user_id == current_user.id,
            Vehicle.id != vehicle_id
        ).update({Vehicle.is_default: False})
        vehicle.is_default = True
    elif v_in.is_default is False:
        vehicle.is_default = False

    if v_in.make is not None:
        vehicle.make = v_in.make.strip()
    if v_in.model is not None:
        vehicle.model = v_in.model.strip()
    if v_in.color is not None:
        vehicle.color = v_in.color.strip()
    if v_in.vehicle_type is not None:
        vehicle.vehicle_type = v_in.vehicle_type.strip()

    db.add(vehicle)
    db.commit()
    db.refresh(vehicle)
    return VehicleResponse.model_validate(vehicle)

@router.delete("/vehicles/{vehicle_id}", status_code=status.HTTP_200_OK)
def delete_vehicle(
    vehicle_id: int,
    current_user: User = Depends(get_current_user),
    db: Session = Depends(get_db)
):
    vehicle = db.query(Vehicle).filter(Vehicle.id == vehicle_id).first()
    if not vehicle:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Vehicle not found")
    if vehicle.user_id != current_user.id:
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="Access denied")

    # In-use safety check: Active session or active reservation
    active_session = db.query(ParkingSession).filter(
        ParkingSession.vehicle_id == vehicle_id,
        ParkingSession.status == SessionStatus.ACTIVE.value
    ).first()
    if active_session:
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail=f"Cannot delete vehicle associated with active parking session {active_session.session_code}"
        )

    active_reservation = db.query(Reservation).filter(
        Reservation.vehicle_id == vehicle_id,
        Reservation.status.in_([
            "PENDING_PAYMENT",
            ReservationStatus.PENDING.value,
            ReservationStatus.CONFIRMED.value,
            ReservationStatus.CHECKED_IN.value
        ])
    ).first()
    if active_reservation:
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail=f"Cannot delete vehicle associated with active reservation {active_reservation.reservation_code}"
        )

    db.delete(vehicle)
    db.commit()
    return {"message": "Vehicle deleted successfully", "vehicle_id": vehicle_id}
