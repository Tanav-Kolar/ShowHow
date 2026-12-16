# What Showhow Sends (Sanitization Examples)

Before any screen information or user question leaves the device, Showhow's on-device sanitizer (`Sanitizer.kt` + `AppLists.kt`) strips sensitive data. These examples show what is kept, masked, dropped, or blocked completely.

> Users and family members can still inspect live in-memory payloads from the **Showhow app → Home / Activity / Settings → What Showhow sends**.

---

## 1. Normal System Screens (e.g. Android Settings)

Non-personal system controls are kept with short, numbered labels:

```json
{
  "app": "com.android.settings",
  "elements": [
    { "n": 1, "role": "switch", "label": "Dark theme" },
    { "n": 2, "role": "other", "label": "Display" }
  ],
  "truncated": false
}
```

Invisible elements are dropped, and raw Android class names (`android.widget.Switch`) are mapped to generic roles (`switch`, `button`, `slider`, `list_item`, `input`, `other`).

---

## 2. Personal-Content Apps (e.g. WhatsApp, Contacts, Dialer, Gallery, Email)

In packages listed in `AppLists.PERSONAL_CONTENT_PACKAGES` (such as `com.whatsapp`), fixed app controls remain readable while scrollable list items (chat names, contact names, messages) are replaced with opaque `<ITEM_k>` tokens:

| Raw UI Element | What Showhow Sends |
| --- | --- |
| Search button (`desc: "Search"`) | `{ "n": 1, "role": "button", "label": "Search" }` |
| Chat row `"Ramesh Kumar"` inside `RecyclerView` | `{ "n": 2, "role": "list_item", "label": "<ITEM_1>" }` |
| Chat row `"Sunita Devi"` inside `RecyclerView` | `{ "n": 3, "role": "list_item", "label": "<ITEM_2>" }` |
| Floating action button (`desc: "New chat"`) | `{ "n": 4, "role": "button", "label": "New chat" }` |

`PlannerSource` and the server prompt explicitly forbid pointing at `<ITEM_k>` placeholders—Showhow guides the user to `Search` or asks them to tap the contact themselves.

---

## 3. Inline PII & Password Masking

Even outside personal-content lists, `Sanitizer` masks identifiers and drops password fields:

| Raw Element Text | Sent Label / Outcome |
| --- | --- |
| `"Email priya.sharma@example.com"` | `"Email <EMAIL>"` |
| `"Pay priya@okhdfcbank"` | `"Pay <EMAIL>"` |
| `"Call +91 98123 45678"` | `"Call <NUMBER>"` |
| `"Open https://secret.example.com/reset"` | `"Open <URL>"` |
| Text longer than 40 characters | `"<TEXT_n>"` |
| Any node with `password = true` (or clickable wrapper around one) | **Dropped** (never included) |

---

## 4. Blocked Apps & Sensitive Screens (Zero Bytes Sent)

For packages in `AppLists.BLOCKED_PACKAGES` (UPI apps, banking apps, password managers, authenticators, package installers) and sensitive screens in `AppLists.BLOCKED_SCREENS` (such as the DigiLocker document viewer), the sanitizer stops immediately and **sends zero bytes to any model**:

```json
{
  "blocked": true,
  "reason": "blocked_package"
}
```

When a blocked app or screen is active, Showhow also automatically pauses its live-call microphone (`CallMicLoop`).
