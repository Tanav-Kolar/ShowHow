from __future__ import annotations

import os
import tomllib
from dataclasses import dataclass, field
from pathlib import Path


@dataclass(frozen=True)
class ProviderConfig:
    name: str
    base_url: str
    model: str
    api_key_env: str | None
    json_mode: str  # "json_schema" | "json_object" | "none"
    timeout_s: float
    languages: tuple[str, ...] = field(default_factory=tuple)

    def api_key(self) -> str | None:
        if not self.api_key_env:
            return None
        val = os.environ.get(self.api_key_env, "").strip()
        return val or None

    def is_usable(self) -> bool:
        return self.api_key_env is None or self.api_key() is not None


@dataclass(frozen=True)
class SttProviderConfig:
    name: str
    url: str
    model: str
    mode: str
    language_code: str
    api_key_env: str | None
    timeout_s: float
    languages: tuple[str, ...] = field(default_factory=tuple)

    def api_key(self) -> str | None:
        if not self.api_key_env:
            return None
        val = os.environ.get(self.api_key_env, "").strip()
        return val or None

    def is_usable(self) -> bool:
        return self.api_key_env is None or self.api_key() is not None


@dataclass(frozen=True)
class SttRegistryConfig:
    default: str
    fallback: list[str]
    providers: dict[str, SttProviderConfig]

    def candidate_chain(self, requested: str | None) -> list[SttProviderConfig]:
        if requested:
            cfg = self.providers.get(requested)
            return [cfg] if (cfg and cfg.is_usable()) else []
        ordered: list[str] = []
        for name in [self.default, *self.fallback]:
            if name and name not in ordered:
                ordered.append(name)
        return [
            self.providers[name]
            for name in ordered
            if name in self.providers and self.providers[name].is_usable()
        ]


@dataclass(frozen=True)
class TtsProviderConfig:
    name: str
    url: str
    model: str
    speaker: str
    pace: float
    sample_rate: int
    api_key_env: str | None
    timeout_s: float
    languages: tuple[str, ...] = field(default_factory=tuple)

    def api_key(self) -> str | None:
        if not self.api_key_env:
            return None
        val = os.environ.get(self.api_key_env, "").strip()
        return val or None

    def is_usable(self) -> bool:
        return self.api_key_env is None or self.api_key() is not None


@dataclass(frozen=True)
class TtsRegistryConfig:
    default: str
    fallback: list[str]
    providers: dict[str, TtsProviderConfig]

    def candidate_chain(self, requested: str | None) -> list[TtsProviderConfig]:
        if requested:
            cfg = self.providers.get(requested)
            return [cfg] if (cfg and cfg.is_usable()) else []
        ordered: list[str] = []
        for name in [self.default, *self.fallback]:
            if name and name not in ordered:
                ordered.append(name)
        return [
            self.providers[name]
            for name in ordered
            if name in self.providers and self.providers[name].is_usable()
        ]


@dataclass(frozen=True)
class RegistryConfig:
    default: str
    fallback: list[str]
    providers: dict[str, ProviderConfig]
    stt: SttRegistryConfig | None = None
    tts: TtsRegistryConfig | None = None

    def usable_providers(self) -> list[ProviderConfig]:
        return [p for p in self.providers.values() if p.is_usable()]

    def usable_stt_providers(self) -> list[SttProviderConfig]:
        return [p for p in self.stt.providers.values() if p.is_usable()] if self.stt else []

    def usable_tts_providers(self) -> list[TtsProviderConfig]:
        return [p for p in self.tts.providers.values() if p.is_usable()] if self.tts else []

    def candidate_chain(self, requested: str | None) -> list[ProviderConfig]:
        if requested:
            cfg = self.providers.get(requested)
            return [cfg] if (cfg and cfg.is_usable()) else []
        ordered_names: list[str] = []
        for name in [self.default, *self.fallback]:
            if name and name not in ordered_names:
                ordered_names.append(name)
        return [
            self.providers[name]
            for name in ordered_names
            if name in self.providers and self.providers[name].is_usable()
        ]


def resolve_planner_dir() -> Path:
    env_dir = os.environ.get("SHOWHOW_PLANNER_DIR")
    if env_dir:
        return Path(env_dir)
    docker_dir = Path("/planner")
    if docker_dir.is_dir():
        return docker_dir
    return Path(__file__).resolve().parents[2] / "planner"


def resolve_providers_path() -> Path:
    env_path = os.environ.get("SHOWHOW_PROVIDERS_TOML")
    if env_path:
        return Path(env_path)
    return Path(__file__).resolve().parents[1] / "providers.toml"


def _parse_languages(raw_value: object) -> tuple[str, ...]:
    if not isinstance(raw_value, list):
        return ()
    return tuple(str(x).strip() for x in raw_value if str(x).strip())


def load_registry(path: Path | None = None) -> RegistryConfig:
    toml_path = path or resolve_providers_path()
    with toml_path.open("rb") as f:
        raw = tomllib.load(f)

    providers: dict[str, ProviderConfig] = {}
    for key, tbl in raw.get("providers", {}).items():
        name = str(tbl.get("name", key))
        providers[name] = ProviderConfig(
            name=name,
            base_url=str(tbl["base_url"]),
            model=str(tbl["model"]),
            api_key_env=str(tbl["api_key_env"]) if tbl.get("api_key_env") else None,
            json_mode=str(tbl.get("json_mode", "json_object")),
            timeout_s=float(tbl.get("timeout_s", 6.0)),
            languages=_parse_languages(tbl.get("languages")),
        )

    stt_raw = raw.get("stt")
    stt_reg: SttRegistryConfig | None = None
    if isinstance(stt_raw, dict):
        stt_providers: dict[str, SttProviderConfig] = {}
        for key, tbl in stt_raw.items():
            if not isinstance(tbl, dict):
                continue
            name = str(tbl.get("name", key))
            stt_providers[name] = SttProviderConfig(
                name=name,
                url=str(tbl["url"]),
                model=str(tbl["model"]),
                mode=str(tbl.get("mode", "codemix")),
                language_code=str(tbl.get("language_code", "unknown")),
                api_key_env=str(tbl["api_key_env"]) if tbl.get("api_key_env") else None,
                timeout_s=float(tbl.get("timeout_s", 8.0)),
                languages=_parse_languages(tbl.get("languages")),
            )
        stt_reg = SttRegistryConfig(
            default=str(stt_raw.get("default", "")),
            fallback=[str(x) for x in stt_raw.get("fallback", [])],
            providers=stt_providers,
        )

    tts_raw = raw.get("tts")
    tts_reg: TtsRegistryConfig | None = None
    if isinstance(tts_raw, dict):
        tts_providers: dict[str, TtsProviderConfig] = {}
        for key, tbl in tts_raw.items():
            if not isinstance(tbl, dict):
                continue
            name = str(tbl.get("name", key))
            tts_providers[name] = TtsProviderConfig(
                name=name,
                url=str(tbl["url"]),
                model=str(tbl["model"]),
                speaker=str(tbl.get("speaker", "ritu")),
                pace=float(tbl.get("pace", 0.9)),
                sample_rate=int(tbl.get("sample_rate", 24000)),
                api_key_env=str(tbl["api_key_env"]) if tbl.get("api_key_env") else None,
                timeout_s=float(tbl.get("timeout_s", 6.0)),
                languages=_parse_languages(tbl.get("languages")),
            )
        tts_reg = TtsRegistryConfig(
            default=str(tts_raw.get("default", "")),
            fallback=[str(x) for x in tts_raw.get("fallback", [])],
            providers=tts_providers,
        )

    return RegistryConfig(
        default=str(raw.get("default", "")),
        fallback=[str(x) for x in raw.get("fallback", [])],
        providers=providers,
        stt=stt_reg,
        tts=tts_reg,
    )
