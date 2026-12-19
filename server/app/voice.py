from __future__ import annotations

import base64
import logging
import time
from typing import Any, Callable

import httpx

from .config import RegistryConfig, SttProviderConfig, TtsProviderConfig

logger = logging.getLogger("showhow.server")

MAX_STT_BYTES = 1_048_576  # 1 MiB hard cap
MAX_TTS_CHARS = 500  # Short spoken step hints only


def _envelope(
    result: dict[str, Any] | None,
    error: str | None,
    provider: str,
    model: str,
    latency_ms: int,
) -> dict[str, Any]:
    return {
        "result": result,
        "error": error,
        "provider": provider,
        "model": model,
        "latency_ms": latency_ms,
        "tokens": {"in": 0, "out": 0},
    }


def _default_stt_client(cfg: SttProviderConfig) -> httpx.Client:
    return httpx.Client(timeout=cfg.timeout_s)


def run_stt(
    registry: RegistryConfig,
    audio_bytes: bytes,
    filename: str = "speech.wav",
    lang_hint: str | None = None,
    provider_override: str | None = None,
    http_client_factory: Callable[[SttProviderConfig], httpx.Client] | None = None,
) -> dict[str, Any]:
    """
    Proxies in-memory WAV audio to the configured STT provider (Sarvam saaras:v4).
    Privacy: NEVER logs or persists audio bytes or transcript text.
    """
    t0 = time.monotonic()

    if not audio_bytes:
        latency_ms = int((time.monotonic() - t0) * 1000)
        logger.info("endpoint=/v1/stt bytes=0 valid=false error=invalid latency_ms=%d", latency_ms)
        return _envelope(None, "invalid", provider_override or "", "", latency_ms)

    if len(audio_bytes) > MAX_STT_BYTES:
        latency_ms = int((time.monotonic() - t0) * 1000)
        logger.info(
            "endpoint=/v1/stt bytes=%d valid=false error=too_large latency_ms=%d",
            len(audio_bytes),
            latency_ms,
        )
        return _envelope(None, "too_large", provider_override or "", "", latency_ms)

    stt_reg = registry.stt
    chain = stt_reg.candidate_chain(provider_override) if stt_reg else []
    if not chain:
        latency_ms = int((time.monotonic() - t0) * 1000)
        logger.info(
            "endpoint=/v1/stt provider=%s bytes=%d valid=false error=provider_error latency_ms=%d",
            provider_override or "",
            len(audio_bytes),
            latency_ms,
        )
        return _envelope(None, "provider_error", provider_override or "", "", latency_ms)

    last_error = "provider_error"
    last_provider = chain[0].name
    last_model = chain[0].model
    factory = http_client_factory or _default_stt_client

    for cfg in chain:
        last_provider = cfg.name
        last_model = cfg.model
        p_t0 = time.monotonic()
        try:
            api_key = cfg.api_key()
            effective_lang = (lang_hint or "").strip() or cfg.language_code
            with factory(cfg) as client:
                if cfg.mode == "gemini_audio":
                    headers = {"Content-Type": "application/json"}
                    if api_key:
                        headers["x-goog-api-key"] = api_key
                    prompt = (
                        "Transcribe the spoken audio verbatim. "
                        "Return ONLY the plain transcript text with no quotes or explanation. "
                        f"Language hint: {effective_lang}."
                    )
                    body = {
                        "contents": [
                            {
                                "parts": [
                                    {"text": prompt},
                                    {
                                        "inline_data": {
                                            "mime_type": "audio/wav",
                                            "data": base64.b64encode(audio_bytes).decode("ascii"),
                                        }
                                    },
                                ]
                            }
                        ]
                    }
                    resp = client.post(cfg.url, headers=headers, json=body)
                else:
                    headers = {}
                    if api_key:
                        headers["api-subscription-key"] = api_key
                    data = {
                        "model": cfg.model,
                        "mode": cfg.mode,
                        "language_code": effective_lang,
                    }
                    files = {
                        "file": (filename or "speech.wav", audio_bytes, "audio/wav"),
                    }
                    resp = client.post(cfg.url, headers=headers, data=data, files=files)

            latency_ms = int((time.monotonic() - p_t0) * 1000)
            if resp.status_code < 200 or resp.status_code >= 300:
                last_error = "provider_error"
                logger.info(
                    "endpoint=/v1/stt provider=%s model=%s bytes=%d status=%d valid=false error=%s latency_ms=%d",
                    cfg.name,
                    cfg.model,
                    len(audio_bytes),
                    resp.status_code,
                    last_error,
                    latency_ms,
                )
                continue

            payload = resp.json()
            if cfg.mode == "gemini_audio":
                candidates = payload.get("candidates") or []
                parts = (candidates[0].get("content", {}).get("parts", []) if candidates else [])
                transcript = "".join(str(p.get("text", "")) for p in parts if isinstance(p, dict)).strip()
                detected_lang = effective_lang
            else:
                transcript = str(payload.get("transcript", "")).strip()
                detected_lang = str(payload.get("language_code") or payload.get("lang") or "unknown")
            logger.info(
                "endpoint=/v1/stt provider=%s model=%s bytes=%d text_len=%d valid=true latency_ms=%d",
                cfg.name,
                cfg.model,
                len(audio_bytes),
                len(transcript),
                latency_ms,
            )
            return _envelope(
                result={"text": transcript, "lang": detected_lang},
                error=None,
                provider=cfg.name,
                model=cfg.model,
                latency_ms=latency_ms,
            )
        except (httpx.TimeoutException, TimeoutError):
            latency_ms = int((time.monotonic() - p_t0) * 1000)
            last_error = "timeout"
            logger.info(
                "endpoint=/v1/stt provider=%s model=%s bytes=%d valid=false error=timeout latency_ms=%d",
                cfg.name,
                cfg.model,
                len(audio_bytes),
                latency_ms,
            )
        except Exception:
            latency_ms = int((time.monotonic() - p_t0) * 1000)
            last_error = "provider_error"
            logger.info(
                "endpoint=/v1/stt provider=%s model=%s bytes=%d valid=false error=provider_error latency_ms=%d",
                cfg.name,
                cfg.model,
                len(audio_bytes),
                latency_ms,
            )

    total_ms = int((time.monotonic() - t0) * 1000)
    return _envelope(None, last_error, last_provider, last_model, total_ms)


def _default_tts_client(cfg: TtsProviderConfig) -> httpx.Client:
    return httpx.Client(timeout=cfg.timeout_s)


def run_tts(
    registry: RegistryConfig,
    text: str,
    target_language_code: str = "hi-IN",
    provider_override: str | None = None,
    http_client_factory: Callable[[TtsProviderConfig], httpx.Client] | None = None,
) -> dict[str, Any]:
    """
    Proxies short hint text to Sarvam Bulbul TTS (POST /text-to-speech).
    Privacy: NEVER logs hint text or audio bytes.
    """
    t0 = time.monotonic()
    clean = (text or "").strip()
    if not clean:
        latency_ms = int((time.monotonic() - t0) * 1000)
        logger.info("endpoint=/v1/tts chars=0 valid=false error=invalid latency_ms=%d", latency_ms)
        return _envelope(None, "invalid", provider_override or "", "", latency_ms)

    if len(clean) > MAX_TTS_CHARS:
        latency_ms = int((time.monotonic() - t0) * 1000)
        logger.info("endpoint=/v1/tts chars=%d valid=false error=too_large latency_ms=%d", len(clean), latency_ms)
        return _envelope(None, "too_large", provider_override or "", "", latency_ms)

    lang_code = (target_language_code or "hi-IN").strip()

    tts_reg = registry.tts
    chain = tts_reg.candidate_chain(provider_override) if tts_reg else []
    if not chain:
        latency_ms = int((time.monotonic() - t0) * 1000)
        logger.info(
            "endpoint=/v1/tts provider=%s chars=%d valid=false error=provider_error latency_ms=%d",
            provider_override or "",
            len(clean),
            latency_ms,
        )
        return _envelope(None, "provider_error", provider_override or "", "", latency_ms)

    # Filter to providers that declare support for lang_code (empty languages tuple = unrestricted).
    matching = [cfg for cfg in chain if not cfg.languages or lang_code in cfg.languages]
    if not matching:
        latency_ms = int((time.monotonic() - t0) * 1000)
        logger.info(
            "endpoint=/v1/tts provider=%s chars=%d lang=%s valid=false error=unsupported_language latency_ms=%d",
            chain[0].name,
            len(clean),
            lang_code,
            latency_ms,
        )
        return _envelope(None, "unsupported_language", chain[0].name, chain[0].model, latency_ms)
    chain = matching

    last_error = "provider_error"
    last_provider = chain[0].name
    last_model = chain[0].model
    factory = http_client_factory or _default_tts_client

    for cfg in chain:
        last_provider = cfg.name
        last_model = cfg.model
        p_t0 = time.monotonic()
        try:
            headers: dict[str, str] = {"Content-Type": "application/json"}
            api_key = cfg.api_key()
            if api_key:
                headers["api-subscription-key"] = api_key

            body = {
                "text": clean,
                "target_language_code": lang_code,
                "model": cfg.model,
                "speaker": cfg.speaker,
                "pace": cfg.pace,
                "speech_sample_rate": cfg.sample_rate,
            }
            with factory(cfg) as client:
                resp = client.post(cfg.url, headers=headers, json=body)

            latency_ms = int((time.monotonic() - p_t0) * 1000)
            if resp.status_code < 200 or resp.status_code >= 300:
                last_error = "provider_error"
                logger.info(
                    "endpoint=/v1/tts provider=%s model=%s lang=%s chars=%d status=%d valid=false error=%s latency_ms=%d",
                    cfg.name,
                    cfg.model,
                    lang_code,
                    len(clean),
                    resp.status_code,
                    last_error,
                    latency_ms,
                )
                continue

            payload = resp.json()
            audios = payload.get("audios")
            audio_b64 = ""
            if isinstance(audios, list) and audios:
                audio_b64 = str(audios[0] or "")
            elif isinstance(payload.get("audio"), str):
                audio_b64 = str(payload["audio"])
            if not audio_b64:
                last_error = "invalid"
                continue

            logger.info(
                "endpoint=/v1/tts provider=%s model=%s lang=%s chars=%d audio_b64_len=%d valid=true latency_ms=%d",
                cfg.name,
                cfg.model,
                lang_code,
                len(clean),
                len(audio_b64),
                latency_ms,
            )
            return _envelope(
                result={"audio_base64": audio_b64, "lang": lang_code},
                error=None,
                provider=cfg.name,
                model=cfg.model,
                latency_ms=latency_ms,
            )
        except (httpx.TimeoutException, TimeoutError):
            latency_ms = int((time.monotonic() - p_t0) * 1000)
            last_error = "timeout"
            logger.info(
                "endpoint=/v1/tts provider=%s model=%s lang=%s chars=%d valid=false error=timeout latency_ms=%d",
                cfg.name,
                cfg.model,
                lang_code,
                len(clean),
                latency_ms,
            )
        except Exception:
            latency_ms = int((time.monotonic() - p_t0) * 1000)
            last_error = "provider_error"
            logger.info(
                "endpoint=/v1/tts provider=%s model=%s lang=%s chars=%d valid=false error=provider_error latency_ms=%d",
                cfg.name,
                cfg.model,
                lang_code,
                len(clean),
                latency_ms,
            )

    total_ms = int((time.monotonic() - t0) * 1000)
    return _envelope(None, last_error, last_provider, last_model, total_ms)
