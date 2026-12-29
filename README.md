# CutCraft Studio

Free, simple, **3-step AI Video Maker** with real neural English voiceovers, real HD documentary photography, real royalty-free background music, color grading, centered captions, smooth fade transitions, and **real H.264/AAC `.mp4` rendering via `ffmpeg`** — works on Android (Termux) and desktop with **$0 required API keys**.

## Features
- **1. Create:** Pick **Reel / Short (`9:16`)**, **YouTube (`16:9`)**, or **Documentary (`16:9`)**, enter your topic (or paste your own script), preview natural English neural voices (`edge-tts`), pick a music vibe, and build in 1 tap.
- **2. Preview & Edit:** Plays scenes with smooth Ken Burns zoom/pan, real neural narration, **auto-ducked royalty-free music** (`incompetech.com` — 1,443 tracks), color grade presets, and a 1-tap **Swap Visual** gallery (`Wikipedia HD` + `Wikimedia Commons` + optional `Pexels`).
- **3. Export MP4:** Renders a downloadable `.mp4` video + `.srt` captions + YouTube music credit.

## Run on Android (Free via Termux)
1. Install **Termux** from **F-Droid**.
2. Clone this repo:
   ```bash
   pkg install -y git
   git clone https://github.com/pranavyelkar42-ai/cutcraft-studio.git ~/cutcraft-app
   cd ~/cutcraft-app
   bash run_android_termux.sh
   ```
3. Open **Chrome** on your phone at `http://127.0.0.1:5055` and tap **⋮ → Add to Home screen**.

## Run on PC / Mac / Linux
```bash
pip install -r requirements.txt
python3 server.py
# Open http://127.0.0.1:5055 (requires ffmpeg installed)
```

## Optional Free API Keys (`⚙ Free Keys` inside the app)
- **Pexels API Key** (free at `pexels.com/api`) — adds 4K vertical/HD stock MP4 videos.
- **Google Gemini API Key** (free tier at `aistudio.google.com`) — unlimited custom AI scripts.
