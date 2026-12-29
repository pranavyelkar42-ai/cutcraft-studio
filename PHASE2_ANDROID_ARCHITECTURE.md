# CutCraft Director — Phase 2 Android APK Architecture ($0 Stack)

This document maps how **Phase 1** (the mobile PWA + `cutcraft-phase2-timeline.json` export) upgrades directly into **Phase 2**: a real, installable **Android APK** that trims, stitches, animates, color grades, mixes audio, burns kinetic captions, and exports **1080p MP4** right on your phone with **zero server fees**.

## 1. Zero-Cost Architecture Overview

```
[Phase 1 PWA / Director Brain]
   ├── Script Lab (Gemini API free tier / offline structured generator)
   ├── 5-Layer Edit Brain (Hook density, holds, J/L cuts, BPM cut math)
   ├── Natural Voice Studio (Google AI Studio TTS / Chirp 3 HD / Mic)
   ├── AI Video Prompt Router (Google Flow / Dreamina / Wan 2.2 / Still fallback)
   └── Export → cutcraft-phase2-timeline.json
                      │
                      ▼
[Phase 2 Android Native App (Kotlin + Jetpack Compose + Media3 Transformer)]
   ├── Free Media Fetcher (Pexels / Pixabay APIs using user's free key)
   ├── Audio Engine (Voiceover track + auto-ducked music -22 dB / -11 dB + SFX)
   ├── Video Compositor (Android Media3 Transformer — hardware accelerated, no FFmpeg bloat!)
   │     ├── Frame-accurate clip trimming & speed ramps (ease-in / ease-out)
   │     ├── Ken Burns zoom/pan for AI stills (infinite free B-roll fallback)
   │     ├── Color grading matrix (from Phase 1 LUT slider recipe)
   │     └── Burned-in kinetic captions (from Phase 1 .SRT / word timings)
   └── GitHub Actions CI → Automatically builds signed release .apk for $0
```

## 2. Why Android Media3 Transformer instead of FFmpeg?
- Built directly into Android (hardware-accelerated H.264/H.265 encoding)
- Much smaller APK size (~12–20 MB vs. 80–120 MB with bundled FFmpeg binaries)
- Faster battery-friendly renders on student/mid-range Android phones
- No LGPL/GPL binary redistribution headaches

## 3. Free API Keys Used in Phase 2A (Stored ONLY locally on phone)
| Purpose | Provider | Free Tier (Dec 2026) |
|---|---|---|
| Scripts, pacing & AI prompts | Google AI Studio (Gemini Flash) | Free tier, no credit card |
| Natural English voiceover | Google Cloud Chirp 3 HD | 1,000,000 chars/mo (~17 hrs!) |
| Expressive doc narration | Google AI Studio Gemini TTS | Free tier |
| Stock HD/vertical video | Pexels API / Pixabay API | Free with key |
| SFX & ambience | Freesound API | Free with key |
| AI video clips | Prompt handoff → Google Flow / Dreamina / Wan 2.2 | Daily free web credits / open-weight PC |

## 4. `cutcraft.timeline.v1` JSON Contract
Every Phase 1 export already produces the exact contract Phase 2 imports:
- `aspect`: `"9:16"` or `"16:9"`
- `bpm`: integer tempo for beat-aligned cuts
- `colorGrade`: `{ id, name, sliders }`
- `shots[]`: ordered clips with `{ id, start, duration, section, source, text, motion, transition, sfx, stockQuery, aiModel, aiPrompt }`

## 5. Free Hosting & Distribution (Zero Play Store Fee)
- **Phase 1 PWA:** Push `/home/antigravity/cutcraft-studio` to a GitHub repo → enable **GitHub Pages** → open URL in Chrome on Android → tap **⋮ → Add to Home screen / Install app**.
- **Phase 2 APK:** GitHub Actions compiles the Android project on every push and uploads `CutCraft-release.apk` as a downloadable Artifact/Release — install straight on Android.
