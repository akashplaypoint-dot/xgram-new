# Xgram Animated Emoji — owner guide

Owner supplies own animated emoji files later; system is ready.

## Add packs in admin config.json
```json
"emojiPacks": [
  {"id": "mine", "name": "My Pack", "items": [
    {"id": "fire", "name": "Fire", "url": "https://example.com/fire.webp", "fallback": "🔥"},
    {"id": "wave", "name": "Wave", "url": "https://example.com/wave.gif", "fallback": "👋"},
    {"id": "heart", "name": "Heart", "url": "https://example.com/heart.tgs", "fallback": "❤️"},
    {"id": "star", "name": "Star", "url": "https://example.com/star.json", "fallback": "⭐"}
  ]}
]
```
- Formats: animated `.webp`, `.gif`, Telegram `.tgs`, Lottie `.json`.
- Host files anywhere public HTTPS (max 5 MB each in app).
- `id` must stay same after publishing: comments store `[xemoji:pack/item]`
  and resolve the URL from current config. Changing id breaks old comments
  (they show the fallback emoji instead).
- Legacy flat `"emoji": ["🔥", "https://.../x.gif"]` still works.

## Where it shows
- Reels/Feed comment picker (😀 Animated Emoji button), animated preview.
- Posted comments render animated strip under the text.
- Chat picker not included yet; Telegram chat emoji panel is separate work.
- GIF/WebP animation needs Android 9+ (API 28); older phones show first
  frame. TGS/Lottie animate on all supported versions via RLottie.
