import logging
from fastapi import FastAPI
from fastapi.middleware.cors import CORSMiddleware
from backend.app.core.config import settings
from backend.app.api.routes import (
    auth, malls, floors, slots, recommendations, reservations, parking, cameras, ai, admin, ws, payments, notifications, space_discovery
)

logging.basicConfig(
    level=logging.INFO,
    format="%(asctime)s - %(name)s - %(levelname)s - %(message)s"
)
logger = logging.getLogger("parksmart.main")

app = FastAPI(
    title=settings.APP_NAME,
    description="AI-Powered Smart Parking Management System with Real-Time Computer Vision & QR Access Control",
    version="1.0.0",
    debug=settings.DEBUG
)

# CORS Middleware configuration
app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],  # Allow all during development for ease of local testing
    allow_credentials=True,
    allow_methods=["*"],
    allow_headers=["*"],
)

# Include API Routers
app.include_router(auth.router)
app.include_router(malls.router)
app.include_router(floors.router)
app.include_router(slots.router)
app.include_router(recommendations.router)
app.include_router(reservations.router)
app.include_router(parking.router)
app.include_router(cameras.router)
app.include_router(ai.router)
app.include_router(admin.router)
app.include_router(ws.router)
app.include_router(payments.router)
app.include_router(notifications.router)
app.include_router(space_discovery.router)

@app.get("/")
def root():
    return {
        "app": settings.APP_NAME,
        "status": "operational",
        "version": "1.0.0",
        "docs_url": "/docs"
    }

@app.get("/health")
def health_check():
    return {"status": "healthy"}


@app.on_event("startup")
def run_startup_recovery():
    """Startup recovery worker for unfinalized webhooks and stuck payment attempts (Checkpoint 3)."""
    try:
        from backend.app.database.session import SessionLocal
        from backend.app.services.payment_service import recover_pending_webhooks, recover_stuck_payment_attempts
        db = SessionLocal()
        try:
            logger.info("Running startup recovery: checking unfinalized webhooks...")
            wh_res = recover_pending_webhooks(db)
            logger.info(f"Startup webhook recovery completed: {wh_res}")

            logger.info("Running startup recovery: checking abandoned/stuck payment attempts...")
            pay_res = recover_stuck_payment_attempts(db)
            logger.info(f"Startup payment recovery completed: {pay_res}")
        finally:
            db.close()
    except Exception as exc:
        logger.warning(f"Startup recovery encountered error (non-fatal): {exc}")

    # Start background facility scheduler (Camera reaper & Overstay monitor) unless in test mode
    import os
    if not os.environ.get("PYTEST_CURRENT_TEST") and not os.environ.get("TESTING"):
        try:
            import asyncio
            from backend.app.services.scheduler_service import scheduler_background_loop
            asyncio.create_task(scheduler_background_loop())
            logger.info("Background facility scheduler task scheduled successfully")
        except Exception as exc:
            logger.warning(f"Could not schedule background facility scheduler: {exc}")
