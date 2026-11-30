"""All settings live here. This is the only place SARVAM_API_KEY is read (spec 2.3)."""
import os

SARVAM_API_KEY = os.environ.get("SARVAM_API_KEY", "").strip()
AI_ENABLED = bool(SARVAM_API_KEY)

SARVAM_BASE_URL = "https://api.sarvam.ai"
SARVAM_TIMEOUT_SECONDS = 8

# Model ids, speaker and the other Sarvam settings are added with the Sarvam routes (stage 4),
# after checking https://docs.sarvam.ai/llms.txt for the current names.
