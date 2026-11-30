"""The words we ask the model for. The model writes language; it never chooses where to point (spec rule 2)."""
import json

JSON_ONLY = "Answer with JSON only: no explanation, no code fences."


def intent(utterance: str, lessons: list[dict]) -> list[dict]:
    brief = [{"lessonId": l["lessonId"], "title": l.get("title"), "phrases": [t.get("text") for t in l.get("triggers", [])][:12]} for l in lessons]
    return [
        {"role": "system", "content": (
            "You decide whether a person is asking for ONE of the phone lessons you are given. They may speak Hindi, English, "
            "or Hindi written in English letters, and may phrase things loosely.\n"
            "Choose a lesson when what the person wants to do is what that lesson teaches, even if they use different words "
            "(tablets, pills, medicine, dawai, goli all mean medicine; photo, picture, pic, tasveer mean photo; alarm and "
            "reminder mean the same). Answer null only when the request is about something none of the lessons teach, such as "
            "ordering food, weather, news, music, a joke, a general question, or a different phone task.\n"
            "Choose: 'send my daughter a picture' -> the photo lesson. 'mujhe Priya se video pe baat karni hai' -> the video call "
            "lesson. 'alarm for my tablets' -> the medicine lesson. 'dawai ka time yaad dilao' -> the medicine lesson.\n"
            "Null: 'order pizza'. 'what is the weather'. 'play some music'. 'book a taxi'. 'tell me a joke'.\n"
            "First state in a few words what the person wants to do, then decide. " + JSON_ONLY +
            ' Shape: {"task": "<what they want, in about 5 words>", "lessonId": "<one of the given ids, or null>", '
            '"confidence": <0 to 1>, "candidates": ["<best id>", "<second best id>"]}')},
        {"role": "user", "content": json.dumps({"request": utterance, "lessons": brief}, ensure_ascii=False)},
    ]


def compose(steps: list[dict], app: str = "") -> list[dict]:
    brief = [{"index": s["index"], "element": s.get("label") or "", "where_and_colour": s["descriptor"], "what_they_said": s.get("narration", "")} for s in steps]
    return [
        {"role": "system", "content": (
            "A family member recorded how to do ONE task on a practice phone, to teach an older relative. Write the lesson text.\n"
            "STEPS: for each step write one calm instruction in English and one in Hindi (Devanagari), 90 characters or fewer. "
            "It must be an instruction, not a description: start with where the thing is, then say tap and what it is. "
            "Example English: 'Top right, tap the orange clock'. Example Hindi: 'ऊपर दाईं तरफ़, नारंगी घड़ी पर दबाइए'. "
            "If 'element' is a visible name such as '8:00 AM' or 'Dawai', put it in quotes. Position and colour come ONLY from "
            "'where_and_colour': never mention a button, screen or colour that is not in it. Ignore false starts and filler in "
            "'what_they_said'. Never write a number of four or more digits.\n"
            "TITLE: name the task a person wants done (like 'Set a daily alarm'), not the app, in Hindi and English.\n"
            "TRIGGERS: write 10 different things an older person might say to ask for this task, at least 3 of each kind: "
            "lang 'hi' = Devanagari script, lang 'hi-Latn' = Hindi written in English letters (like 'dawai ka alarm lagana hai'), "
            "lang 'en' = English. Use everyday words, not the app's name.\n"
            "COMPLETION: one short warm line, like 'You did this yourself!', in Hindi and English.\n"
            + (f"The task happens in the '{app}' app. " if app else "") + JSON_ONLY +
            ' Shape: {"title": {"hi": "", "en": ""}, "triggers": [{"text": "", "lang": "hi"}], '
            '"steps": [{"index": 1, "caption": {"hi": "", "en": ""}}], "completion": {"hi": "", "en": ""}}')},
        {"role": "user", "content": json.dumps({"steps": brief}, ensure_ascii=False)},
    ]


def assist(utterance: str, caption: str, descriptor: dict, lang: str) -> list[dict]:
    return [
        {"role": "system", "content": (
            "You help an older person who is following a step on a phone. Decide what they want. " + JSON_ONLY +
            ' Shape: {"intent": "next|repeat|slower|explain|pause|resume|stop|wrong_tap|other", "reply": {"hi": "", "en": ""}}. '
            "For 'explain' (they ask what something is), answer in one short, calm sentence using ONLY the step text and the "
            "where_and_colour data; never invent anything else. For other intents the reply may be empty.")},
        {"role": "user", "content": json.dumps({"they_said": utterance, "language": lang, "step_text": caption, "where_and_colour": descriptor}, ensure_ascii=False)},
    ]
