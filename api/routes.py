"""Every API route lives on this router (spec 2.2, point 1).

Each route does the same three things: apply the fixed PIN/OTP rule, ask Sarvam, validate what came back. If the key is
missing or Sarvam fails, it returns a valid fallback marked {"fallback": true} and never a 500, so the browser carries
on offline. Nothing is stored and nothing is logged: not audio, not transcripts, not lessons.
"""
from fastapi import APIRouter, File, Form, UploadFile
from fastapi.responses import JSONResponse, Response
from pydantic import BaseModel, ConfigDict, Field

from . import assist, config, prompts, sarvam
from .validate import FIXED_LINE, mentions_pin, parse_json, strip_think, template_response, validate_compose, validate_intent, SENSITIVE

router = APIRouter(prefix="/api")


class Body(BaseModel):
    model_config = ConfigDict(extra="ignore")      # anything unexpected in a request is dropped


@router.get("/health")
def health():
    # Only ok/ai. Never the key and never anything derived from it (spec 2.3).
    return {"ok": True, "ai": config.ai_enabled()}


# ---- speech to text ----
@router.post("/stt")
async def stt(audio: UploadFile = File(...), langHint: str = Form("unknown")):
    fallback = {"text": "", "lang": "", "fallback": True}
    try:
        data = await audio.read(config.MAX_AUDIO_BYTES + 1)
        if not data or len(data) > config.MAX_AUDIO_BYTES:
            return fallback
        text, lang = await sarvam.transcribe(data, audio.filename or "clip.webm", audio.content_type or "audio/webm", langHint)
        return {"text": text, "lang": lang}
    except Exception:                               # Unavailable, or anything unexpected: never a 500
        return fallback


# ---- text to speech ----
class TtsIn(Body):
    text: str = Field(max_length=2500)
    lang: str = "hi-IN"
    pace: float = 1.0


@router.post("/tts")
async def tts(body: TtsIn):
    try:
        lang = body.lang if body.lang in ("hi-IN", "en-IN") else "en-IN"
        wav = await sarvam.speak(body.text, lang, body.pace)
        return Response(content=wav, media_type="audio/wav")
    except Exception:
        return JSONResponse({"fallback": True})     # the browser then speaks with its own voice


# ---- intent ----
class LessonIn(Body):
    lessonId: str
    title: dict | str | None = None
    triggers: list[dict] = Field(default_factory=list, max_length=40)


class IntentIn(Body):
    utterance: str = Field(max_length=300)
    lang: str = "en"
    lessons: list[LessonIn] = Field(max_length=50)


@router.post("/intent")
async def intent(body: IntentIn):
    nothing = {"lessonId": None, "confidence": 0.0, "clarify": None, "fallback": True}
    if mentions_pin(body.utterance):                # a request about a PIN or OTP never goes to a model
        return nothing
    lessons = [l.model_dump() for l in body.lessons]
    if not lessons:
        return nothing
    try:
        raw = parse_json(await sarvam.chat(prompts.intent(body.utterance, lessons), max_tokens=250, temperature=0.0))
        return validate_intent(raw, lessons)
    except Exception:
        return nothing


# ---- lesson compose ----
class StepIn(Body):
    index: int
    label: str = Field("", max_length=80)
    descriptor: dict = Field(default_factory=dict)
    narration: str = Field("", max_length=400)
    template: dict                                  # the browser's own caption for this step: {"hi": "", "en": ""}


class ComposeIn(Body):
    steps: list[StepIn] = Field(max_length=30)
    targetLangs: list[str] = Field(default_factory=lambda: ["hi", "en"])
    appId: str = Field("", max_length=40)           # which app the task is in, so the title and phrases fit


@router.post("/lesson/compose")
async def compose(body: ComposeIn):
    steps = [s.model_dump() for s in body.steps]
    for s in steps:
        if SENSITIVE.search(s["narration"]):        # private-sounding speech is never sent to a model
            s["narration"] = ""
        s["template"] = {lang: str((s["template"] or {}).get(lang, "")) for lang in ("hi", "en")}
    try:
        raw = parse_json(await sarvam.chat(prompts.compose(steps, body.appId), max_tokens=1800, temperature=0.3))
        return validate_compose(raw, steps)
    except Exception:
        return template_response(steps)


# ---- assist (voice commands while a lesson runs) ----
class AssistIn(Body):
    utterance: str = Field(max_length=300)
    lessonId: str | None = None
    stepIndex: int | None = None
    screen: str | None = None
    descriptor: dict = Field(default_factory=dict)
    caption: str = Field("", max_length=300)
    lang: str = "en"


@router.post("/assist")
async def assist_route(body: AssistIn):
    if mentions_pin(body.utterance):                # fixed answer, before anything else, and no model call
        return {"intent": "other", "reply": {"hi": FIXED_LINE, "en": FIXED_LINE}, "fixed": True}
    intent_name = assist.keyword_intent(body.utterance)
    if intent_name:                                 # a clear command needs no model
        return {"intent": intent_name, "reply": assist.REPLIES[intent_name], "source": "keywords"}
    try:
        raw = parse_json(await sarvam.chat(prompts.assist(body.utterance, body.caption, body.descriptor, body.lang), max_tokens=250)) or {}
        reply = raw.get("reply")
        reply = reply if isinstance(reply, dict) else {}
        # only an intent and words come back: never a target, a screen or a step
        return {"intent": raw.get("intent") if raw.get("intent") in assist.INTENTS else "other",
                "reply": {lang: strip_think(str(reply.get(lang, "")))[:200] for lang in ("hi", "en") if reply.get(lang)},
                "source": "model"}
    except Exception:
        return {"intent": "other", "reply": {}, "fallback": True}
