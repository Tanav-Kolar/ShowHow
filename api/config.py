"""All settings live here. This is the only place SARVAM_API_KEY is read (spec 2.3)."""
import os

SARVAM_API_KEY = os.environ.get("SARVAM_API_KEY", "").strip()


def ai_enabled() -> bool:
    return bool(SARVAM_API_KEY)


SARVAM_BASE_URL = "https://api.sarvam.ai"
SARVAM_TIMEOUT_SECONDS = 8

# Names checked against https://docs.sarvam.ai/llms.txt on 2026-11-30. They change, so they live only here.
STT_MODEL = "saaras:v4"
STT_MODE = "codemix"          # mixed Hindi and English text, which is how people really speak
TTS_MODEL = "bulbul:v3"
TTS_SPEAKER = "shubh"         # a male voice that reads both Hindi and English, to match the first-person Hindi lines
CHAT_MODEL = "sarvam-105b"
CHAT_REASONING_EFFORT = None  # null turns thinking off: faster, and the JSON lands in `content`

MAX_AUDIO_BYTES = 5_000_000   # a few seconds of speech is well under this
MAX_TTS_CHARS = 2500          # the REST limit
