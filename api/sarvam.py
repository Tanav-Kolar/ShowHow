"""The only module that talks to Sarvam. It never returns or logs the key, and never logs what it was sent or got back
(spec 2.3 and 2.4). Every failure becomes Unavailable, which carries no request details."""
import asyncio
import base64

import httpx

from . import config
from .validate import strip_think


class Unavailable(Exception):
    """Sarvam could not be used: no key, a timeout, or an error response."""


async def _post(path: str, **kwargs) -> httpx.Response:
    if not config.ai_enabled():
        raise Unavailable("no key")
    try:
        async with httpx.AsyncClient(base_url=config.SARVAM_BASE_URL, timeout=config.SARVAM_TIMEOUT_SECONDS) as client:
            resp = await client.post(path, headers={"api-subscription-key": config.SARVAM_API_KEY}, **kwargs)
            if resp.status_code == 429:                       # rate limited: wait a moment and try once more, no more
                try:
                    pause = min(1.5, max(0.2, float(resp.headers.get("retry-after", 1))))
                except ValueError:
                    pause = 1.0
                await asyncio.sleep(pause)
                resp = await client.post(path, headers={"api-subscription-key": config.SARVAM_API_KEY}, **kwargs)
            return resp
    except httpx.HTTPError as err:
        raise Unavailable(type(err).__name__) from None      # the class name only: errors can quote the request


async def to_wav(audio: bytes) -> bytes | None:
    """ffmpeg, all in memory: whatever the browser recorded in, 16 kHz mono wav out."""
    try:
        proc = await asyncio.create_subprocess_exec(
            "ffmpeg", "-loglevel", "error", "-i", "pipe:0", "-ar", "16000", "-ac", "1", "-f", "wav", "pipe:1",
            stdin=asyncio.subprocess.PIPE, stdout=asyncio.subprocess.PIPE, stderr=asyncio.subprocess.DEVNULL)
        out, _ = await asyncio.wait_for(proc.communicate(audio), timeout=config.SARVAM_TIMEOUT_SECONDS)
    except (OSError, asyncio.TimeoutError):
        return None
    return out if proc.returncode == 0 and out else None


async def transcribe(audio: bytes, filename: str, mime: str, lang_hint: str) -> tuple[str, str]:
    data = {"model": config.STT_MODEL, "mode": config.STT_MODE}
    if lang_hint in ("hi-IN", "en-IN"):
        data["language_code"] = lang_hint                    # "unknown" is simply left out: Sarvam detects the language
    resp = await _post("/speech-to-text", files={"file": (filename, audio, mime)}, data=data)
    if resp.status_code == 400:                              # maybe the container format: convert once and retry
        wav = await to_wav(audio)
        if wav:
            resp = await _post("/speech-to-text", files={"file": ("clip.wav", wav, "audio/wav")}, data=data)
    if resp.status_code != 200:
        raise Unavailable(f"stt {resp.status_code}")
    body = resp.json()
    return (body.get("transcript") or "").strip(), body.get("language_code") or lang_hint


async def speak(text: str, lang: str, pace: float) -> bytes:
    body = {
        "text": text[:config.MAX_TTS_CHARS], "language_code": lang, "model": config.TTS_MODEL,
        "speaker": config.TTS_SPEAKER, "pace": min(2.0, max(0.5, pace)),
    }
    resp = await _post("/text-to-speech", json=body)
    if resp.status_code != 200:
        raise Unavailable(f"tts {resp.status_code}")
    audios = resp.json().get("audios") or []
    if not audios:
        raise Unavailable("tts empty")
    return base64.b64decode(audios[0])


async def chat(messages: list[dict], max_tokens: int = 600, temperature: float = 0.2) -> str:
    body = {
        "model": config.CHAT_MODEL, "messages": messages, "temperature": temperature, "max_tokens": max_tokens,
        "reasoning_effort": config.CHAT_REASONING_EFFORT,
    }
    resp = await _post("/v1/chat/completions", json=body)
    if resp.status_code != 200:
        raise Unavailable(f"chat {resp.status_code}")
    try:
        content = resp.json()["choices"][0]["message"]["content"]
    except (KeyError, IndexError, TypeError, ValueError):
        raise Unavailable("chat shape") from None
    return strip_think(content or "")
