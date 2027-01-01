# CutCraft Studio

Free, simple, **3-step AI Video Studio** for **Android** and **Desktop** — built with real HD documentary visuals, real royalty-free music (`incompetech.com` — 1,443 tracks), smooth Ken Burns motion, color grading, fade transitions, centered captions, and real H.264/AAC `.mp4` export for **$0**.

## Option 1 — Native Android App APK (Phase 2 · Recommended!)
No laptop, no Termux, no zip, no Play Store fee:
1. Open **[Releases → Latest](https://github.com/pranavyelkar42-ai/cutcraft-studio/releases/latest)**.
2. Tap **`CutCraftStudio-v2.0.0.apk`** to download directly onto your Android phone.
3. Tap the downloaded APK, allow *"Install unknown apps"* if asked, and open **CutCraft Studio**!

### What's inside Phase 2 (`android/` — Kotlin + Jetpack Compose + Media3)
- **1. Create:** Pick **Reel / Short (`9:16`)**, **YouTube (`16:9`)**, or **Documentary (`16:9`)**, enter a topic (or paste a script), choose a music vibe, and build in 1 tap.
- **2. Preview:** Live Ken Burns animation preview with **5 Color Grade presets**, real royalty-free MP3 playback, **`Swap Photo`** gallery (`Wikipedia HD` + `Wikimedia Commons` + optional `Pexels`), per-scene **Mic Voiceover recorder**, and **AI Video Prompt** generator (with best `$0` model tips like Google Flow / Dreamina / Wan 2.2).
- **3. Export:** Hardware-accelerated on-device H.264 `.mp4` rendering with fade transitions, vignette, centered captions, and **Google Media3 Transformer** audio muxing — saved straight to **Gallery (`Movies/CutCraft/`)** with 1-tap Share to Instagram/YouTube & `.srt` captions!

## Option 2 — Termux Web Server on Android (Phase 1 · Adds Neural `edge-tts` MP3 Voiceovers)
```bash
pkg install -y git
git clone https://github.com/pranavyelkar42-ai/cutcraft-studio.git ~/cutcraft-app
cd ~/cutcraft-app
bash run_android_termux.sh
```
Open Chrome at `http://127.0.0.1:5055` → **⋮ → Add to Home screen**.

## Option 3 — PC / Mac / Linux
```bash
pip install -r requirements.txt
python3 server.py
# Requires ffmpeg installed; open http://127.0.0.1:5055
```

## Optional Free API Keys (`Free Keys` button inside the app)
- **Pexels API Key** (`pexels.com/api`) — adds 4K vertical/landscape stock media.
- **Google Gemini API Key** (`aistudio.google.com`) — unlimited custom AI scripts.
