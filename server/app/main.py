from __future__ import annotations

import logging
from typing import Any, Callable

from fastapi import FastAPI, File, Form, UploadFile
from pydantic import BaseModel, Field

from .config import (
    ProviderConfig,
    RegistryConfig,
    SttProviderConfig,
    TtsProviderConfig,
    load_registry,
    resolve_planner_dir,
)
from .planner import Contract, run_intent, run_step
from .voice import MAX_STT_BYTES, run_stt, run_tts

logging.basicConfig(level=logging.INFO, format="%(levelname)s %(name)s: %(message)s")


class IntentBody(BaseModel):
    masked_text: str
    lang: str | None = None
    provider: str | None = None


class StepBody(BaseModel):
    goal: str
    history: list[dict[str, Any]] = Field(default_factory=list)
    screen: dict[str, Any]
    device: str | None = None
    lang: str | None = None
    provider: str | None = None


class TtsBody(BaseModel):
    text: str
    lang: str = "hi-IN"
    provider: str | None = None


def create_app(
    registry: RegistryConfig | None = None,
    contract: Contract | None = None,
    http_client_factory: Callable[[ProviderConfig], Any] | None = None,
    stt_client_factory: Callable[[SttProviderConfig], Any] | None = None,
    tts_client_factory: Callable[[TtsProviderConfig], Any] | None = None,
) -> FastAPI:
    app = FastAPI(title="Showhow server")

    def get_registry() -> RegistryConfig:
        return registry if registry is not None else load_registry()

    def get_contract() -> Contract:
        return contract if contract is not None else Contract.load(resolve_planner_dir())

    @app.get("/health")
    def health() -> dict[str, str]:
        return {"status": "ok"}

    @app.get("/v1/providers")
    def list_providers() -> dict[str, Any]:
        reg = get_registry()
        usable = reg.usable_providers()
        usable_names = {p.name for p in usable}
        return {
            "default": reg.default if reg.default in usable_names else (usable[0].name if usable else None),
            "fallback": [name for name in reg.fallback if name in usable_names],
            "providers": [
                {
                    "name": p.name,
                    "model": p.model,
                    "timeout_s": p.timeout_s,
                    "languages": list(p.languages),
                }
                for p in usable
            ],
            "stt": [
                {
                    "name": p.name,
                    "model": p.model,
                    "languages": list(p.languages),
                }
                for p in reg.usable_stt_providers()
            ],
            "tts": [
                {
                    "name": p.name,
                    "model": p.model,
                    "languages": list(p.languages),
                }
                for p in reg.usable_tts_providers()
            ],
        }

    @app.post("/v1/intent")
    def post_intent(body: IntentBody) -> dict[str, Any]:
        return run_intent(
            get_registry(),
            get_contract(),
            masked_text=body.masked_text,
            lang=body.lang,
            provider_override=body.provider,
            http_client_factory=http_client_factory,
        )

    @app.post("/v1/step")
    def post_step(body: StepBody) -> dict[str, Any]:
        return run_step(
            get_registry(),
            get_contract(),
            goal=body.goal,
            history=body.history,
            screen=body.screen,
            device=body.device,
            lang=body.lang,
            provider_override=body.provider,
            http_client_factory=http_client_factory,
        )

    @app.post("/v1/stt")
    async def post_stt(
        file: UploadFile = File(...),
        lang_hint: str | None = Form(None),
        provider: str | None = Form(None),
    ) -> dict[str, Any]:
        audio_bytes = await file.read(MAX_STT_BYTES + 1)
        return run_stt(
            get_registry(),
            audio_bytes=audio_bytes,
            filename=file.filename or "speech.wav",
            lang_hint=lang_hint,
            provider_override=provider,
            http_client_factory=stt_client_factory,
        )

    @app.post("/v1/tts")
    def post_tts(body: TtsBody) -> dict[str, Any]:
        return run_tts(
            get_registry(),
            text=body.text,
            target_language_code=body.lang,
            provider_override=body.provider,
            http_client_factory=tts_client_factory,
        )

    return app


app = create_app()
