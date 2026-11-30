# ShowHow
Submission for the Wisprflow x Scaler Hackathon

**Showhow** teaches an older relative to use a phone by pointing at the next tap, by voice, in Hindi or English. It never taps for them.

This is the **practice-mode simulator** of an accessibility-service product: a safe copy of a phone (two invented apps, Connect and Clock) where nothing real moves. The same guidance engine would read a real phone's accessibility tree in the full product.

**Live demo:** https://showhow-638554012934.asia-south1.run.app

## Run it

```
docker compose up --build
```

Open http://localhost:8080 in Chrome on a laptop. No setup and no key are needed. Typed requests work everywhere, including offline. Voice needs Chrome and the network.

## Sarvam key (optional)

Some features use [Sarvam AI](https://www.sarvam.ai/) and need a key. Without one the app still works, and the status chip says **"AI: off (Sarvam key not set)"**. What changes:

| With `SARVAM_API_KEY` | Without it |
|---|---|
| Sarvam voice for the guide | The browser's built-in voice |
| Sarvam speech recognition for requests | The browser's recogniser, or typing |
| AI-written captions, titles and phrases in Teach mode | Plain template captions ("key not set" is shown) |
| AI matching of loosely worded requests | The built-in offline matcher |

Lessons, Teach mode, typed requests, voice commands and the accessibility panel all work either way. To add a key, copy `.env.example` to `.env` and fill in `SARVAM_API_KEY`. The key stays on the server and never reaches the browser.

## Tests

```
node --test "tests/*.test.mjs"   # browser logic
python3 -m pytest tests   # API
```
