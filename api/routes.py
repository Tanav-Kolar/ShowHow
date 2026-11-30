"""Every API route lives on this router (spec 2.2, point 1)."""
from fastapi import APIRouter

from . import config

router = APIRouter(prefix="/api")


@router.get("/health")
def health():
    # Only ok/ai. Never the key and never anything derived from it (spec 2.3).
    return {"ok": True, "ai": config.AI_ENABLED}
