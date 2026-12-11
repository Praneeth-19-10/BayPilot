import sys
import os
sys.path.insert(0, os.path.abspath(os.path.join(os.path.dirname(__file__), "..")))

import json
from datetime import datetime, timezone, timedelta
from backend.app.database.session import SessionLocal, engine, Base
from backend.app.core.security import get_password_hash
from backend.app.models.entities import (
    User, UserRole, Mall, Floor, ParkingZone, ParkingSlot, Camera, CameraSlotMapping,
    Vehicle, Reservation, ReservationStatus, ParkingSession, SessionStatus, Payment,
    PaymentStatus, OccupancyLog, Notification, PhysicalStatus, BayType
)

def seed_database():
    db = SessionLocal()
    try:
        print("[ParkSmart Seed] Checking existing data...")
        # Check if already seeded
        admin_user = db.query(User).filter(User.email == "admin@parksmart.com").first()
        if admin_user:
            print("[ParkSmart Seed] Database already seeded. Skipping.")
            return

        print("[ParkSmart Seed] Seeding demo users...")
        # 1. Users: Admin and Customer
        admin = User(
            email="admin@parksmart.com",
            hashed_password=get_password_hash("admin123"),
            full_name="Chief Parking Administrator",
            phone="+91 98765 43210",
            role=UserRole.ADMIN.value
        )
        customer = User(
            email="demo@parksmart.com",
            hashed_password=get_password_hash("password123"),
            full_name="Rahul Sharma",
            phone="+91 91234 56789",
            role=UserRole.CUSTOMER.value
        )
        customer2 = User(
            email="customer2@parksmart.com",
            hashed_password=get_password_hash("password123"),
            full_name="Priya Nair",
            phone="+91 99887 76655",
            role=UserRole.CUSTOMER.value
        )
        db.add_all([admin, customer, customer2])
        db.flush()

        # 2. Vehicles for Customers
        v1 = Vehicle(
            user_id=customer.id,
            license_plate="KA 03 MH 4921",
            vehicle_type="car",
            make="Tata",
            model="Nexon EV",
            color="Teal Blue",
            is_default=True
        )
        v2 = Vehicle(
            user_id=customer.id,
            license_plate="KA 01 EK 8802",
            vehicle_type="car",
            make="Hyundai",
            model="Creta",
            color="Polar White",
            is_default=False
        )
        v3 = Vehicle(
            user_id=customer2.id,
            license_plate="KA 05 MN 9999",
            vehicle_type="car",
            make="Kia",
            model="Seltos",
            color="Gravity Grey",
            is_default=True
        )
        db.add_all([v1, v2, v3])
            is_default=False
        )
        db.add_all([v1, v2])
        db.flush()

        print("[ParkSmart Seed] Seeding sample shopping malls...")
        # 3. Malls
        mall1 = Mall(
            name="Nexus Grand Mall & Commercial Towers",
            slug="nexus-grand-mall",
            address="Koramangala 7th Block, 80 Feet Road",
            city="Bangalore",
            latitude=12.9352,
            longitude=77.6245,
            image_url="https://images.unsplash.com/photo-1519567241046-7f570eee3ce6?auto=format&fit=crop&w=1200&q=80",
            description="Premium multi-level shopping destination with IMAX theatres, dining terraces, EV fast-charging hubs, and smart basement parking.",
            total_floors=3,
            ev_charging_available=True,
            accessible_parking_available=True,
            base_hourly_rate=40.0,
            contact_number="+91 80 4920 1000",
            is_active=True
        )
        mall2 = Mall(
            name="Orion Smart Commercial Plaza",
            slug="orion-smart-plaza",
            address="Dr. Rajkumar Road, Rajajinagar",
            city="Bangalore",
            latitude=13.0112,
            longitude=77.5550,
            image_url="https://images.unsplash.com/photo-1567449303078-57ad995bd301?auto=format&fit=crop&w=1200&q=80",
            description="Ultra-modern business and retail center featuring automated boom barriers and real-time guidance.",
            total_floors=2,
            ev_charging_available=True,
            accessible_parking_available=True,
            base_hourly_rate=50.0,
            contact_number="+91 80 2234 5678",
            is_active=True
        )
        db.add_all([mall1, mall2])
        db.flush()

        print("[ParkSmart Seed] Seeding basement floors...")
        # 4. Floors for Mall 1: B1, B2, B3
        b1 = Floor(mall_id=mall1.id, floor_code="B1", name="Basement 1 (Premium / EV Hub)", floor_level=1, total_slots=20, ev_slots=4, accessible_slots=2)
        b2 = Floor(mall_id=mall1.id, floor_code="B2", name="Basement 2 (General Parking)", floor_level=2, total_slots=18, ev_slots=2, accessible_slots=2)
        b3 = Floor(mall_id=mall1.id, floor_code="B3", name="Basement 3 (Long-Term Parking)", floor_level=3, total_slots=16, ev_slots=0, accessible_slots=1)
        db.add_all([b1, b2, b3])
        db.flush()

        # Floors for Mall 2
        o1 = Floor(mall_id=mall2.id, floor_code="L1", name="Ground Level Parking", floor_level=1, total_slots=12, ev_slots=2, accessible_slots=1)
        o2 = Floor(mall_id=mall2.id, floor_code="B1", name="Underground Parking B1", floor_level=2, total_slots=12, ev_slots=2, accessible_slots=1)
        db.add_all([o1, o2])
        db.flush()

        # 5. Parking Zones on B1
        zone_a = ParkingZone(floor_id=b1.id, code="Zone A", name="North Wing - Express Access", zone_type="standard")
        zone_b = ParkingZone(floor_id=b1.id, code="Zone B", name="South Wing - EV & Accessible", zone_type="ev_accessible")
        db.add_all([zone_a, zone_b])
        db.flush()

        print("[ParkSmart Seed] Seeding 50+ interactive parking slots with 2D coordinates...")
        # 6. Slots for B1 (20 slots arranged in 2 organized rows facing a central driving lane)
        # Row 1 (Top Row): y = 60, slots B1-A01 to B1-A10
        # Row 2 (Bottom Row): y = 280, slots B1-B01 to B1-B10
        b1_slots = []
        for i in range(1, 11):
            code = f"B1-A{i:02d}"
            bay_type = BayType.STANDARD.value
            if i in [1, 2]:
                bay_type = BayType.EV.value
            elif i == 3:
                bay_type = BayType.ACCESSIBLE.value
            elif i in [9, 10]:
                bay_type = BayType.COMPACT.value

            slot = ParkingSlot(
                floor_id=b1.id,
                zone_id=zone_a.id if i <= 5 else zone_b.id,
                slot_code=code,
                bay_type=bay_type,
                physical_status=PhysicalStatus.OCCUPIED.value if i in [4, 7] else PhysicalStatus.AVAILABLE.value,
                x_pos=80 + (i - 1) * 75,
                y_pos=60,
                width=55,
                height=95,
                rotation=0,
                distance_to_entrance=round(10.0 + (i * 2.5), 1)
            )
            b1_slots.append(slot)

        for i in range(1, 11):
            code = f"B1-B{i:02d}"
            bay_type = BayType.STANDARD.value
            if i in [1, 2]:
                bay_type = BayType.EV.value
            elif i == 3:
                bay_type = BayType.ACCESSIBLE.value

            slot = ParkingSlot(
                floor_id=b1.id,
                zone_id=zone_b.id,
                slot_code=code,
                bay_type=bay_type,
                physical_status=PhysicalStatus.OCCUPIED.value if i in [2, 5, 8] else (PhysicalStatus.MAINTENANCE.value if i == 10 else PhysicalStatus.AVAILABLE.value),
                x_pos=80 + (i - 1) * 75,
                y_pos=280,
                width=55,
                height=95,
                rotation=180,
                distance_to_entrance=round(15.0 + (i * 2.8), 1)
            )
            b1_slots.append(slot)

        db.add_all(b1_slots)
        db.flush()

        # Slots for B2 (18 slots)
        b2_slots = []
        for i in range(1, 19):
            code = f"B2-A{i:02d}"
            row = 0 if i <= 9 else 1
            idx = (i - 1) % 9
            b2_slots.append(
                ParkingSlot(
                    floor_id=b2.id,
                    slot_code=code,
                    bay_type=BayType.ACCESSIBLE.value if i == 1 else (BayType.EV.value if i in [2, 3] else BayType.STANDARD.value),
                    physical_status=PhysicalStatus.OCCUPIED.value if i in [3, 6, 11] else PhysicalStatus.AVAILABLE.value,
                    x_pos=90 + idx * 80,
                    y_pos=70 if row == 0 else 290,
                    width=55,
                    height=95,
                    rotation=0 if row == 0 else 180,
                    distance_to_entrance=round(20.0 + (i * 1.5), 1)
                )
            )
        db.add_all(b2_slots)

        # Slots for B3 (16 slots)
        b3_slots = []
        for i in range(1, 17):
            code = f"B3-A{i:02d}"
            row = 0 if i <= 8 else 1
            idx = (i - 1) % 8
            b3_slots.append(
                ParkingSlot(
                    floor_id=b3.id,
                    slot_code=code,
                    bay_type=BayType.ACCESSIBLE.value if i == 1 else BayType.STANDARD.value,
                    physical_status=PhysicalStatus.OCCUPIED.value if i in [2, 7] else PhysicalStatus.AVAILABLE.value,
                    x_pos=100 + idx * 85,
                    y_pos=70 if row == 0 else 290,
                    width=55,
                    height=95,
                    rotation=0 if row == 0 else 180,
                    distance_to_entrance=round(25.0 + (i * 1.8), 1)
                )
            )
        db.add_all(b3_slots)
        db.flush()

        print("[ParkSmart Seed] Seeding CCTV cameras & polygon mappings...")
        # 7. Cameras
        cam1 = Camera(
            mall_id=mall1.id,
            floor_id=b1.id,
            camera_code="CAM-B1-01",
            name="CCTV B1 - North Lane A (Slots A01-A05)",
            source_type="DEMO",
            source_url="demo_stream://lane_north",
            status="ONLINE",
            last_heartbeat=datetime.now(timezone.utc),
            confidence_threshold=0.35
        )
        cam2 = Camera(
            mall_id=mall1.id,
            floor_id=b1.id,
            camera_code="CAM-B1-02",
            name="CCTV B1 - South Lane B (Slots B01-B05)",
            source_type="DEMO",
            source_url="demo_stream://lane_south",
            status="ONLINE",
            last_heartbeat=datetime.now(timezone.utc),
            confidence_threshold=0.35
        )
        db.add_all([cam1, cam2])
        db.flush()

        # Camera Slot Mappings with normalized polygon bounding boxes [[x1, y1], [x2, y2], ...]
        # Map CAM-B1-01 to slots B1-A01, B1-A02, B1-A03
        mapping1 = CameraSlotMapping(
            camera_id=cam1.id,
            slot_id=b1_slots[0].id,  # B1-A01
            polygon_coordinates=json.dumps([[0.10, 0.25], [0.22, 0.25], [0.22, 0.70], [0.10, 0.70]])
        )
        mapping2 = CameraSlotMapping(
            camera_id=cam1.id,
            slot_id=b1_slots[1].id,  # B1-A02
            polygon_coordinates=json.dumps([[0.25, 0.25], [0.37, 0.25], [0.37, 0.70], [0.25, 0.70]])
        )
        mapping3 = CameraSlotMapping(
            camera_id=cam1.id,
            slot_id=b1_slots[2].id,  # B1-A03
            polygon_coordinates=json.dumps([[0.40, 0.25], [0.52, 0.25], [0.52, 0.70], [0.40, 0.70]])
        )
        db.add_all([mapping1, mapping2, mapping3])

        print("[ParkSmart Seed] Seeding demo reservations & QR tokens...")
        # 8. Sample active reservation for demo customer on B1-A02
        now = datetime.now(timezone.utc)
        res1 = Reservation(
            reservation_code="RES-DEMO8801",
            user_id=customer.id,
            slot_id=b1_slots[1].id,  # B1-A02 (EV bay)
            vehicle_id=v1.id,
            start_time=now - timedelta(minutes=15),
            end_time=now + timedelta(hours=2),
            status=ReservationStatus.CONFIRMED.value,
            qr_token="PKSM-RES-DEMO8801-9F3B20C8A1D7",
            total_amount=80.0
        )
        db.add(res1)

        # 9. Sample recent occupancy logs
        log1 = OccupancyLog(
            slot_id=b1_slots[3].id,  # B1-A04
            camera_id=cam1.id,
            previous_status=PhysicalStatus.AVAILABLE.value,
            new_status=PhysicalStatus.OCCUPIED.value,
            confidence=0.91,
            detection_source="AI_YOLO",
            triggered_at=now - timedelta(minutes=45)
        )
        db.add(log1)

        db.commit()
        print("[ParkSmart Seed] Database successfully seeded with 54 slots, 2 malls, cameras, demo accounts & reservations!")

    except Exception as e:
        db.rollback()
        print(f"[ParkSmart Seed] Error seeding database: {e}")
        raise e
    finally:
        db.close()

if __name__ == "__main__":
    seed_database()
