"""Everything that checks or cleans model output. Pure functions, so they are easy to test.

The rule behind this file (spec rule 2): the model only ever supplies words. Which screen, which element and which step
come from the recording or the lesson, so nothing the model returns can change them.
"""
import json
import re

DEFAULT_TITLE = {"hi": "मेरा पाठ", "en": "My lesson"}
DEFAULT_COMPLETION = {"hi": "आपने यह ख़ुद किया!", "en": "You did this yourself!"}
FIXED_LINE = "Showhow kabhi PIN ya OTP nahi poochta. Ise kisi ko na batayein."

# anything private: PIN, OTP, password, CVV, Aadhaar, or four or more digits in a row
SENSITIVE = re.compile(r"\b(pin|otp|password|cvv|aadhaar|aadhar)\b|पिन|ओटीपी|पासवर्ड|सीवीवी|आधार|\d{4,}", re.IGNORECASE)
# the narrower rule for requests: PIN, OTP or password
PIN_WORDS = re.compile(r"\b(pin|otp|password)\b|पिन|ओटीपी|पासवर्ड", re.IGNORECASE)

MAX_CAPTION = 90
LANGS = ("hi", "hi-Latn", "en")


def mentions_pin(text: str) -> bool:
    return bool(PIN_WORDS.search(text or ""))


def strip_think(text: str) -> str:
    """Remove any reasoning block a model may put in front of its answer."""
    text = re.sub(r"<think>.*?</think>", "", text or "", flags=re.DOTALL | re.IGNORECASE)
    return re.sub(r"^.*?</think>", "", text, flags=re.DOTALL | re.IGNORECASE).strip()   # an opening tag that got cut off


def parse_json(text: str):
    """The first JSON object in a model reply, or None. Handles code fences and chatter around the JSON."""
    text = strip_think(text)
    fenced = re.search(r"```(?:json)?\s*(\{.*\})\s*```", text, flags=re.DOTALL)
    if fenced:
        text = fenced.group(1)
    start, end = text.find("{"), text.rfind("}")
    if start < 0 or end <= start:
        return None
    try:
        value = json.loads(text[start:end + 1])
    except ValueError:
        return None
    return value if isinstance(value, dict) else None


def _title(lesson: dict, lang: str) -> str:
    t = lesson.get("title")
    if isinstance(t, dict):
        return str(t.get(lang) or t.get("en") or t.get("hi") or lesson.get("lessonId", ""))
    return str(t or lesson.get("lessonId", ""))


# ---- /api/intent ----
def validate_intent(raw, lessons: list[dict]) -> dict:
    """lessonId must be one of the given ids; if the model is unsure (below 0.6) return a question naming the top two."""
    ids = [l["lessonId"] for l in lessons]
    raw = raw if isinstance(raw, dict) else {}
    lesson_id = raw.get("lessonId") if raw.get("lessonId") in ids else None
    try:
        confidence = min(1.0, max(0.0, float(raw.get("confidence", 0))))
    except (TypeError, ValueError):
        confidence = 0.0
    if lesson_id and confidence >= 0.6:
        return {"lessonId": lesson_id, "confidence": confidence, "clarify": None}

    candidates = [c for c in (raw.get("candidates") or []) if c in ids]
    if lesson_id and lesson_id not in candidates:
        candidates.insert(0, lesson_id)
    for l in lessons:                     # fewer than two named: fill from the list so the question still makes sense
        if len(candidates) >= 2:
            break
        if l["lessonId"] not in candidates:
            candidates.append(l["lessonId"])
    top = [next(l for l in lessons if l["lessonId"] == c) for c in candidates[:2]]
    if not top:
        return {"lessonId": None, "confidence": confidence, "clarify": None}
    en = " or ".join(f"“{_title(l, 'en')}”" for l in top)
    hi = " या ".join(f"“{_title(l, 'hi')}”" for l in top)
    return {"lessonId": None, "confidence": confidence,
            "clarify": {"hi": f"क्या आप {hi} सीखना चाहते हैं?", "en": f"Did you mean {en}?"}}


# ---- /api/lesson/compose ----
def _text(value, limit: int):
    if not isinstance(value, str):
        return None
    value = value.strip()
    return value if value and len(value) <= limit and not SENSITIVE.search(value) else None


def _pair(value, limit: int, default: dict) -> dict:
    value = value if isinstance(value, dict) else {}
    return {lang: _text(value.get(lang), limit) or default[lang] for lang in ("hi", "en")}


DEVANAGARI = re.compile(r"[ऀ-ॿ]")


def _trigger_lang(text: str, claimed: str) -> str:
    """Models mislabel scripts. The script itself is the truth: Devanagari is 'hi', and Latin letters cannot be 'hi'."""
    if DEVANAGARI.search(text):
        return "hi"
    return "hi-Latn" if claimed == "hi" else claimed


def template_response(steps: list[dict]) -> dict:
    return {
        "title": dict(DEFAULT_TITLE), "triggers": [], "completion": dict(DEFAULT_COMPLETION), "fallback": True,
        "steps": [{"index": s["index"], "caption": dict(s["template"]), "source": "template"} for s in steps],
    }


def validate_compose(raw, steps: list[dict]) -> dict:
    """Take only words from the model: a caption per input step, a title, trigger phrases and a completion line.
    Any caption over 90 characters or holding 4+ digits (or other private wording) becomes the template caption."""
    if not isinstance(raw, dict):
        return template_response(steps)
    by_index = {}
    for item in raw.get("steps") or []:
        if isinstance(item, dict) and isinstance(item.get("index"), int) and item["index"] not in by_index:
            by_index[item["index"]] = item
    out_steps = []
    for s in steps:                       # the input decides which steps exist; extras from the model are ignored
        cap = (by_index.get(s["index"]) or {}).get("caption")
        cap = cap if isinstance(cap, dict) else {}
        good = {lang: _text(cap.get(lang), MAX_CAPTION) for lang in ("hi", "en")}
        use_model = all(good.values())     # one bad language replaces the pair, so a step is never half AI and half template
        out_steps.append({
            "index": s["index"], "source": "ai" if use_model else "template",
            "caption": good if use_model else dict(s["template"]),
        })
    triggers, seen = [], set()
    for t in raw.get("triggers") or []:
        if not isinstance(t, dict) or t.get("lang") not in LANGS:
            continue
        text = _text(t.get("text"), 80)
        if text and text.lower() not in seen and len(triggers) < 12:
            seen.add(text.lower())
            triggers.append({"text": text, "lang": _trigger_lang(text, t["lang"])})
    return {
        "title": _pair(raw.get("title"), 60, DEFAULT_TITLE), "triggers": triggers,
        "steps": out_steps, "completion": _pair(raw.get("completion"), 60, DEFAULT_COMPLETION),
    }
