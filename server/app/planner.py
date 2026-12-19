from __future__ import annotations

import json
import logging
import os
import re
import time
from dataclasses import dataclass
from datetime import datetime, timezone
from pathlib import Path
from typing import Any, Callable

import jsonschema
from openai import APIConnectionError, APIError, APITimeoutError, OpenAI

from .config import ProviderConfig, RegistryConfig

logger = logging.getLogger("showhow.server")

_CODE_FENCE_RE = re.compile(r"^```(?:json)?\s*|\s*```$", re.IGNORECASE)
_META_SCHEMA_KEYS = {"$schema", "$id", "contractVersion", "title"}


@dataclass(frozen=True)
class Contract:
    intent_prompt: str
    intent_schema: dict[str, Any]
    step_prompt: str
    step_schema: dict[str, Any]

    @classmethod
    def load(cls, planner_dir: Path) -> "Contract":
        return cls(
            intent_prompt=(planner_dir / "intent.prompt.md").read_text(encoding="utf-8"),
            intent_schema=json.loads((planner_dir / "intent.schema.json").read_text(encoding="utf-8")),
            step_prompt=(planner_dir / "step.prompt.md").read_text(encoding="utf-8"),
            step_schema=json.loads((planner_dir / "step.schema.json").read_text(encoding="utf-8")),
        )


def _strip_meta_keys(schema: dict[str, Any]) -> dict[str, Any]:
    return {k: v for k, v in schema.items() if k not in _META_SCHEMA_KEYS}


def _response_format(provider: ProviderConfig, schema_name: str, schema: dict[str, Any]) -> dict[str, Any] | None:
    if provider.json_mode == "json_schema":
        return {
            "type": "json_schema",
            "json_schema": {
                "name": schema_name,
                "strict": True,
                "schema": _strip_meta_keys(schema),
            },
        }
    if provider.json_mode == "json_object":
        return {"type": "json_object"}
    return None


def _parse_json_object(raw_text: str) -> tuple[dict[str, Any] | None, str | None]:
    cleaned = _CODE_FENCE_RE.sub("", raw_text.strip()).strip()
    try:
        parsed = json.loads(cleaned)
    except json.JSONDecodeError as exc:
        return None, f"Invalid JSON: {exc.msg}"
    if not isinstance(parsed, dict):
        return None, "Expected a JSON object at top level"
    return parsed, None


def _validate_intent(data: dict[str, Any], schema: dict[str, Any]) -> str | None:
    try:
        jsonschema.validate(instance=data, schema=schema)
    except jsonschema.ValidationError as exc:
        return exc.message
    kind = data.get("kind")
    goal = data.get("goal")
    reply = data.get("reply")
    if kind == "open_goal":
        if not goal or not str(goal).strip():
            return "goal must be a non-empty string when kind is 'open_goal'"
        if reply is not None:
            return "reply must be null unless kind is 'suggest'"
    elif kind == "suggest":
        if not goal or not str(goal).strip():
            return "goal must be a non-empty string when kind is 'suggest'"
        if not reply or not str(reply).strip():
            return "reply must be a non-empty string when kind is 'suggest'"
    else:
        if goal is not None:
            return "goal must be null unless kind is 'open_goal' or 'suggest'"
        if reply is not None:
            return "reply must be null unless kind is 'suggest'"
    return None


def _validate_step(
    data: dict[str, Any],
    schema: dict[str, Any],
    elements_by_n: dict[int, dict[str, Any]],
) -> str | None:
    try:
        jsonschema.validate(instance=data, schema=schema)
    except jsonschema.ValidationError as exc:
        return exc.message
    action = data.get("action")
    n = data.get("n")
    if action == "point":
        if not isinstance(n, int) or n not in elements_by_n:
            return f"n must be one of the listed screen element numbers: {sorted(elements_by_n.keys())}"
        label = str(elements_by_n[n].get("label", ""))
        if label.startswith("<ITEM_") and label.endswith(">"):
            return (
                f"Cannot point at opaque placeholder {label}. "
                "Return action='unsure', n=null with a hint asking the user to pick the contact/item themselves."
            )
    return None


def _resolve_log_dir() -> Path | None:
    env_dir = os.environ.get("SHOWHOW_LOG_DIR")
    if env_dir:
        return Path(env_dir)
    docker_logs = Path("/srv/logs")
    if docker_logs.is_dir():
        return docker_logs
    return None


def _append_log_line(filename: str, line: str) -> None:
    log_dir = _resolve_log_dir()
    if log_dir is None:
        return
    try:
        log_dir.mkdir(parents=True, exist_ok=True)
        with (log_dir / filename).open("a", encoding="utf-8") as f:
            f.write(line + "\n")
    except OSError:
        pass


def _record_call_logs(endpoint: str, user_payload: dict[str, Any], env: dict[str, Any]) -> None:
    ts = datetime.now(timezone.utc).isoformat(timespec="seconds")
    valid = "true" if env.get("error") is None else "false"
    err = env.get("error") or "none"
    tokens = env.get("tokens") or {}
    _append_log_line(
        "telemetry.log",
        (
            f"{ts} endpoint={endpoint} provider={env.get('provider', '')} "
            f"model={env.get('model', '')} latency_ms={env.get('latency_ms', 0)} "
            f"tokens_in={tokens.get('in', 0)} tokens_out={tokens.get('out', 0)} "
            f"valid={valid} error={err}"
        ),
    )
    # Opt-in local developer trace ONLY when explicitly enabled (strictly OFF by default).
    if os.environ.get("SHOWHOW_DEV_TRACE") == "1":
        _append_log_line(
            "dev_trace.jsonl",
            json.dumps(
                {"ts": ts, "endpoint": endpoint, "request": user_payload, "response": env},
                ensure_ascii=False,
            ),
        )


def _envelope(
    *,
    result: dict[str, Any] | None,
    error: str | None,
    provider: str,
    model: str,
    latency_ms: int,
    tokens_in: int,
    tokens_out: int,
) -> dict[str, Any]:
    return {
        "result": result,
        "error": error,
        "provider": provider,
        "model": model,
        "latency_ms": latency_ms,
        "tokens": {"in": tokens_in, "out": tokens_out},
    }


def _call_single_provider(
    provider: ProviderConfig,
    *,
    system_prompt: str,
    user_payload: dict[str, Any],
    schema_name: str,
    schema: dict[str, Any],
    validator: Callable[[dict[str, Any]], str | None],
    http_client_factory: Callable[[ProviderConfig], Any] | None = None,
) -> dict[str, Any]:
    start = time.monotonic()
    tokens_in = 0
    tokens_out = 0

    client_kwargs: dict[str, Any] = {
        "base_url": provider.base_url,
        "api_key": provider.api_key() or "ollama",
        "timeout": provider.timeout_s,
        "max_retries": 0,
    }
    if http_client_factory is not None:
        client_kwargs["http_client"] = http_client_factory(provider)
    client = OpenAI(**client_kwargs)

    messages: list[dict[str, str]] = [
        {"role": "system", "content": system_prompt},
        {"role": "user", "content": json.dumps(user_payload, ensure_ascii=False)},
    ]
    fmt = _response_format(provider, schema_name, schema)

    last_error = "invalid"
    for attempt in range(2):  # Initial call + at most 1 repair retry
        try:
            kwargs: dict[str, Any] = {
                "model": provider.model,
                "messages": messages,
                "temperature": 0.0,
            }
            if fmt is not None:
                kwargs["response_format"] = fmt
            resp = client.chat.completions.create(**kwargs)
        except APITimeoutError:
            latency_ms = int((time.monotonic() - start) * 1000)
            logger.info(
                "call provider=%s model=%s latency_ms=%d tokens_in=%d tokens_out=%d valid=false error=timeout",
                provider.name,
                provider.model,
                latency_ms,
                tokens_in,
                tokens_out,
            )
            return _envelope(
                result=None,
                error="timeout",
                provider=provider.name,
                model=provider.model,
                latency_ms=latency_ms,
                tokens_in=tokens_in,
                tokens_out=tokens_out,
            )
        except (APIConnectionError, APIError, Exception):
            latency_ms = int((time.monotonic() - start) * 1000)
            logger.info(
                "call provider=%s model=%s latency_ms=%d tokens_in=%d tokens_out=%d valid=false error=provider_error",
                provider.name,
                provider.model,
                latency_ms,
                tokens_in,
                tokens_out,
            )
            return _envelope(
                result=None,
                error="provider_error",
                provider=provider.name,
                model=provider.model,
                latency_ms=latency_ms,
                tokens_in=tokens_in,
                tokens_out=tokens_out,
            )

        if resp.usage is not None:
            tokens_in += int(resp.usage.prompt_tokens or 0)
            tokens_out += int(resp.usage.completion_tokens or 0)

        content = ""
        if resp.choices and resp.choices[0].message and resp.choices[0].message.content:
            content = resp.choices[0].message.content

        parsed, parse_err = _parse_json_object(content)
        val_err = parse_err if parse_err is not None else validator(parsed)  # type: ignore[arg-type]

        if val_err is None and parsed is not None:
            latency_ms = int((time.monotonic() - start) * 1000)
            logger.info(
                "call provider=%s model=%s latency_ms=%d tokens_in=%d tokens_out=%d valid=true error=none",
                provider.name,
                provider.model,
                latency_ms,
                tokens_in,
                tokens_out,
            )
            return _envelope(
                result=parsed,
                error=None,
                provider=provider.name,
                model=provider.model,
                latency_ms=latency_ms,
                tokens_in=tokens_in,
                tokens_out=tokens_out,
            )

        last_error = "invalid"
        if attempt == 0:
            messages.append({"role": "assistant", "content": content})
            messages.append(
                {
                    "role": "user",
                    "content": (
                        f"Your previous JSON was invalid: {val_err}. "
                        "Return ONLY a single valid JSON object strictly matching the schema."
                    ),
                }
            )

    latency_ms = int((time.monotonic() - start) * 1000)
    logger.info(
        "call provider=%s model=%s latency_ms=%d tokens_in=%d tokens_out=%d valid=false error=%s",
        provider.name,
        provider.model,
        latency_ms,
        tokens_in,
        tokens_out,
    )
    return _envelope(
        result=None,
        error=last_error,
        provider=provider.name,
        model=provider.model,
        latency_ms=latency_ms,
        tokens_in=tokens_in,
        tokens_out=tokens_out,
    )


_LANG_DISPLAY_NAMES: dict[str, str] = {
    "en-IN": "English",
    "hi-IN": "Hindi",
    "ta-IN": "Tamil",
    "te-IN": "Telugu",
    "kn-IN": "Kannada",
    "ml-IN": "Malayalam",
    "bn-IN": "Bengali",
    "mr-IN": "Marathi",
    "gu-IN": "Gujarati",
    "pa-IN": "Punjabi",
    "od-IN": "Odia",
}


def _step_system_prompt(base_prompt: str, lang: str | None) -> str:
    code = (lang or "").strip()
    if not code or code in ("hi", "hi-IN", "en", "en-IN"):
        return base_prompt
    name = _LANG_DISPLAY_NAMES.get(code)
    label = f"{name} ({code})" if name else code
    return (
        f"{base_prompt}\n\n"
        f"IMPORTANT LANGUAGE OVERRIDE: The user's chosen language is {label}. "
        f"Write `hint.hi` in natural, simple, everyday {name or code} (using its native script, max 80 chars) "
        f"and keep `hint.en` in simple English."
    )


def _intent_system_prompt(base_prompt: str, lang: str | None) -> str:
    code = (lang or "").strip()
    if not code:
        return base_prompt
    if code in ("en", "en-IN"):
        name = "English"
    elif code in ("hi", "hi-IN"):
        name = "Hindi"
    else:
        name = _LANG_DISPLAY_NAMES.get(code)
    label = f"{name} ({code})" if name else code
    return (
        f"{base_prompt}\n\n"
        f"IMPORTANT LANGUAGE OVERRIDE: The user's chosen language is {label}. "
        f"Whenever `kind` is \"suggest\", write `reply` in natural, simple, warm everyday {name or code} "
        f"(using its native script, max 220 chars), and keep `goal` as a short English imperative."
    )


def run_intent(
    registry: RegistryConfig,
    contract: Contract,
    *,
    masked_text: str,
    lang: str | None = None,
    provider_override: str | None = None,
    http_client_factory: Callable[[ProviderConfig], Any] | None = None,
) -> dict[str, Any]:
    candidates = registry.candidate_chain(provider_override)
    if not candidates:
        logger.info("call provider=none model=none latency_ms=0 tokens_in=0 tokens_out=0 valid=false error=no_provider")
        return _envelope(
            result=None,
            error="no_provider",
            provider=provider_override or "",
            model="",
            latency_ms=0,
            tokens_in=0,
            tokens_out=0,
        )

    user_payload: dict[str, Any] = {"masked_text": masked_text}
    if lang:
        user_payload["lang"] = lang

    system_prompt = _intent_system_prompt(contract.intent_prompt, lang)
    last_env: dict[str, Any] | None = None
    for provider in candidates:
        env = _call_single_provider(
            provider,
            system_prompt=system_prompt,
            user_payload=user_payload,
            schema_name="showhow_intent",
            schema=contract.intent_schema,
            validator=lambda d: _validate_intent(d, contract.intent_schema),
            http_client_factory=http_client_factory,
        )
        if env["error"] is None:
            _record_call_logs("/v1/intent", user_payload, env)
            return env
        last_env = env
    assert last_env is not None
    _record_call_logs("/v1/intent", user_payload, last_env)
    return last_env


def run_step(
    registry: RegistryConfig,
    contract: Contract,
    *,
    goal: str,
    history: list[dict[str, Any]],
    screen: dict[str, Any],
    device: str | None = None,
    lang: str | None = None,
    provider_override: str | None = None,
    http_client_factory: Callable[[ProviderConfig], Any] | None = None,
) -> dict[str, Any]:
    candidates = registry.candidate_chain(provider_override)
    if not candidates:
        logger.info("call provider=none model=none latency_ms=0 tokens_in=0 tokens_out=0 valid=false error=no_provider")
        return _envelope(
            result=None,
            error="no_provider",
            provider=provider_override or "",
            model="",
            latency_ms=0,
            tokens_in=0,
            tokens_out=0,
        )

    elements = screen.get("elements", []) if isinstance(screen, dict) else []
    elements_by_n = {
        int(el["n"]): el for el in elements if isinstance(el, dict) and isinstance(el.get("n"), int)
    }
    user_payload: dict[str, Any] = {"goal": goal, "history": history[-8:], "screen": screen}
    if device:
        user_payload["device"] = device
    if lang:
        user_payload["lang"] = lang

    system_prompt = _step_system_prompt(contract.step_prompt, lang)

    last_env: dict[str, Any] | None = None
    for provider in candidates:
        env = _call_single_provider(
            provider,
            system_prompt=system_prompt,
            user_payload=user_payload,
            schema_name="showhow_step",
            schema=contract.step_schema,
            validator=lambda d: _validate_step(d, contract.step_schema, elements_by_n),
            http_client_factory=http_client_factory,
        )
        if env["error"] is None:
            _record_call_logs("/v1/step", user_payload, env)
            return env
        last_env = env
    assert last_env is not None
    _record_call_logs("/v1/step", user_payload, last_env)
    return last_env
