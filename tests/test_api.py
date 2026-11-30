"""API tests. Sarvam is replaced with fakes, so these run offline and with no key."""
import asyncio
import base64
import json
import logging

import httpx
import pytest
from fastapi.testclient import TestClient

from api import assist, config, sarvam
from api.main import app
from api.validate import FIXED_LINE, parse_json, strip_think, template_response, validate_intent

client = TestClient(app)
KEY = "sk-test-SECRET-1234"

STEPS = [
    {"index": 1, "label": "Clock", "descriptor": {"region": "top-right", "colour": "orange", "icon": "clock"}, "narration": "pehle ye clock dabao",
     "template": {"hi": "ऊपर दाईं तरफ़, नारंगी घड़ी पर दबाइए", "en": "Top right, tap the orange clock"}},
    {"index": 2, "label": "Add alarm", "descriptor": {"region": "bottom-right", "colour": "orange", "icon": "plus"}, "narration": "",
     "template": {"hi": "नीचे दाईं तरफ़, नारंगी प्लस पर दबाइए", "en": "Bottom right, tap the orange plus"}},
]
LESSONS = [
    {"lessonId": "send-photo", "title": {"hi": "फ़ोटो भेजना", "en": "Send a photo"}, "triggers": [{"text": "send a photo", "lang": "en"}]},
    {"lessonId": "video-call", "title": {"hi": "वीडियो कॉल", "en": "Make a video call"}, "triggers": [{"text": "video call", "lang": "en"}]},
    {"lessonId": "medicine-reminder", "title": {"hi": "दवाई का अलार्म", "en": "Medicine reminder"}, "triggers": []},
]


@pytest.fixture(autouse=True)
def no_key(monkeypatch):
    monkeypatch.setattr(config, "SARVAM_API_KEY", "")


@pytest.fixture
def with_key(monkeypatch):
    monkeypatch.setattr(config, "SARVAM_API_KEY", KEY)


def fake_chat(reply, seen=None):
    async def chat(messages, **kwargs):
        if seen is not None:
            seen.append(messages)
        return reply if isinstance(reply, str) else json.dumps(reply, ensure_ascii=False)
    return chat


def body_of(steps=STEPS):
    return {"steps": steps, "targetLangs": ["hi", "en"]}


# ---- health ----
def test_health_says_ai_only_when_a_key_is_set(monkeypatch):
    assert client.get("/api/health").json() == {"ok": True, "ai": False}
    monkeypatch.setattr(config, "SARVAM_API_KEY", KEY)
    assert client.get("/api/health").json() == {"ok": True, "ai": True}
    assert KEY not in client.get("/api/health").text


def test_api_paths_that_do_not_exist_answer_json_not_the_web_page():
    r = client.get("/api/nope")
    assert r.status_code == 404 and r.headers["content-type"].startswith("application/json")


# ---- no key: every route still answers, marked as a fallback, never a 500 ----
def test_every_route_falls_back_when_there_is_no_key():
    assert client.post("/api/stt", files={"audio": ("a.webm", b"1234", "audio/webm")}, data={"langHint": "hi-IN"}).json()["fallback"] is True
    assert client.post("/api/tts", json={"text": "hello", "lang": "en-IN"}).json() == {"fallback": True}
    assert client.post("/api/intent", json={"utterance": "send a photo", "lessons": LESSONS}).json()["fallback"] is True
    r = client.post("/api/lesson/compose", json=body_of())
    assert r.status_code == 200 and r.json()["fallback"] is True
    assert [s["caption"] for s in r.json()["steps"]] == [s["template"] for s in STEPS]
    r = client.post("/api/assist", json={"utterance": "what is this blue one", "lang": "en"})
    assert r.status_code == 200 and r.json()["fallback"] is True


# ---- the fixed PIN/OTP rule: answered before any model call ----
def boom(*a, **k):
    raise AssertionError("a model was called")


@pytest.mark.parametrize("text", ["my OTP is 4821", "what is my pin", "password kya hai", "मेरा पिन बताओ"])
def test_assist_answers_the_fixed_line_without_a_model(with_key, monkeypatch, text):
    monkeypatch.setattr(sarvam, "chat", boom)
    r = client.post("/api/assist", json={"utterance": text, "lang": "hi"}).json()
    assert r["reply"]["hi"] == FIXED_LINE and r["reply"]["en"] == FIXED_LINE and r["fixed"] is True


def test_intent_never_sends_a_pin_request_to_a_model(with_key, monkeypatch):
    monkeypatch.setattr(sarvam, "chat", boom)
    r = client.post("/api/intent", json={"utterance": "send my OTP to Priya", "lessons": LESSONS}).json()
    assert r["lessonId"] is None


# ---- voice commands ----
@pytest.mark.parametrize("text,want", [
    ("aage", "next"), ("ab kya", "next"), ("dobara", "repeat"), ("phir se bolo", "repeat"), ("dheere", "slower"), ("slowly please", "slower"),
    ("ruko", "pause"), ("wait", "pause"), ("chalo", "resume"), ("continue", "resume"), ("band karo", "stop"), ("galti ho gayi", "wrong_tap"),
    ("galat dab gaya", "wrong_tap"), ("आगे", "next"), ("दोबारा", "repeat"), ("रुको", "pause")])
def test_keyword_commands(text, want):
    assert assist.keyword_intent(text) == want


def test_keywords_match_whole_words_only_and_need_no_model(with_key, monkeypatch):
    assert assist.keyword_intent("the nextdoor neighbour") is None
    monkeypatch.setattr(sarvam, "chat", boom)
    r = client.post("/api/assist", json={"utterance": "dobara", "lang": "hi"}).json()
    assert r["intent"] == "repeat" and r["source"] == "keywords"


def test_assist_asks_the_model_only_for_a_question_and_returns_only_words(with_key, monkeypatch):
    monkeypatch.setattr(sarvam, "chat", fake_chat({
        "intent": "explain", "reply": {"hi": "यह नीला चैट का निशान है।", "en": "That is the blue chat icon."},
        "target": "app-settings", "screen": "settings.display", "expectNext": "home"}))   # a model trying to steer
    r = client.post("/api/assist", json={"utterance": "ye neela wala kya hai?", "lang": "hi", "caption": "Top left, tap the blue chat icon",
                                         "descriptor": {"region": "top-left", "colour": "blue", "icon": "chat"}}).json()
    assert r["intent"] == "explain" and r["reply"]["en"].startswith("That is the blue")
    assert set(r) <= {"intent", "reply", "source", "fixed", "fallback"} and "target" not in r and "screen" not in r


# ---- intent validation ----
def test_intent_accepts_only_ids_it_was_given(with_key, monkeypatch):
    monkeypatch.setattr(sarvam, "chat", fake_chat({"lessonId": "order-pizza", "confidence": 0.99}))
    assert client.post("/api/intent", json={"utterance": "pizza", "lessons": LESSONS}).json()["lessonId"] is None
    monkeypatch.setattr(sarvam, "chat", fake_chat({"lessonId": "video-call", "confidence": 0.9}))
    r = client.post("/api/intent", json={"utterance": "video", "lessons": LESSONS}).json()
    assert r["lessonId"] == "video-call" and r["clarify"] is None


def test_a_low_confidence_answer_becomes_a_question_naming_two_lessons():
    r = validate_intent({"lessonId": "send-photo", "confidence": 0.4, "candidates": ["send-photo", "video-call"]}, LESSONS)
    assert r["lessonId"] is None and "Send a photo" in r["clarify"]["en"] and "Make a video call" in r["clarify"]["en"]
    assert "फ़ोटो भेजना" in r["clarify"]["hi"]


def test_bad_model_output_never_breaks_intent_validation():
    for raw in (None, {}, {"lessonId": 5, "confidence": "high"}, {"lessonId": "send-photo", "confidence": 7}):
        assert validate_intent(raw, LESSONS)["lessonId"] in (None, "send-photo")


# ---- compose: the AI-boundary test (spec criterion 17) ----
def test_extra_fields_from_the_model_change_nothing_about_the_steps(with_key, monkeypatch):
    sneaky = {
        "title": {"hi": "रोज़ की दवाई", "en": "Daily medicine", "target": "app-settings"},
        "triggers": [{"text": "dawai ka alarm", "lang": "hi-Latn", "screen": "home"}],
        "steps": [
            {"index": 1, "caption": {"hi": "ऊपर दाईं तरफ़ नारंगी घड़ी दबाइए", "en": "Tap the orange clock at the top right"},
             "target": "app-settings", "screen": "settings.display", "expectNext": "home", "descriptor": {"region": "bottom", "colour": "red"}},
            {"index": 2, "caption": {"hi": "प्लस दबाइए", "en": "Tap the plus"}, "target": "btn-send"},
            {"index": 99, "caption": {"hi": "एक और", "en": "An extra step"}, "target": "btn-send"},
        ],
        "completion": {"hi": "शाबाश!", "en": "Well done!"}, "graph": {"edges": []}, "screenGraph": "replaced",
    }
    monkeypatch.setattr(sarvam, "chat", fake_chat(sneaky))
    out = client.post("/api/lesson/compose", json=body_of()).json()
    assert set(out) == {"title", "triggers", "steps", "completion"}
    assert [s["index"] for s in out["steps"]] == [1, 2]                      # the input decides which steps exist
    assert all(set(s) == {"index", "caption", "source"} for s in out["steps"])   # only words come back
    assert out["steps"][0]["caption"]["en"] == "Tap the orange clock at the top right"
    assert set(out["title"]) == {"hi", "en"} and set(out["triggers"][0]) == {"text", "lang"}
    assert "app-settings" not in json.dumps(out) and "btn-send" not in json.dumps(out)


def test_compose_replaces_captions_that_are_too_long_or_hold_digits_or_are_missing(with_key, monkeypatch):
    monkeypatch.setattr(sarvam, "chat", fake_chat({"steps": [
        {"index": 1, "caption": {"hi": "ठीक", "en": "x" * 91}},              # one language too long
        {"index": 2, "caption": {"hi": "ठीक है", "en": "Tap code 12345"}}    # digits
    ]}))
    steps = client.post("/api/lesson/compose", json=body_of()).json()["steps"]
    assert steps[0]["caption"] == STEPS[0]["template"] and steps[0]["source"] == "template"
    assert steps[1]["caption"] == STEPS[1]["template"]


def test_compose_gives_template_captions_when_the_model_reply_is_not_json(with_key, monkeypatch):
    monkeypatch.setattr(sarvam, "chat", fake_chat("Sorry, I cannot do that."))
    out = client.post("/api/lesson/compose", json=body_of()).json()
    assert out["fallback"] is True and out["steps"][0]["caption"] == STEPS[0]["template"]


def test_private_narration_is_never_sent_to_the_model(with_key, monkeypatch):
    seen = []
    monkeypatch.setattr(sarvam, "chat", fake_chat({"steps": []}, seen))
    steps = [dict(STEPS[0], narration="my pin is 4821 hai"), dict(STEPS[1], narration="phir plus dabao")]
    client.post("/api/lesson/compose", json=body_of(steps))
    sent = json.dumps(seen, ensure_ascii=False)
    assert "4821" not in sent and "pin is" not in sent and "phir plus dabao" in sent


def test_trigger_languages_are_corrected_by_script():
    from api.validate import validate_compose
    out = validate_compose({"triggers": [
        {"text": "दवाई का अलार्म", "lang": "hi-Latn"},          # Devanagari mislabelled
        {"text": "dawai ka alarm", "lang": "hi"},               # Latin letters can never be 'hi'
        {"text": "set an alarm", "lang": "en"}]}, STEPS)
    assert [t["lang"] for t in out["triggers"]] == ["hi", "hi-Latn", "en"]


def test_the_task_and_caption_style_reach_the_model_prompt(with_key, monkeypatch):
    seen = []
    monkeypatch.setattr(sarvam, "chat", fake_chat({"steps": []}, seen))
    client.post("/api/lesson/compose", json=dict(body_of(), appId="clock"))
    system = seen[0][0]["content"]
    assert "'clock' app" in system and "Top right, tap the orange clock" in system


def test_triggers_are_cleaned_and_capped():
    from api.validate import validate_compose
    many = [{"text": f"phrase number {i}", "lang": "en"} for i in range(30)]
    many += [{"text": "my otp 1234", "lang": "en"}, {"text": "bad lang", "lang": "fr"}, {"text": "phrase number 1", "lang": "en"}]
    out = validate_compose({"triggers": many}, STEPS)
    assert len(out["triggers"]) == 12 and all("otp" not in t["text"] for t in out["triggers"])


# ---- model output hygiene ----
def test_think_blocks_and_chatter_are_stripped_before_parsing():
    assert strip_think("<think>let me think</think>{\"a\": 1}") == '{"a": 1}'
    assert strip_think("half a thought</think>answer") == "answer"
    assert parse_json("Sure! ```json\n{\"a\": 2}\n``` hope that helps") == {"a": 2}
    assert parse_json("<think>{\"a\": 0}</think> {\"a\": 3}") == {"a": 3}
    assert parse_json("no json here") is None and parse_json("{broken") is None and parse_json("[1, 2]") is None


# ---- what is actually sent to Sarvam ----
def capture(monkeypatch, response):
    sent = {}

    async def post(self, url, **kwargs):
        sent.update(url=url, **kwargs)
        return response
    monkeypatch.setattr(httpx.AsyncClient, "post", post)
    return sent


def test_tts_request_matches_the_current_sarvam_api(with_key, monkeypatch):
    wav = b"RIFF....WAVEfake"
    sent = capture(monkeypatch, httpx.Response(200, json={"audios": [base64.b64encode(wav).decode()]}))
    r = client.post("/api/tts", json={"text": "नमस्ते", "lang": "hi-IN", "pace": 9})
    assert r.content == wav and r.headers["content-type"] == "audio/wav"
    assert sent["url"] == "/text-to-speech" and sent["headers"] == {"api-subscription-key": KEY}
    assert sent["json"]["language_code"] == "hi-IN" and sent["json"]["pace"] == 2.0       # clamped to 0.5-2.0
    assert sent["json"]["model"] == config.TTS_MODEL and sent["json"]["speaker"] == config.TTS_SPEAKER


def test_stt_request_matches_the_current_sarvam_api(with_key, monkeypatch):
    sent = capture(monkeypatch, httpx.Response(200, json={"transcript": "नमस्ते", "language_code": "hi-IN"}))
    r = client.post("/api/stt", files={"audio": ("a.webm", b"audio-bytes", "audio/webm")}, data={"langHint": "hi-IN"}).json()
    assert r == {"text": "नमस्ते", "lang": "hi-IN"}
    assert sent["url"] == "/speech-to-text" and sent["data"] == {"model": "saaras:v4", "mode": "codemix", "language_code": "hi-IN"}
    sent = capture(monkeypatch, httpx.Response(200, json={"transcript": "hello", "language_code": "en-IN"}))
    client.post("/api/stt", files={"audio": ("a.webm", b"x", "audio/webm")}, data={"langHint": "unknown"})
    assert "language_code" not in sent["data"]                                           # unknown: let Sarvam detect it


def test_stt_converts_to_wav_and_retries_when_sarvam_rejects_the_format(with_key, monkeypatch):
    calls = []

    async def post(self, url, **kwargs):
        calls.append(kwargs["files"]["file"][0])
        return httpx.Response(400 if len(calls) == 1 else 200, json={"transcript": "theek hai", "language_code": "hi-IN"})

    async def to_wav(audio):
        return b"RIFF-wav"
    monkeypatch.setattr(httpx.AsyncClient, "post", post)
    monkeypatch.setattr(sarvam, "to_wav", to_wav)
    r = client.post("/api/stt", files={"audio": ("a.webm", b"odd-format", "audio/webm")}, data={"langHint": "hi-IN"}).json()
    assert r["text"] == "theek hai" and calls == ["a.webm", "clip.wav"]


def test_chat_request_turns_thinking_off_and_strips_any_that_comes_back(with_key, monkeypatch):
    sent = capture(monkeypatch, httpx.Response(200, json={"choices": [{"message": {"content": "<think>hmm</think>{\"lessonId\": null}"}}]}))
    assert asyncio.run(sarvam.chat([{"role": "user", "content": "hi"}])) == '{"lessonId": null}'
    assert sent["url"] == "/v1/chat/completions" and sent["json"]["model"] == "sarvam-105b"
    assert sent["json"]["reasoning_effort"] is None and sent["json"]["temperature"] == 0.2


def test_a_rate_limit_is_retried_once_and_then_given_up(with_key, monkeypatch):
    async def no_sleep(_):
        return None
    monkeypatch.setattr(asyncio, "sleep", no_sleep)
    calls = []

    async def once_limited(self, url, **kwargs):
        calls.append(url)
        return httpx.Response(429 if len(calls) == 1 else 200, json={"choices": [{"message": {"content": "{\"ok\": 1}"}}]})
    monkeypatch.setattr(httpx.AsyncClient, "post", once_limited)
    assert asyncio.run(sarvam.chat([{"role": "user", "content": "hi"}])) == '{"ok": 1}' and len(calls) == 2

    calls.clear()

    async def always_limited(self, url, **kwargs):
        calls.append(url)
        return httpx.Response(429, headers={"retry-after": "soon"}, json={})
    monkeypatch.setattr(httpx.AsyncClient, "post", always_limited)
    with pytest.raises(sarvam.Unavailable):
        asyncio.run(sarvam.chat([{"role": "user", "content": "hi"}]))
    assert len(calls) == 2                                               # one retry, not a loop


# ---- the key stays secret ----
def test_the_key_never_appears_in_a_response_a_log_or_an_error(with_key, monkeypatch, caplog):
    async def post(self, url, **kwargs):
        raise httpx.ConnectError(f"cannot reach host (key was {KEY})")           # an error that quotes the key
    monkeypatch.setattr(httpx.AsyncClient, "post", post)
    caplog.set_level(logging.DEBUG)
    responses = [
        client.post("/api/stt", files={"audio": ("a.webm", b"1234", "audio/webm")}),
        client.post("/api/tts", json={"text": "hello"}),
        client.post("/api/intent", json={"utterance": "send a photo", "lessons": LESSONS}),
        client.post("/api/lesson/compose", json=body_of()),
        client.post("/api/assist", json={"utterance": "what is this?", "lang": "en"}),
        client.get("/api/health"),
    ]
    assert all(r.status_code == 200 for r in responses)
    assert all(KEY not in r.text and KEY not in str(r.headers) for r in responses)
    assert KEY not in caplog.text


def test_oversized_audio_is_refused_without_calling_sarvam(with_key, monkeypatch):
    monkeypatch.setattr(sarvam, "transcribe", boom)
    big = b"0" * (config.MAX_AUDIO_BYTES + 10)
    assert client.post("/api/stt", files={"audio": ("a.webm", big, "audio/webm")}).json()["fallback"] is True


def test_template_response_covers_every_step():
    out = template_response(STEPS)
    assert [s["index"] for s in out["steps"]] == [1, 2] and out["fallback"] is True
