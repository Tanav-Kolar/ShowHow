from __future__ import annotations

import json
import logging
from pathlib import Path
from typing import Any

import httpx
import pytest
from fastapi.testclient import TestClient

from app.config import (
    ProviderConfig,
    RegistryConfig,
    SttProviderConfig,
    SttRegistryConfig,
    TtsProviderConfig,
    TtsRegistryConfig,
    load_registry,
)
from app.main import create_app
from app.planner import Contract, _step_system_prompt
from app.voice import MAX_STT_BYTES, MAX_TTS_CHARS

REPO_ROOT = Path(__file__).resolve().parents[2]
PLANNER_DIR = REPO_ROOT / "planner"


class FakeOpenAIProvider:
    """In-process OpenAI-compatible HTTP transport for deterministic tests."""

    def __init__(self, responses: list[dict[str, Any]]) -> None:
        self.responses = list(responses)
        self.calls: list[dict[str, Any]] = []

    def make_client(self, timeout_s: float) -> httpx.Client:
        def handler(request: httpx.Request) -> httpx.Response:
            body = json.loads(request.content.decode("utf-8")) if request.content else {}
            self.calls.append(body)
            spec = self.responses.pop(0) if self.responses else {"status": 500, "body": {}}
            if spec.get("timeout"):
                raise httpx.ReadTimeout("simulated timeout", request=request)
            return httpx.Response(
                status_code=int(spec.get("status", 200)),
                json=spec.get("body", {}),
                request=request,
            )

        return httpx.Client(transport=httpx.MockTransport(handler), timeout=timeout_s)


def _chat_completion(content: str, prompt_tokens: int = 12, completion_tokens: int = 8) -> dict[str, Any]:
    return {
        "status": 200,
        "body": {
            "id": "chatcmpl-test",
            "object": "chat.completion",
            "created": 1700000000,
            "model": "fake-model",
            "choices": [
                {
                    "index": 0,
                    "message": {"role": "assistant", "content": content},
                    "finish_reason": "stop",
                }
            ],
            "usage": {
                "prompt_tokens": prompt_tokens,
                "completion_tokens": completion_tokens,
                "total_tokens": prompt_tokens + completion_tokens,
            },
        },
    }


def _make_client(
    fakes: dict[str, FakeOpenAIProvider],
    timeout_s: float = 2.0,
) -> TestClient:
    providers = {
        name: ProviderConfig(
            name=name,
            base_url=f"http://fake-{name}.local/v1",
            model=f"{name}-model",
            api_key_env=None,
            json_mode="json_schema",
            timeout_s=timeout_s,
        )
        for name in fakes
    }
    names = list(fakes.keys())
    registry = RegistryConfig(default=names[0], fallback=names, providers=providers)
    app = create_app(
        registry=registry,
        contract=Contract.load(PLANNER_DIR),
        http_client_factory=lambda p: fakes[p.name].make_client(p.timeout_s),
    )
    return TestClient(app)


SAMPLE_SCREEN = {
    "app": "com.android.settings",
    "elements": [
        {"n": 1, "role": "row", "label": "Network & internet"},
        {"n": 2, "role": "row", "label": "Display"},
    ],
    "truncated": False,
}


def test_health_and_providers_without_keys(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.delenv("GEMINI_API_KEY", raising=False)
    monkeypatch.delenv("SARVAM_API_KEY", raising=False)
    monkeypatch.delenv("OPENROUTER_API_KEY", raising=False)

    reg = load_registry(REPO_ROOT / "server" / "providers.toml")
    client = TestClient(create_app(registry=reg, contract=Contract.load(PLANNER_DIR)))

    assert client.get("/health").json() == {"status": "ok"}
    resp = client.get("/v1/providers")
    assert resp.status_code == 200
    data = resp.json()
    names = [p["name"] for p in data["providers"]]
    assert names == ["ollama"]
    assert data["providers"][0]["languages"] == ["en-IN", "hi-IN"]
    assert data["stt"] == []
    assert data["tts"] == []
    assert "api_key" not in json.dumps(data)


def test_valid_intent_and_no_body_logged(caplog: pytest.LogCaptureFixture) -> None:
    canary_input = "CANARY_USER_QUERY_9911"
    canary_goal = "CANARY_GOAL_WIFI_8822"
    fake = FakeOpenAIProvider(
        [
            _chat_completion(
                json.dumps(
                    {
                        "kind": "open_goal",
                        "goal": canary_goal,
                        "lang": "mixed",
                        "confidence": 0.92,
                    }
                )
            )
        ]
    )
    client = _make_client({"fake": fake})
    with caplog.at_level(logging.DEBUG, logger="showhow.server"):
        resp = client.post(
            "/v1/intent",
            json={"masked_text": canary_input},
        )
    assert resp.status_code == 200
    env = resp.json()
    assert env["error"] is None
    assert env["result"]["kind"] == "open_goal"
    assert env["result"]["goal"] == canary_goal
    assert env["provider"] == "fake"
    assert env["model"] == "fake-model"
    assert env["tokens"] == {"in": 12, "out": 8}
    assert env["latency_ms"] >= 0

    # Ensure request & response bodies never appear in logs
    all_logs = "\n".join(r.getMessage() for r in caplog.records)
    assert canary_input not in all_logs
    assert canary_goal not in all_logs
    assert "valid=true" in all_logs


def test_invalid_then_valid_repair_retry() -> None:
    valid_step = json.dumps(
        {
            "action": "point",
            "n": 1,
            "hint": {"hi": "नेटवर्क और इंटरनेट दबाएँ", "en": "Tap Network & internet"},
            "expected": "Wi-Fi option appears",
            "confidence": 0.88,
        }
    )
    invalid_step = json.dumps(
        {
            "action": "point",
            "n": 99,
            "hint": {"hi": "दबाएँ", "en": "Tap"},
            "expected": "Next screen",
            "confidence": 0.9,
        }
    )
    fake = FakeOpenAIProvider([_chat_completion(invalid_step, 10, 5), _chat_completion(valid_step, 15, 9)])
    client = _make_client({"fake": fake})
    resp = client.post(
        "/v1/step",
        json={"goal": "Turn on Wi-Fi", "history": [], "screen": SAMPLE_SCREEN},
    )
    assert resp.status_code == 200
    env = resp.json()
    assert env["error"] is None
    assert env["result"]["n"] == 1
    assert len(fake.calls) == 2
    assert env["tokens"] == {"in": 25, "out": 14}


def test_always_invalid_returns_invalid_error() -> None:
    fake = FakeOpenAIProvider([_chat_completion("not json at all"), _chat_completion('{"action": "bogus"}')])
    client = _make_client({"fake": fake})
    resp = client.post(
        "/v1/step",
        json={"goal": "Turn on Wi-Fi", "history": [], "screen": SAMPLE_SCREEN},
    )
    assert resp.status_code == 200
    env = resp.json()
    assert env["result"] is None
    assert env["error"] == "invalid"
    assert len(fake.calls) == 2


def test_timeout_returns_timeout_error() -> None:
    fake = FakeOpenAIProvider([{"timeout": True}])
    client = _make_client({"fake": fake}, timeout_s=0.15)
    resp = client.post(
        "/v1/intent",
        json={"masked_text": "wifi on karna hai"},
    )
    assert resp.status_code == 200
    env = resp.json()
    assert env["result"] is None
    assert env["error"] == "timeout"
    assert env["provider"] == "fake"


def test_provider_error_and_fallback() -> None:
    failing = FakeOpenAIProvider([{"status": 500, "body": {"error": "boom"}}])
    backup = FakeOpenAIProvider(
        [
            _chat_completion(
                json.dumps(
                    {
                        "kind": "open_goal",
                        "goal": "Increase text size in Settings",
                        "lang": "hi",
                        "confidence": 0.95,
                    }
                )
            )
        ]
    )
    client = _make_client({"fake": failing, "backup": backup})
    resp = client.post(
        "/v1/intent",
        json={"masked_text": "अक्षर बड़े करो"},
    )
    assert resp.status_code == 200
    env = resp.json()
    assert env["error"] is None
    assert env["provider"] == "backup"
    assert env["result"]["goal"] == "Increase text size in Settings"

    # Explicit failing provider returns provider_error without fallback
    failing.responses.append({"status": 502, "body": {"error": "bad gateway"}})
    resp2 = client.post(
        "/v1/intent",
        json={"masked_text": "अक्षर बड़े करो", "provider": "fake"},
    )
    assert resp2.json()["error"] == "provider_error"


class FakeSttProvider:
    """In-process HTTP transport for deterministic /v1/stt tests."""

    def __init__(self, responses: list[dict[str, Any]]) -> None:
        self.responses = list(responses)
        self.calls: list[dict[str, Any]] = []

    def make_client(self, timeout_s: float) -> httpx.Client:
        def handler(request: httpx.Request) -> httpx.Response:
            self.calls.append({"url": str(request.url), "bytes": len(request.content)})
            spec = self.responses.pop(0) if self.responses else {"status": 500, "body": {}}
            if spec.get("timeout"):
                raise httpx.ReadTimeout("simulated stt timeout", request=request)
            return httpx.Response(
                status_code=int(spec.get("status", 200)),
                json=spec.get("body", {}),
                request=request,
            )

        return httpx.Client(transport=httpx.MockTransport(handler), timeout=timeout_s)


def _make_stt_client(fakes: dict[str, FakeSttProvider], timeout_s: float = 2.0) -> TestClient:
    stt_providers = {
        name: SttProviderConfig(
            name=name,
            url=f"http://fake-{name}.local/speech-to-text",
            model="saaras:v4",
            mode="codemix",
            language_code="unknown",
            api_key_env=None,
            timeout_s=timeout_s,
        )
        for name in fakes
    }
    names = list(fakes.keys())
    registry = RegistryConfig(
        default="",
        fallback=[],
        providers={},
        stt=SttRegistryConfig(default=names[0], fallback=names, providers=stt_providers),
    )
    app = create_app(
        registry=registry,
        contract=Contract.load(PLANNER_DIR),
        stt_client_factory=lambda cfg: fakes[cfg.name].make_client(cfg.timeout_s),
    )
    return TestClient(app)


def test_stt_valid_and_no_audio_or_transcript_logged(caplog: pytest.LogCaptureFixture) -> None:
    canary_transcript = "CANARY_TRANSCRIPT_FONT_BADA_7731"
    canary_audio = b"RIFF\x24\x00\x00\x00WAVEfmt CANARY_AUDIO_BYTES_5512"
    fake = FakeSttProvider(
        [{"status": 200, "body": {"transcript": canary_transcript, "language_code": "hi-IN"}}]
    )
    client = _make_stt_client({"sarvam": fake})
    with caplog.at_level(logging.DEBUG, logger="showhow.server"):
        resp = client.post(
            "/v1/stt",
            files={"file": ("speech.wav", canary_audio, "audio/wav")},
            data={"lang_hint": "unknown"},
        )
    assert resp.status_code == 200
    env = resp.json()
    assert env["error"] is None
    assert env["provider"] == "sarvam"
    assert env["model"] == "saaras:v4"
    assert env["result"] == {"text": canary_transcript, "lang": "hi-IN"}
    assert env["latency_ms"] >= 0

    all_logs = "\n".join(r.getMessage() for r in caplog.records)
    assert canary_transcript not in all_logs
    assert "CANARY_AUDIO_BYTES" not in all_logs
    assert f"text_len={len(canary_transcript)}" in all_logs
    assert "valid=true" in all_logs


def test_stt_rejects_oversized_and_handles_timeout_and_errors() -> None:
    fake = FakeSttProvider(
        [
            {"timeout": True},
            {"status": 502, "body": {"error": "upstream down"}},
        ]
    )
    client = _make_stt_client({"sarvam": fake})

    # > 1 MiB rejected before calling provider
    too_big = b"0" * (MAX_STT_BYTES + 10)
    resp_big = client.post("/v1/stt", files={"file": ("big.wav", too_big, "audio/wav")})
    assert resp_big.status_code == 200
    assert resp_big.json()["error"] == "too_large"
    assert len(fake.calls) == 0

    # Timeout
    resp_to = client.post("/v1/stt", files={"file": ("a.wav", b"RIFF1234", "audio/wav")})
    assert resp_to.json()["error"] == "timeout"

    # Provider 502
    resp_err = client.post("/v1/stt", files={"file": ("a.wav", b"RIFF1234", "audio/wav")})
    assert resp_err.json()["error"] == "provider_error"


def test_providers_toml_loads_stt_section() -> None:
    reg = load_registry(REPO_ROOT / "server" / "providers.toml")
    assert reg.stt is not None
    assert reg.stt.default == "sarvam"
    assert "sarvam" in reg.stt.providers
    assert reg.stt.providers["sarvam"].model == "saaras:v4"
    assert reg.stt.providers["sarvam"].mode == "codemix"
    assert reg.tts is not None
    assert reg.tts.default == "sarvam"
    assert "sarvam" in reg.tts.providers
    assert reg.tts.providers["sarvam"].model == "bulbul:v3"


def _make_tts_client(
    fakes: dict[str, FakeSttProvider],
    languages: tuple[str, ...] = (),
) -> TestClient:
    tts_providers = {
        name: TtsProviderConfig(
            name=name,
            url=f"http://{name}.fake/text-to-speech",
            model="bulbul:v3",
            speaker="ritu",
            pace=0.9,
            sample_rate=24000,
            api_key_env=None,
            timeout_s=2.0,
            languages=languages,
        )
        for name in fakes
    }
    registry = RegistryConfig(
        default="",
        fallback=[],
        providers={},
        tts=TtsRegistryConfig(default=next(iter(fakes)), fallback=[], providers=tts_providers),
    )
    app = create_app(
        registry=registry,
        contract=Contract.load(PLANNER_DIR),
        tts_client_factory=lambda cfg: fakes[cfg.name].make_client(cfg.timeout_s),
    )
    return TestClient(app)


def test_tts_valid_and_no_text_or_audio_logged(caplog: pytest.LogCaptureFixture) -> None:
    canary_text = "CANARY_TTS_HINT_TAMIL_9921"
    canary_b64 = "UklGRiQAAABXQVZFQ0FOQVJZX0FVRElPXzU1MTI="
    fake = FakeSttProvider([{"status": 200, "body": {"audios": [canary_b64]}}])
    client = _make_tts_client({"sarvam": fake})
    with caplog.at_level(logging.DEBUG, logger="showhow.server"):
        resp = client.post("/v1/tts", json={"text": canary_text, "lang": "ta-IN"})
    assert resp.status_code == 200
    env = resp.json()
    assert env["error"] is None
    assert env["provider"] == "sarvam"
    assert env["model"] == "bulbul:v3"
    assert env["result"] == {"audio_base64": canary_b64, "lang": "ta-IN"}

    all_logs = "\n".join(r.getMessage() for r in caplog.records)
    assert canary_text not in all_logs
    assert canary_b64 not in all_logs
    assert f"chars={len(canary_text)}" in all_logs
    assert "valid=true" in all_logs


def test_tts_rejects_oversized_and_empty() -> None:
    fake = FakeSttProvider([])
    client = _make_tts_client({"sarvam": fake})
    assert client.post("/v1/tts", json={"text": "   ", "lang": "hi-IN"}).json()["error"] == "invalid"
    assert client.post("/v1/tts", json={"text": "a" * (MAX_TTS_CHARS + 5), "lang": "hi-IN"}).json()["error"] == "too_large"
    assert len(fake.calls) == 0


def test_tts_rejects_unsupported_declared_language() -> None:
    fake = FakeSttProvider([])
    client = _make_tts_client({"sarvam": fake}, languages=("en-IN", "hi-IN"))
    resp = client.post("/v1/tts", json={"text": "Bonjour", "lang": "fr-FR"})
    assert resp.status_code == 200
    assert resp.json()["error"] == "unsupported_language"
    assert len(fake.calls) == 0


def test_step_system_prompt_injects_regional_language_override() -> None:
    base = "BASE PROMPT"
    assert _step_system_prompt(base, "hi-IN") == base
    assert _step_system_prompt(base, "en-IN") == base
    tamil_prompt = _step_system_prompt(base, "ta-IN")
    assert "Tamil (ta-IN)" in tamil_prompt
    assert "hint.hi" in tamil_prompt
    custom_prompt = _step_system_prompt(base, "fr-FR")
    assert "fr-FR" in custom_prompt
    assert "hint.hi" in custom_prompt


def test_stt_falls_back_to_gemini_on_sarvam_402() -> None:
    sarvam = FakeSttProvider([{"status": 402, "body": {"error": "payment_required"}}])
    gemini = FakeSttProvider(
        [
            {
                "status": 200,
                "body": {
                    "candidates": [
                        {"content": {"parts": [{"text": "brightness badhao"}]}}
                    ]
                },
            }
        ]
    )
    stt_providers = {
        "sarvam": SttProviderConfig(
            name="sarvam",
            url="http://fake-sarvam.local/speech-to-text",
            model="saaras:v4",
            mode="codemix",
            language_code="unknown",
            api_key_env=None,
            timeout_s=2.0,
        ),
        "gemini": SttProviderConfig(
            name="gemini",
            url="http://fake-gemini.local/generateContent",
            model="gemini-3.5-flash-lite",
            mode="gemini_audio",
            language_code="unknown",
            api_key_env=None,
            timeout_s=2.0,
        ),
    }
    fakes = {"sarvam": sarvam, "gemini": gemini}
    registry = RegistryConfig(
        default="",
        fallback=[],
        providers={},
        stt=SttRegistryConfig(default="sarvam", fallback=["gemini"], providers=stt_providers),
    )
    app = create_app(
        registry=registry,
        contract=Contract.load(PLANNER_DIR),
        stt_client_factory=lambda cfg: fakes[cfg.name].make_client(cfg.timeout_s),
    )
    client = TestClient(app)
    resp = client.post(
        "/v1/stt",
        files={"file": ("speech.wav", b"RIFF\x24\x00\x00\x00WAVEfmt ", "audio/wav")},
        data={"lang_hint": "mr-IN"},
    )
    assert resp.status_code == 200
    env = resp.json()
    assert env["error"] is None
    assert env["provider"] == "gemini"
    assert env["result"] == {"text": "brightness badhao", "lang": "mr-IN"}
    assert len(sarvam.calls) == 1
    assert len(gemini.calls) == 1


def test_intent_suggest_validates_goal_and_reply():
    scripted = FakeOpenAIProvider(
        [
            # First response missing reply -> triggers 1-shot repair
            _chat_completion(
                json.dumps(
                    {
                        "kind": "suggest",
                        "goal": "Open WhatsApp Manage storage to delete large files",
                        "reply": None,
                        "lang": "mixed",
                        "confidence": 0.9,
                    }
                )
            ),
            # Repaired response includes both goal and reply
            _chat_completion(
                json.dumps(
                    {
                        "kind": "suggest",
                        "goal": "Open WhatsApp Manage storage to delete large files",
                        "reply": "This can happen when phone storage is full. Should we free up space by deleting large WhatsApp files?",
                        "lang": "mixed",
                        "confidence": 0.92,
                    }
                )
            ),
        ]
    )
    registry = RegistryConfig(
        default="fake",
        fallback=[],
        providers={
            "fake": ProviderConfig(
                name="fake",
                base_url="http://fake.local/v1",
                model="fake-model",
                api_key_env=None,
                timeout_s=2.0,
                json_mode="json_object",
            )
        },
    )
    app = create_app(
        registry=registry,
        contract=Contract.load(PLANNER_DIR),
        http_client_factory=lambda cfg: scripted.make_client(cfg.timeout_s),
    )
    client = TestClient(app)
    resp = client.post(
        "/v1/intent",
        json={
            "masked_text": "i am unable to get any more messages on whatsapp, kya karu",
            "lang": "hi-IN",
        },
    )
    assert resp.status_code == 200
    env = resp.json()
    assert env["error"] is None
    assert env["result"]["kind"] == "suggest"
    assert "Manage storage" in env["result"]["goal"]
    assert "free up space" in env["result"]["reply"]
    assert len(scripted.calls) == 2
    assert "Hindi" in scripted.calls[0]["messages"][0]["content"]


def test_intent_open_goal_requires_non_empty_goal():
    scripted = FakeOpenAIProvider(
        [
            # First response has blank goal -> triggers 1-shot repair
            _chat_completion(
                json.dumps(
                    {
                        "kind": "open_goal",
                        "goal": "   ",
                        "lang": "en",
                        "confidence": 0.9,
                    }
                )
            ),
            _chat_completion(
                json.dumps(
                    {
                        "kind": "open_goal",
                        "goal": "Increase text size in Settings",
                        "lang": "en",
                        "confidence": 0.94,
                    }
                )
            ),
        ]
    )
    client = _make_client({"fake": scripted})
    resp = client.post(
        "/v1/intent",
        json={"masked_text": "make text bigger"},
    )
    assert resp.status_code == 200
    env = resp.json()
    assert env["error"] is None
    assert env["result"]["kind"] == "open_goal"
    assert env["result"]["goal"] == "Increase text size in Settings"
    assert len(scripted.calls) == 2


