"""Voice commands while a lesson is running. The keyword table is checked first: a clear command needs no model and no
network, and it works with no key. The model is only asked when the words are not a command (for example a question)."""
import re

INTENTS = ("next", "repeat", "slower", "explain", "pause", "resume", "stop", "wrong_tap", "other")

PHRASES = {
    "next": ["aage", "next", "ab kya", "आगे", "अब क्या"],
    "repeat": ["dobara", "phir se bolo", "repeat", "दोबारा", "फिर से बोलो"],
    "slower": ["dheere", "slowly", "धीरे"],
    "pause": ["ruko", "wait", "रुको"],
    "resume": ["chalo", "continue", "चलो"],
    "stop": ["band karo", "stop", "बंद करो"],
    "wrong_tap": ["galti ho gayi", "galat dab gaya", "गलती हो गई", "गलत दब गया"],
}
# longer phrases first, so "phir se bolo" is not read as something shorter
_TABLE = sorted(((p, intent) for intent, ps in PHRASES.items() for p in ps), key=lambda x: -len(x[0]))

REPLIES = {
    "next": {"hi": "ठीक है, फिर से बताता हूँ।", "en": "Sure, here it is again."},
    "repeat": {"hi": "ज़रूर, फिर से सुनिए।", "en": "Of course, listen again."},
    "slower": {"hi": "ठीक है, अब धीरे बोलूँगा।", "en": "Okay, I will go slower."},
    "pause": {"hi": "मैं रुकता हूँ। तैयार हों तो “चलो” कहिए।", "en": "I will wait. Say “continue” when you are ready."},
    "resume": {"hi": "चलिए, आगे बढ़ते हैं।", "en": "Let us carry on."},
    "stop": {"hi": "ठीक है, यहीं रोकते हैं।", "en": "Okay, we will stop here."},
    "wrong_tap": {"hi": "कोई बात नहीं, मैं दिखाता हूँ।", "en": "No problem, let me show you."},
}


def keyword_intent(utterance: str):
    """The command in the words, or None. Whole words only, so 'next' does not match 'nextdoor'."""
    text = (utterance or "").lower()
    for phrase, intent in _TABLE:
        if re.search(rf"(?<!\w){re.escape(phrase)}(?!\w)", text):
            return intent
    return None
