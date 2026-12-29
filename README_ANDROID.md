# CutCraft Studio — Run on Your Android Phone for $0

You don't need to know coding, pay for servers, or pay for the Play Store.

## Option A: Run directly on your Android phone (Free via Termux)
1. Install **Termux** from **F-Droid** (free, open-source).
2. Copy the `cutcraft-app` folder to your phone (or clone it from GitHub if we push it).
3. Inside Termux, run:
   ```bash
   cd ~/cutcraft-app
   bash run_android_termux.sh
   ```
4. Open **Chrome** on your Android phone and go to:
   **`http://127.0.0.1:5055`**
5. Tap **⋮ → Add to Home screen** so it behaves like a normal app!

Everything runs **100% on your phone** with **zero subscription**:
- Real natural neural English voiceovers (`edge-tts`)
- Real HD documentary photography (`Wikipedia HD` / `thumb.wikimedia.org`) + optional free Pexels 4K clips
- Real royalty-free cinematic MP3 music (`incompetech.com` — 1,443 tracks)
- Real `ffmpeg` H.264/AAC `.mp4` rendering with smooth Ken Burns zoom/pan, cross-fade dips, color grading, centered captions, and mixed ducked music!

## Option B: Optional Free API Keys (Tap `⚙ Free Keys` inside the app)
- **Pexels API Key** (free at `pexels.com/api`) → adds 4K vertical/landscape stock MP4 videos.
- **Google Gemini API Key** (free tier at `aistudio.google.com`) → writes unlimited custom scripts for any topic/length.

## Option C: Phase 2 Native Android APK
See `../cutcraft-studio/PHASE2_ANDROID_ARCHITECTURE.md` for the Kotlin + Android Media3 Transformer APK blueprint compiled automatically for $0 via GitHub Actions.
