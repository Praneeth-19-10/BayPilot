import cv2
import numpy as np
import time
from datetime import datetime

class ParkingFootageSimulator:
    """
    Generates realistic, synthetic CCTV camera video frames showing parking bays
    and vehicles arriving, parking, and leaving with smooth multi-frame animation.
    Clearly labelled as synthetic demo footage.
    """
    def __init__(self, width: int = 640, height: int = 480):
        self.width = width
        self.height = height
        self.frame_count = 0
        self.start_time = time.time()

    def generate_frame(self) -> np.ndarray:
        # Base background: clean textured concrete parking deck floor (slate/gray tone)
        frame = np.full((self.height, self.width, 3), (72, 78, 86), dtype=np.uint8)

        # Parking deck floor grid texture lines
        for y in range(0, self.height, 40):
            cv2.line(frame, (0, y), (self.width, y), (82, 88, 96), 1)
        for x in range(0, self.width, 40):
            cv2.line(frame, (x, 0), (x, self.height), (82, 88, 96), 1)

        # Driving lane markings (yellow curb lines and white dashed center line)
        cv2.line(frame, (20, 380), (self.width - 20, 380), (40, 180, 220), 3) # Yellow line
        for dash_x in range(40, self.width - 40, 60):
            cv2.line(frame, (dash_x, 420), (dash_x + 35, 420), (230, 230, 230), 2)
        cv2.line(frame, (20, 460), (self.width - 20, 460), (40, 180, 220), 3)

        # Directional navigation arrows painted on floor
        cv2.arrowedLine(frame, (80, 420), (180, 420), (240, 240, 240), 2, tipLength=0.3)
        cv2.arrowedLine(frame, (320, 420), (420, 420), (240, 240, 240), 2, tipLength=0.3)

        # Draw 3 parking bays (Bay A01, Bay A02, Bay A03)
        # Normalized coordinates:
        # A01: x from 0.10 to 0.22, y from 0.20 to 0.68
        # A02: x from 0.25 to 0.37, y from 0.20 to 0.68
        # A03: x from 0.40 to 0.52, y from 0.20 to 0.68
        bays = [
            ("B1-A01", int(0.10 * self.width), int(0.20 * self.height), int(0.22 * self.width), int(0.68 * self.height)),
            ("B1-A02", int(0.25 * self.width), int(0.20 * self.height), int(0.37 * self.width), int(0.68 * self.height)),
            ("B1-A03", int(0.40 * self.width), int(0.20 * self.height), int(0.52 * self.width), int(0.68 * self.height)),
        ]

        for code, x1, y1, x2, y2 in bays:
            # White bay marking lines with parking stoppers
            cv2.rectangle(frame, (x1, y1), (x2, y2), (240, 240, 240), 2)
            # Wheel bumper block at head of bay
            cv2.rectangle(frame, (x1 + 8, y1 + 10), (x2 - 8, y1 + 18), (40, 45, 50), -1)
            # Floor slot code text
            cv2.putText(frame, code, (x1 + 6, y1 + 35), cv2.FONT_HERSHEY_SIMPLEX, 0.45, (200, 210, 220), 1)

        # Vehicle simulation lifecycle (looping every 240 frames ~ 20 seconds at 12 fps)
        cycle = self.frame_count % 240

        # Car 1: Permanently parked in Bay B1-A01 (Silver Sedan)
        c1_x1, c1_y1 = int(0.11 * self.width), int(0.23 * self.height)
        c1_x2, c1_y2 = int(0.21 * self.width), int(0.65 * self.height)
        self._draw_car(frame, c1_x1, c1_y1, c1_x2, c1_y2, body_color=(190, 195, 205), roof_color=(140, 145, 155), is_vertical=True)

        # Car 2: Dynamic moving EV SUV (Teal / Blue)
        # Phase 1 (0 to 50): Driving in from the right along lane (y ~ 420)
        # Phase 2 (50 to 90): Turning and steering up into Bay B1-A02
        # Phase 3 (90 to 170): Parked fully inside Bay B1-A02
        # Phase 4 (170 to 210): Reversing out of Bay B1-A02 back to driving lane
        # Phase 5 (210 to 240): Driving away out of frame to the left
        c2_x1, c2_y1, c2_x2, c2_y2 = 0, 0, 0, 0
        car2_present = False
        is_vertical = True

        if cycle < 50:
            # Driving horizontally along lane from right (x=600 to x=230)
            progress = cycle / 50.0
            cx = int(620 - progress * 400)
            cy = 420
            c2_x1, c2_y1 = cx - 55, cy - 25
            c2_x2, c2_y2 = cx + 55, cy + 25
            is_vertical = False
            car2_present = True
        elif 50 <= cycle < 90:
            # Turning into bay B1-A02 (moving from cy=420 up to cy=210 at cx ~ 0.31*w)
            progress = (cycle - 50) / 40.0
            cx = int(220 - progress * 20)
            cy = int(420 - progress * 210)
            c2_x1, c2_y1 = int(0.26 * self.width), cy - 60
            c2_x2, c2_y2 = int(0.36 * self.width), cy + 60
            is_vertical = True
            car2_present = True
        elif 90 <= cycle < 170:
            # Parked stationary inside B1-A02
            c2_x1, c2_y1 = int(0.26 * self.width), int(0.23 * self.height)
            c2_x2, c2_y2 = int(0.36 * self.width), int(0.65 * self.height)
            is_vertical = True
            car2_present = True
        elif 170 <= cycle < 210:
            # Reversing out back down into lane
            progress = (cycle - 170) / 40.0
            cy = int(0.23 * self.height + progress * 210)
            c2_x1, c2_y1 = int(0.26 * self.width), cy
            c2_x2, c2_y2 = int(0.36 * self.width), cy + int(0.42 * self.height)
            is_vertical = True
            car2_present = True
        elif cycle >= 210:
            # Driving away along lane to the left (cx from 200 to -100)
            progress = (cycle - 210) / 30.0
            cx = int(200 - progress * 320)
            cy = 420
            c2_x1, c2_y1 = cx - 55, cy - 25
            c2_x2, c2_y2 = cx + 55, cy + 25
            is_vertical = False
            car2_present = True

        if car2_present and c2_x2 > 0 and c2_x1 < self.width:
            self._draw_car(frame, c2_x1, c2_y1, c2_x2, c2_y2, body_color=(180, 120, 20), roof_color=(120, 70, 10), is_vertical=is_vertical)

        # On-screen HUD Telemetry Banner
        now_str = datetime.now().strftime("%Y-%m-%d %H:%M:%S.%f")[:-4]
        # Dark HUD top overlay
        cv2.rectangle(frame, (0, 0), (self.width, 42), (20, 24, 30), -1)
        cv2.line(frame, (0, 42), (self.width, 42), (50, 60, 75), 1)

        cv2.putText(frame, "[DEMO MODE: SYNTHETIC CCTV FOOTAGE]", (15, 26),
                    cv2.FONT_HERSHEY_SIMPLEX, 0.48, (0, 190, 255), 2)
        cv2.putText(frame, f"CAM-B1-01 (1080p AI) | {now_str}", (320, 26),
                    cv2.FONT_HERSHEY_SIMPLEX, 0.42, (200, 215, 230), 1)

        # Bottom status bar
        cv2.rectangle(frame, (0, self.height - 24), (self.width, self.height), (20, 24, 30), -1)
        car2_state = "PARKED" if 90 <= cycle < 170 else ("ARRIVING" if cycle < 90 else "DEPARTING")
        cv2.putText(frame, f"Frame: {self.frame_count} | Cycle: {cycle}/240 | Bay A01: PARKED | Bay A02: {car2_state}",
                    (15, self.height - 7), cv2.FONT_HERSHEY_SIMPLEX, 0.38, (160, 175, 190), 1)

        self.frame_count += 1
        return frame

    def _draw_car(self, img, x1, y1, x2, y2, body_color, roof_color, is_vertical=True):
        """Draws an aesthetically detailed top-down view of an automobile"""
        if x2 <= x1 or y2 <= y1:
            return

        w = x2 - x1
        h = y2 - y1

        # Drop shadow beneath car
        cv2.rectangle(img, (x1 - 3, y1 - 3), (x2 + 3, y2 + 3), (40, 44, 50), -1)

        # Main Chassis / Car Body
        cv2.rectangle(img, (x1, y1), (x2, y2), body_color, -1)
        cv2.rectangle(img, (x1, y1), (x2, y2), (20, 24, 30), 1) # Border

        if is_vertical:
            # 4 Wheels
            wheel_w = max(4, int(w * 0.12))
            wheel_h = max(8, int(h * 0.18))
            cv2.rectangle(img, (x1 - wheel_w + 2, y1 + 10), (x1 + 2, y1 + 10 + wheel_h), (20, 20, 20), -1)
            cv2.rectangle(img, (x2 - 2, y1 + 10), (x2 + wheel_w - 2, y1 + 10 + wheel_h), (20, 20, 20), -1)
            cv2.rectangle(img, (x1 - wheel_w + 2, y2 - 10 - wheel_h), (x1 + 2, y2 - 10), (20, 20, 20), -1)
            cv2.rectangle(img, (x2 - 2, y2 - 10 - wheel_h), (x2 + wheel_w - 2, y2 - 10), (20, 20, 20), -1)

            # Roof & Windshields
            roof_x1 = x1 + int(w * 0.12)
            roof_x2 = x2 - int(w * 0.12)
            roof_y1 = y1 + int(h * 0.22)
            roof_y2 = y2 - int(h * 0.22)
            cv2.rectangle(img, (roof_x1, roof_y1), (roof_x2, roof_y2), roof_color, -1)

            # Front Windshield (Glass reflection)
            cv2.rectangle(img, (roof_x1 + 2, y1 + int(h * 0.16)), (roof_x2 - 2, roof_y1), (35, 45, 55), -1)
            # Rear Windshield
            cv2.rectangle(img, (roof_x1 + 2, roof_y2), (roof_x2 - 2, y2 - int(h * 0.16)), (35, 45, 55), -1)

            # Headlights (Yellow/White)
            cv2.circle(img, (x1 + 8, y1 + 3), 4, (120, 240, 255), -1)
            cv2.circle(img, (x2 - 8, y1 + 3), 4, (120, 240, 255), -1)
            # Taillights (Red)
            cv2.circle(img, (x1 + 8, y2 - 3), 4, (40, 40, 240), -1)
            cv2.circle(img, (x2 - 8, y2 - 3), 4, (40, 40, 240), -1)
        else:
            # Horizontal car orientation
            roof_x1 = x1 + int(w * 0.22)
            roof_x2 = x2 - int(w * 0.22)
            roof_y1 = y1 + int(h * 0.12)
            roof_y2 = y2 - int(h * 0.12)
            cv2.rectangle(img, (roof_x1, roof_y1), (roof_x2, roof_y2), roof_color, -1)
            cv2.rectangle(img, (x1 + int(w * 0.16), roof_y1 + 2), (roof_x1, roof_y2 - 2), (35, 45, 55), -1)
            cv2.rectangle(img, (roof_x2, roof_y1 + 2), (x2 - int(w * 0.16), roof_y2 - 2), (35, 45, 55), -1)
