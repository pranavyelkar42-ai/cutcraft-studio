import os
import re
import json
import time
import uuid
import math
import shutil
import asyncio
import hashlib
import subprocess
import urllib.parse
from pathlib import Path

import requests
from flask import Flask, request, jsonify, send_file, send_from_directory
from flask_cors import CORS
from PIL import Image, ImageDraw, ImageFont

import edge_tts

# -------------------- CONFIG --------------------
BASE_DIR = Path(__file__).resolve().parent
DATA_DIR = BASE_DIR / "data"
MEDIA_DIR = DATA_DIR / "media"
EXPORTS_DIR = DATA_DIR / "exports"
STATIC_DIR = BASE_DIR / "static"
MUSIC_CACHE = DATA_DIR / "incompetech_catalog.json"

for d in (DATA_DIR, MEDIA_DIR, EXPORTS_DIR, STATIC_DIR):
    d.mkdir(parents=True, exist_ok=True)

USER_AGENT = "CutCraftStudio/2.0 (https://github.com/cutcraft-studio; student@example.com)"
FONT_BOLD = "/usr/share/fonts/truetype/liberation/LiberationSans-Bold.ttf"
if not Path(FONT_BOLD).exists():
    FONT_BOLD = "/usr/share/fonts/truetype/freefont/FreeSansBold.ttf"

VOICES = [
    {"id": "en-US-AndrewMultilingualNeural", "name": "Andrew", "desc": "Warm US Documentary Narrator (Top Pick)"},
    {"id": "en-US-BrianMultilingualNeural", "name": "Brian", "desc": "Deep Calm Storyteller (Faceless YT)"},
    {"id": "en-US-AvaMultilingualNeural", "name": "Ava", "desc": "Clear Expressive Female Narrator"},
    {"id": "en-GB-RyanNeural", "name": "Ryan (UK)", "desc": "Crisp British Documentary Voice"},
    {"id": "en-US-EmmaMultilingualNeural", "name": "Emma", "desc": "Friendly Modern Explainer"},
    {"id": "en-GB-SoniaNeural", "name": "Sonia (UK)", "desc": "Warm Reflective British Narrator"},
]

COLOR_GRADES = {
    "warm_doc": {
        "name": "Warm Documentary",
        "css": "contrast(1.12) saturate(1.08) sepia(0.14) brightness(0.97)",
        "ff": "eq=contrast=1.10:brightness=-0.02:saturation=1.08,colorbalance=rs=0.05:gs=0.02:bs=-0.05,vignette=PI/5"
    },
    "dark_thriller": {
        "name": "Dark Thriller",
        "css": "contrast(1.22) saturate(0.78) brightness(0.91)",
        "ff": "eq=contrast=1.20:brightness=-0.05:saturation=0.80,colorbalance=rs=-0.04:gs=0.0:bs=0.06,vignette=PI/4"
    },
    "clean_modern": {
        "name": "Clean Modern",
        "css": "contrast(1.08) saturate(1.06) brightness(1.02)",
        "ff": "eq=contrast=1.07:brightness=0.01:saturation=1.06"
    },
    "golden_film": {
        "name": "Golden Nostalgia",
        "css": "contrast(1.06) saturate(1.16) sepia(0.22) brightness(1.0)",
        "ff": "eq=contrast=1.06:brightness=0.0:saturation=1.15,colorbalance=rs=0.08:gs=0.04:bs=-0.08,vignette=PI/5"
    },
    "viral_punch": {
        "name": "Vibrant Reel",
        "css": "contrast(1.20) saturate(1.28) brightness(1.03)",
        "ff": "eq=contrast=1.18:brightness=0.02:saturation=1.26"
    },
}

MUSIC_MOODS = {
    "documentary": ["suspense", "mysterious", "dark", "tension", "somber", "dramatic"],
    "emotional": ["calming", "sad", "piano", "reflective", "peaceful", "relaxed"],
    "epic": ["epic", "action", "driving", "intense", "heroic", "dramatic"],
    "modern": ["bright", "grooving", "uplifting", "light", "bouncy", "chill"],
    "mystery": ["eerie", "mysterious", "dark", "suspense", "unsettled", "ambient"],
}

app = Flask(__name__, static_folder=str(STATIC_DIR), static_url_path="")
CORS(app)


# -------------------- HELPERS --------------------
def safe_name(s: str) -> str:
    return re.sub(r"[^a-zA-Z0-9_-]+", "_", s)[:48].strip("_") or "clip"


def probe_duration(path: Path) -> float:
    try:
        out = subprocess.check_output(
            ["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "csv=p=0", str(path)],
            stderr=subprocess.DEVNULL, timeout=15
        ).decode().strip()
        val = float(out)
        return val if math.isfinite(val) and val > 0.2 else 2.5
    except Exception:
        return 2.5


def load_incompetech_catalog():
    if MUSIC_CACHE.exists() and (time.time() - MUSIC_CACHE.stat().st_mtime) < 86400 * 7:
        try:
            return json.loads(MUSIC_CACHE.read_text(encoding="utf-8"))
        except Exception:
            pass
    try:
        r = requests.get("https://incompetech.com/music/royalty-free/pieces.json",
                         headers={"User-Agent": USER_AGENT}, timeout=15)
        r.raise_for_status()
        data = r.json()
        # Keep valid MP3 entries with readable titles
        cleaned = []
        for t in data:
            fn = t.get("filename", "")
            if fn.lower().endswith(".mp3") and t.get("title"):
                cleaned.append({
                    "title": t["title"],
                    "filename": fn,
                    "length": t.get("length", "00:02:30"),
                    "bpm": t.get("bpm", ""),
                    "feel": t.get("feel", ""),
                    "description": (t.get("description") or "")[:140],
                    "instruments": t.get("instruments", ""),
                })
        MUSIC_CACHE.write_text(json.dumps(cleaned), encoding="utf-8")
        return cleaned
    except Exception as e:
        print("Incompetech load failed:", e)
        return []


def search_music_tracks(mood: str = "documentary", query: str = "", limit: int = 8):
    catalog = load_incompetech_catalog()
    if not catalog:
        return []
    words = [w.lower() for w in query.split() if len(w) > 2]
    mood_words = MUSIC_MOODS.get(mood, MUSIC_MOODS["documentary"])

    scored = []
    for t in catalog:
        hay = f"{t['title']} {t['feel']} {t['description']} {t['instruments']}".lower()
        score = 0
        for mw in mood_words:
            if mw in hay:
                score += 3
        for w in words:
            if w in hay:
                score += 4
        if score > 0 or not words:
            scored.append((score, t))

    scored.sort(key=lambda x: (-x[0], x[1]["title"]))
    results = []
    for _, t in scored[:limit]:
        enc_fn = urllib.parse.quote(t["filename"])
        results.append({
            "id": hashlib.md5(t["filename"].encode()).hexdigest()[:10],
            "title": t["title"],
            "filename": t["filename"],
            "length": t["length"],
            "bpm": t["bpm"] or "—",
            "feel": t["feel"] or "Cinematic",
            "description": t["description"],
            "streamUrl": f"/api/music/stream?filename={enc_fn}",
            "credit": f'"{t["title"]}" Kevin MacLeod (incompetech.com) — Licensed under Creative Commons: By Attribution 4.0',
        })
    return results


def download_music_file(filename: str) -> Path | None:
    safe_fn = Path(filename).name
    dest = MEDIA_DIR / f"music_{hashlib.md5(safe_fn.encode()).hexdigest()[:12]}.mp3"
    if dest.exists() and dest.stat().st_size > 15000:
        return dest
    url = f"https://incompetech.com/music/royalty-free/mp3-royaltyfree/{urllib.parse.quote(safe_fn)}"
    try:
        r = requests.get(url, headers={"User-Agent": USER_AGENT}, timeout=30, stream=True)
        r.raise_for_status()
        with open(dest, "wb") as f:
            for chunk in r.iter_content(chunk_size=65536):
                if chunk:
                    f.write(chunk)
        if dest.stat().st_size > 15000:
            return dest
    except Exception as e:
        print("Music download error:", safe_fn, e)
        if dest.exists():
            dest.unlink(missing_ok=True)
    return None


def extract_keywords(text: str, topic: str = "") -> str:
    stop = {
        "the", "and", "that", "this", "with", "from", "into", "your", "what", "when", "they", "were",
        "have", "been", "most", "very", "just", "actually", "about", "here", "part", "only", "once",
        "over", "next", "will", "look", "like", "than", "them", "there", "every", "even", "before",
        "after", "because", "through", "where", "their", "would", "could", "should", "nobody",
        "everyone", "people", "things", "never", "still", "right", "first", "seconds", "moment",
        "wrong", "think", "thinks", "know", "really", "always", "completely", "anything", "something"
    }
    raw = re.sub(r"[^a-zA-Z0-9\s]", " ", f"{topic} {text}").lower().split()
    picked = []
    for w in raw:
        if len(w) > 3 and w not in stop and w not in picked:
            picked.append(w)
        if len(picked) >= 3:
            break
    return " ".join(picked) if picked else (topic or "cinematic nature")


def search_pexels(query: str, orientation: str, api_key: str, limit: int = 4):
    if not api_key:
        return []
    items = []
    try:
        r = requests.get(
            "https://api.pexels.com/videos/search",
            headers={"Authorization": api_key},
            params={"query": query, "orientation": orientation, "per_page": limit},
            timeout=10,
        )
        if r.ok:
            for v in r.json().get("videos", []):
                files = sorted(
                    [f for f in v.get("video_files", []) if f.get("file_type") == "video/mp4" and f.get("width", 0) >= 540],
                    key=lambda x: abs(x.get("width", 720) - 720),
                )
                if files:
                    items.append({
                        "type": "video",
                        "source": "Pexels Video",
                        "title": f"Pexels Clip {v.get('id')}",
                        "url": files[0]["link"],
                        "thumb": v.get("image", ""),
                        "duration": v.get("duration", 5),
                    })
    except Exception as e:
        print("Pexels error:", e)
    return items


def search_wikimedia_media(query: str, want_video: bool = False, limit: int = 6):
    results = []
    hdr = {"User-Agent": USER_AGENT}
    if want_video:
        try:
            r = requests.get("https://commons.wikimedia.org/w/api.php", params={
                "action": "query", "generator": "search",
                "gsrsearch": f"{query} filetype:video",
                "gsrnamespace": 6, "gsrlimit": limit + 4,
                "prop": "imageinfo", "iiprop": "url|mime|size", "format": "json"
            }, headers=hdr, timeout=12)
            if r.ok:
                pages = r.json().get("query", {}).get("pages", {})
                for p in pages.values():
                    ii = (p.get("imageinfo") or [{}])[0]
                    mime = ii.get("mime", "")
                    size_mb = ii.get("size", 0) / 1e6
                    url = (ii.get("url") or "").split("?")[0]
                    if ("webm" in mime or "ogg" in mime) and 0.2 < size_mb < 22 and url and "upload.wikimedia.org" not in url:
                        clean_title = p.get("title", "").replace("File:", "")[:60]
                        results.append({
                            "type": "video",
                            "source": "Wikimedia Video",
                            "title": clean_title,
                            "url": url,
                            "thumb": "",
                            "sizeMb": round(size_mb, 1),
                        })
                        if len(results) >= limit:
                            break
        except Exception as e:
            print("WM video search error:", e)

    # Always fetch crisp JPEG/PNG photos (skip TIFF/PDF/SVG!)
    try:
        r = requests.get("https://commons.wikimedia.org/w/api.php", params={
            "action": "query", "generator": "search",
            "gsrsearch": f"{query} filetype:bitmap",
            "gsrnamespace": 6, "gsrlimit": limit + 10,
            "prop": "imageinfo", "iiprop": "url|mime|size", "iiurlwidth": 1080, "format": "json"
        }, headers=hdr, timeout=12)
        if r.ok:
            pages = r.json().get("query", {}).get("pages", {})
            for p in pages.values():
                ii = (p.get("imageinfo") or [{}])[0]
                mime = ii.get("mime", "")
                if mime not in ("image/jpeg", "image/png", "image/webp"):
                    continue
                w = ii.get("width", 0)
                h = ii.get("height", 0)
                if w < 400 or h < 300:
                    continue
                thumb = (ii.get("thumburl") or ii.get("url") or "").split("?")[0]
                if not thumb or "upload.wikimedia.org" in thumb:
                    continue
                clean_title = p.get("title", "").replace("File:", "")[:60]
                results.append({
                    "type": "image",
                    "source": "Wikimedia Photo",
                    "title": clean_title,
                    "url": thumb,
                    "thumb": thumb,
                    "proxyUrl": f"/api/media/proxy?url={urllib.parse.quote(thumb, safe='')}",
                })
                if len(results) >= limit * 2:
                    break
    except Exception as e:
        print("WM photo search error:", e)
    return results


def search_wikipedia_images(query: str, limit: int = 12):
    """Ultra-reliable high-res documentary photo search via Wikipedia pageimages (no key needed!)."""
    results = []
    hdr = {"User-Agent": USER_AGENT}
    try:
        r = requests.get("https://en.wikipedia.org/w/api.php", params={
            "action": "query", "generator": "search", "gsrsearch": query,
            "gsrlimit": limit, "prop": "pageimages", "piprop": "thumbnail",
            "pithumbsize": 1080, "format": "json"
        }, headers=hdr, timeout=12)
        if r.ok:
            pages = r.json().get("query", {}).get("pages", {})
            for p in pages.values():
                th = p.get("thumbnail") or {}
                src = (th.get("source") or "").split("?")[0]
                if not src or th.get("width", 0) < 350:
                    continue
                if "upload.wikimedia.org" in src:
                    continue
                if any(bad in src.lower() for bad in (".svg", ".gif", "icon", "logo", "flag_of")):
                    continue
                results.append({
                    "type": "image",
                    "source": "Wikipedia HD",
                    "title": p.get("title", "")[:60],
                    "url": src,
                    "thumb": src,
                    "proxyUrl": f"/api/media/proxy?url={urllib.parse.quote(src, safe='')}",
                })
    except Exception as e:
        print("WP pageimages error:", e)
    return results


def download_media_asset(url: str, kind: str = "image") -> Path | None:
    clean_url = url.strip()
    if "wikimedia.org" in clean_url and "?" in clean_url:
        clean_url = clean_url.split("?")[0]
    ext = ".mp4" if (kind == "video" and ".mp4" in clean_url.lower()) else (".webm" if kind == "video" else ".jpg")
    if ".png" in clean_url.lower() and kind == "image":
        ext = ".png"
    dest = MEDIA_DIR / f"asset_{hashlib.md5(clean_url.encode()).hexdigest()[:14]}{ext}"
    if dest.exists() and dest.stat().st_size > 2000:
        return dest
    try:
        r = requests.get(clean_url, headers={"User-Agent": USER_AGENT}, timeout=25, stream=True)
        r.raise_for_status()
        with open(dest, "wb") as f:
            for chunk in r.iter_content(chunk_size=65536):
                if chunk:
                    f.write(chunk)
        if dest.stat().st_size > 2000:
            return dest
    except Exception as e:
        print("Asset download failed:", clean_url[:90], e)
        if dest.exists():
            dest.unlink(missing_ok=True)
    return None


def make_fallback_card_image(title: str, out_path: Path, width: int, height: int):
    img = Image.new("RGB", (width, height), (15, 22, 34))
    draw = ImageDraw.Draw(img)
    for y in range(height):
        t = y / max(1, height)
        r = int(14 + 28 * t)
        g = int(20 + 36 * t)
        b = int(34 + 62 * t)
        draw.line([(0, y), (width, y)], fill=(r, g, b))
    try:
        font = ImageFont.truetype(FONT_BOLD, max(28, width // 18))
    except Exception:
        font = ImageFont.load_default()
    draw.text((width // 10, height // 2 - 20), title[:38], fill=(235, 240, 250), font=font)
    img.save(out_path, "JPEG", quality=90)
    return out_path


def generate_script_local(topic: str, fmt: str, mood: str, gemini_key: str = "") -> str:
    # Optional live Gemini free API key if user adds one in Settings!
    if gemini_key:
        try:
            length_hint = "30–40 seconds (around 75–95 words, 7–9 punchy lines)" if fmt == "reel" else \
                          "90–120 seconds starter script (around 220 words, structured into Hook + 3 mini-chapters)"
            prompt = (
                f"Write a gripping English {fmt} voiceover script about: '{topic}'. "
                f"Mood: {mood}. Length: {length_hint}. "
                "Rules: Line 1 must be a shocking, short (<14 word) hook. "
                "Use 1 clean sentence per line. No stage directions, no markdown bold, no speaker labels, "
                "no bracketed notes. Only return the exact words the narrator speaks."
            )
            resp = requests.post(
                f"https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key={gemini_key}",
                json={"contents": [{"parts": [{"text": prompt}]}]},
                timeout=20,
            )
            if resp.ok:
                txt = resp.json()["candidates"][0]["content"]["parts"][0]["text"].strip()
                if len(txt.split()) >= 20:
                    return txt
        except Exception as e:
            print("Gemini fallback to built-in:", e)

    # Smart built-in English script tailored cleanly to topic & format (works 100% offline!)
    clean_t = topic.strip().rstrip(".!?")
    if fmt == "reel":
        return "\n".join([
            f"Everyone thinks they understand {clean_t}. They are completely wrong.",
            "Look closer at what really happened right beneath the surface.",
            "At first, everything looked calm and totally unstoppable.",
            "Then one tiny overlooked mistake quietly cracked the entire foundation.",
            "Within moments, pressure built faster than anyone could stop it.",
            "Stop and picture how fragile that single moment really was.",
            "The truth is simple: history rarely changes from one giant shock.",
            f"It shifts through small silent decisions — and {clean_t} proves it.",
        ])
    else:
        return "\n".join([
            f"Everyone thinks they know the story behind {clean_t}. They do not.",
            "For decades, the surface version looked simple, neat, and easy to believe.",
            "When you look closer at the real timeline, a very different picture appears.",
            "Before anything collapses or transforms, it always looks invincible from the outside.",
            "People trusted the old pattern because yesterday had always looked like tomorrow.",
            "Then came the first quiet crack — small enough to ignore on a busy morning.",
            "By the time the warning signs turned impossible to hide, momentum had already taken over.",
            "Take a second to pause and imagine standing inside that exact turning point.",
            "That is why this story still matters today, long after the headlines faded.",
            f"Once you see the real pattern inside {clean_t}, you start spotting it everywhere.",
        ])


def build_tts_sync(text: str, voice_id: str, out_path: Path, rate: str = "+0%"):
    candidates = [voice_id]
    if "en-US-BrianMultilingualNeural" not in candidates:
        candidates.append("en-US-BrianMultilingualNeural")
    if "en-US-GuyNeural" not in candidates:
        candidates.append("en-US-GuyNeural")
    last_err = None
    for v in candidates:
        for attempt in range(2):
            try:
                async def _run():
                    comm = edge_tts.Communicate(text=text, voice=v, rate=rate)
                    await comm.save(str(out_path))
                asyncio.run(_run())
                if out_path.exists() and out_path.stat().st_size > 1500:
                    return
            except Exception as e:
                last_err = e
                time.sleep(0.5 + attempt * 0.7)
    if last_err:
        raise last_err


def pick_best_horde_model():
    preferred = ["AlbedoBase XL", "Dreamshaper", "Deliberate", "AbsoluteReality", "Juggernaut", "RealVisXL", "Realistic Vision", "majicMIX realistic", "EpicRealism"]
    try:
        r = requests.get("https://stablehorde.net/api/v2/status/models?type=image", timeout=10)
        if r.ok:
            models = [
                m for m in r.json()
                if m.get("count", 0) > 0
                and "inpaint" not in m["name"].lower()
                and "nsfw" not in m["name"].lower()
                and "hentai" not in m["name"].lower()
            ]
            good = [m for m in models if any(p.lower() in m["name"].lower() for p in preferred)]
            pool = good if good else models
            pool.sort(key=lambda m: (m.get("eta", 9999), m.get("queued", 9999)))
            if pool:
                return pool[0]["name"], pool[0].get("eta", 30)
    except Exception:
        pass
    return "AbsoluteReality", 60


def wrap_caption(text: str, max_chars: int = 34) -> str:
    words = text.strip().split()
    lines, cur = [], []
    for w in words:
        if sum(len(x) for x in cur) + len(cur) + len(w) <= max_chars:
            cur.append(w)
        else:
            if cur:
                lines.append(" ".join(cur))
            cur = [w]
    if cur:
        lines.append(" ".join(cur))
    return "\n".join(lines[:3])


# -------------------- ROUTES --------------------
@app.route("/")
def index():
    return send_from_directory(str(STATIC_DIR), "index.html")


@app.route("/api/config")
def api_config():
    return jsonify({
        "voices": VOICES,
        "grades": COLOR_GRADES,
        "moods": list(MUSIC_MOODS.keys()),
    })


@app.route("/api/media/proxy")
def api_media_proxy():
    url = request.args.get("url", "")
    if not url.startswith(("https://", "http://")):
        return "Invalid URL", 400
    kind = "video" if any(ext in url.lower() for ext in (".webm", ".mp4", ".ogv")) else "image"
    path = download_media_asset(url, kind=kind)
    if not path or not path.exists():
        return "Media fetch failed", 502
    mime = "video/webm" if path.suffix == ".webm" else ("video/mp4" if path.suffix == ".mp4" else ("image/png" if path.suffix == ".png" else "image/jpeg"))
    return send_file(str(path), mimetype=mime, conditional=True)


@app.route("/api/audio/<filename>")
def api_audio(filename):
    safe = Path(filename).name
    p = MEDIA_DIR / safe
    if not p.exists():
        return "Not found", 404
    return send_file(str(p), mimetype="audio/mpeg", conditional=True)


@app.route("/api/exports/<filename>")
def api_exports(filename):
    safe = Path(filename).name
    p = EXPORTS_DIR / safe
    if not p.exists():
        return "Not found", 404
    as_dl = request.args.get("download") == "1"
    return send_file(str(p), as_attachment=as_dl, download_name=safe, conditional=True)


@app.route("/api/music/search")
def api_music_search():
    mood = request.args.get("mood", "documentary")
    q = request.args.get("q", "")
    tracks = search_music_tracks(mood=mood, query=q, limit=10)
    return jsonify({"tracks": tracks})


@app.route("/api/music/stream")
def api_music_stream():
    filename = request.args.get("filename", "")
    if not filename:
        return "Missing filename", 400
    path = download_music_file(filename)
    if not path:
        return "Music fetch failed", 502
    return send_file(str(path), mimetype="audio/mpeg", conditional=True)


@app.route("/api/stock/search")
def api_stock_search():
    q = request.args.get("q", "cinematic city")
    fmt = request.args.get("format", "reel")
    pexels_key = request.args.get("pexelsKey", "") or request.headers.get("X-Pexels-Key", "")
    orientation = "portrait" if fmt == "reel" else "landscape"

    items = []
    if pexels_key:
        items.extend(search_pexels(q, orientation, pexels_key, limit=4))
    items.extend(search_wikipedia_images(q, limit=8))
    items.extend(search_wikimedia_media(q, want_video=True, limit=5))

    # Ensure every Wikimedia/Wikipedia item uses clean local proxy URL so browsers load cleanly with zero CORS/referrer blocks!
    out = []
    for it in items:
        if it["source"].startswith("Wikimedia") or it["source"].startswith("Wikipedia"):
            enc = urllib.parse.quote(it["url"], safe="")
            it["localUrl"] = f"/api/media/proxy?url={enc}"
            if it["type"] == "image":
                it["thumbLocal"] = it["localUrl"]
        else:
            it["localUrl"] = it["url"]
            it["thumbLocal"] = it.get("thumb") or ""
        out.append(it)
    return jsonify({"items": out})


@app.route("/api/tts", methods=["POST"])
def api_tts():
    data = request.get_json(force=True) or {}
    text = (data.get("text") or "").strip()
    voice_id = data.get("voice") or VOICES[0]["id"]
    rate = data.get("rate") or "+0%"
    if not text:
        return jsonify({"error": "No text provided"}), 400

    key = hashlib.md5(f"{voice_id}|{rate}|{text}".encode()).hexdigest()[:14]
    out_file = f"vo_{key}.mp3"
    out_path = MEDIA_DIR / out_file
    if not out_path.exists() or out_path.stat().st_size < 1000:
        try:
            build_tts_sync(text, voice_id, out_path, rate=rate)
        except Exception as e:
            return jsonify({"error": f"Voice synthesis failed: {e}"}), 500
    dur = round(probe_duration(out_path), 2)
    return jsonify({"audioUrl": f"/api/audio/{out_file}", "file": out_file, "duration": dur})


@app.route("/api/ai-image/start", methods=["POST"])
def api_ai_image_start():
    data = request.get_json(force=True) or {}
    prompt = (data.get("prompt") or "").strip()
    fmt = data.get("format", "reel")
    if not prompt:
        return jsonify({"error": "Missing prompt"}), 400
    width, height = (512, 768) if fmt == "reel" else (768, 512)
    model_name, eta = pick_best_horde_model()
    try:
        r = requests.post(
            "https://stablehorde.net/api/v2/generate/async",
            headers={"apikey": "0000000000", "Client-Agent": "CutCraftStudio:2.0:student"},
            json={
                "prompt": f"{prompt}, cinematic photography, sharp focus, rich natural lighting, no text, no watermark",
                "params": {"width": width, "height": height, "steps": 20, "n": 1},
                "nsfw": False, "censor_nsfw": True,
                "models": [model_name]
            },
            timeout=15
        )
        if not r.ok:
            return jsonify({"error": f"Free AI GPU queue busy ({r.status_code}). Try again or use a stock photo."}), 502
        jid = r.json().get("id")
        return jsonify({"jobId": jid, "model": model_name, "eta": eta})
    except Exception as e:
        return jsonify({"error": str(e)}), 502


@app.route("/api/ai-image/status/<job_id>")
def api_ai_image_status(job_id):
    try:
        chk = requests.get(f"https://stablehorde.net/api/v2/generate/check/{job_id}", timeout=10).json()
        if chk.get("faulted"):
            return jsonify({"done": False, "error": "Worker faulted — retry with another image."})
        if chk.get("done"):
            res = requests.get(f"https://stablehorde.net/api/v2/generate/status/{job_id}", timeout=15).json()
            gens = res.get("generations") or []
            if gens and gens[0].get("img"):
                img_url = gens[0]["img"]
                local_path = download_media_asset(img_url, kind="image")
                if local_path:
                    return jsonify({
                        "done": True,
                        "url": f"/api/media/proxy?url={urllib.parse.quote(img_url, safe='')}",
                        "source": "AI Image (Free Horde)",
                    })
                return jsonify({"done": True, "url": img_url, "source": "AI Image (Free Horde)"})
        return jsonify({
            "done": False,
            "waitTime": chk.get("wait_time", 0),
            "queuePos": chk.get("queue_position", 0),
        })
    except Exception as e:
        return jsonify({"done": False, "error": str(e)})


@app.route("/api/build", methods=["POST"])
def api_build():
    """ONE-CLICK REAL VIDEO BUILDER: script + real neural voiceovers + real stock visuals + real music!"""
    data = request.get_json(force=True) or {}
    topic = (data.get("topic") or "Why the Roman Empire collapsed").strip()
    fmt = data.get("format") or "reel"
    mood = data.get("mood") or "documentary"
    voice_id = data.get("voice") or VOICES[0]["id"]
    custom_script = (data.get("script") or "").strip()
    gemini_key = (data.get("geminiKey") or "").strip()
    pexels_key = (data.get("pexelsKey") or "").strip()

    script = custom_script if len(custom_script.split()) >= 8 else generate_script_local(topic, fmt, mood, gemini_key)
    raw_lines = [re.sub(r"\[[^\]]*\]", "", ln).replace("*", "").strip() for ln in script.splitlines()]
    lines = [ln for ln in raw_lines if len(ln.split()) >= 2]
    if not lines:
        return jsonify({"error": "Script has no spoken lines."}), 400
    # Cap instant preview build at 12 scenes for snappy generation
    lines = lines[:12]

    # Pick real matching music track from Incompetech
    music_tracks = search_music_tracks(mood=mood, query="", limit=6)
    selected_music = music_tracks[0] if music_tracks else None

    # Fetch a rich pool of real topic photos (Pexels if key, Wikipedia HD primary, Wikimedia backup!)
    base_kw = extract_keywords(topic, topic)
    orientation = "portrait" if fmt == "reel" else "landscape"
    pool = []
    if pexels_key:
        pool.extend(search_pexels(base_kw, orientation, pexels_key, limit=8))
    pool.extend(search_wikipedia_images(topic, limit=15))
    if len(pool) < len(lines):
        pool.extend(search_wikimedia_media(base_kw, want_video=False, limit=10))
    if len(pool) < 4:
        first_two = " ".join(topic.split()[:2]) or topic
        pool.extend(search_wikipedia_images(first_two, limit=12))

    # Deduplicate & keep photos prioritized for instant smooth rendering
    used_urls = set()
    scenes = []
    motions = ["zoom_in", "pan_right", "zoom_out", "hold"]
    t_cursor = 0.0

    for i, line in enumerate(lines):
        # 1. REAL NEURAL ENGLISH VOICEOVER
        vo_key = hashlib.md5(f"{voice_id}|+0%|{line}".encode()).hexdigest()[:14]
        vo_file = f"vo_{vo_key}.mp3"
        vo_path = MEDIA_DIR / vo_file
        try:
            if not vo_path.exists() or vo_path.stat().st_size < 1000:
                build_tts_sync(line, voice_id, vo_path, rate="+0%")
            dur = round(max(2.0, probe_duration(vo_path) + 0.35), 2)
        except Exception as e:
            print("TTS line error:", e)
            vo_file = ""
            dur = round(max(2.2, len(line.split()) / 2.4), 2)

        # 2. REAL VISUAL MATCH (pre-download & verify 200 OK bytes so zero broken images ever reach the UI!)
        chosen = None
        local_verified = None
        for h in pool:
            if h["url"] not in used_urls and h["type"] == "image":
                if h["source"].startswith(("Wikimedia", "Wikipedia")):
                    dl = download_media_asset(h["url"], kind="image")
                    if dl and dl.exists() and dl.stat().st_size > 4000:
                        chosen = h
                        local_verified = dl
                        break
                    else:
                        used_urls.add(h["url"])  # skip broken URL for next scenes
                else:
                    chosen = h
                    break
        if not chosen and pool:
            for h in pool:
                if h["source"].startswith(("Wikimedia", "Wikipedia")):
                    dl = download_media_asset(h["url"], kind="image")
                    if dl and dl.exists() and dl.stat().st_size > 4000:
                        chosen = h
                        local_verified = dl
                        break

        if chosen:
            used_urls.add(chosen["url"])
            needs_proxy = chosen["source"].startswith(("Wikimedia", "Wikipedia"))
            visual_url = f"/api/media/proxy?url={urllib.parse.quote(chosen['url'], safe='')}" if needs_proxy else chosen["url"]
            visual_type = chosen["type"]
            visual_title = chosen["title"]
            visual_source = chosen["source"]
        else:
            visual_url = ""
            visual_type = "image"
            visual_title = base_kw
            visual_source = "Fallback Card"

        is_hook = i < 2
        is_hold = (i == len(lines) - 3) or ("pause" in line.lower()) or ("second" in line.lower())
        motion = "hold" if is_hold else motions[i % 3]

        scenes.append({
            "id": f"S{i+1:02d}",
            "index": i,
            "start": round(t_cursor, 2),
            "duration": dur,
            "text": line,
            "paceTag": "HOOK" if is_hook else ("HOLD" if is_hold else "FLOW"),
            "motion": motion,
            "audioUrl": f"/api/audio/{vo_file}" if vo_file else "",
            "audioFile": vo_file,
            "visualUrl": visual_url,
            "visualType": visual_type,
            "visualTitle": visual_title,
            "visualSource": visual_source,
            "searchQuery": extract_keywords(line, topic),
            "rawSourceUrl": chosen["url"] if chosen else "",
        })
        t_cursor += dur

    grade_id = "warm_doc" if mood == "documentary" else ("dark_thriller" if mood == "mystery" else ("golden_film" if mood == "emotional" else ("viral_punch" if fmt == "reel" else "clean_modern")))

    return jsonify({
        "projectId": str(uuid.uuid4())[:8],
        "topic": topic,
        "format": fmt,
        "mood": mood,
        "voice": voice_id,
        "gradeId": grade_id,
        "script": "\n".join(lines),
        "totalDuration": round(t_cursor, 2),
        "music": selected_music,
        "musicOptions": music_tracks,
        "scenes": scenes,
    })


@app.route("/api/render", methods=["POST"])
def api_render():
    """Renders a REAL playable, downloadable H.264/AAC .MP4 video with ffmpeg!"""
    data = request.get_json(force=True) or {}
    scenes = data.get("scenes") or []
    if not scenes:
        return jsonify({"error": "No scenes to render."}), 400

    fmt = data.get("format", "reel")
    grade_id = data.get("gradeId", "warm_doc")
    music_filename = (data.get("musicFilename") or "").strip()
    music_volume = float(data.get("musicVolume", 0.20))

    width, height = (720, 1280) if fmt == "reel" else (1280, 720)
    fps = 24
    grade_ff = COLOR_GRADES.get(grade_id, COLOR_GRADES["warm_doc"])["ff"]

    job_id = str(uuid.uuid4())[:8]
    work = EXPORTS_DIR / f"work_{job_id}"
    work.mkdir(parents=True, exist_ok=True)

    clip_paths = []
    srt_lines = []
    t_cursor = 0.0

    try:
        for i, sc in enumerate(scenes):
            dur = max(1.5, min(15.0, float(sc.get("duration", 3.0))))
            text = (sc.get("text") or "").strip()
            raw_url = sc.get("rawSourceUrl") or ""
            vurl = sc.get("visualUrl") or ""
            vtype = sc.get("visualType") or "image"
            motion = sc.get("motion") or "zoom_in"
            vo_file = sc.get("audioFile") or ""

            # Resolve local image/video file
            src_path = None
            target_url = raw_url
            if "url=" in vurl:
                parsed = urllib.parse.parse_qs(urllib.parse.urlparse(vurl).query)
                if parsed.get("url"):
                    target_url = parsed["url"][0]
            if target_url.startswith(("http://", "https://")):
                src_path = download_media_asset(target_url, kind=vtype)

            if not src_path or not src_path.exists():
                src_path = make_fallback_card_image(text[:40], work / f"fb_{i}.jpg", width, height)
                vtype = "image"

            # Save caption text to file (avoids escaping bugs in drawtext!)
            cap_file = work / f"cap_{i}.txt"
            cap_file.write_text(wrap_caption(text, max_chars=26 if fmt == "reel" else 44), encoding="utf-8")

            # Prepare voiceover audio (or silence if missing)
            vo_path = MEDIA_DIR / Path(vo_file).name if vo_file else None
            has_vo = vo_path is not None and vo_path.exists()

            n_frames = max(24, int(round(dur * fps)))
            fontsize = 38 if fmt == "reel" else 34
            box_y = "h-h*0.24" if fmt == "reel" else "h-h*0.17"

            fade_out_st = max(0.3, dur - 0.24)
            if vtype == "video":
                vf = (
                    f"scale={width}:{height}:force_original_aspect_ratio=increase,"
                    f"crop={width}:{height},fps={fps},{grade_ff},"
                    f"fade=t=in:st=0:d=0.22,fade=t=out:st={fade_out_st:.2f}:d=0.22,"
                    f"drawtext=fontfile={FONT_BOLD}:textfile={cap_file}:text_align=C:fontcolor=white:fontsize={fontsize}:"
                    f"line_spacing=10:box=1:boxcolor=black@0.58:boxborderw=18:"
                    f"x=(w-text_w)/2:y={box_y},format=yuv420p"
                )
                v_input = ["-stream_loop", "-1", "-i", str(src_path)]
            else:
                if motion == "zoom_out":
                    z_expr = f"if(eq(on,1),1.14,max(1.0,zoom-0.0014))"
                    x_expr = "iw/2-(iw/zoom/2)"
                    y_expr = "ih/2-(ih/zoom/2)"
                elif motion == "pan_right":
                    z_expr = "1.12"
                    x_expr = f"(iw-iw/zoom)*on/{n_frames}"
                    y_expr = "ih/2-(ih/zoom/2)"
                elif motion == "hold":
                    z_expr = "min(zoom+0.0005,1.06)"
                    x_expr = "iw/2-(iw/zoom/2)"
                    y_expr = "ih/2-(ih/zoom/2)"
                else:
                    z_expr = "min(zoom+0.0016,1.16)"
                    x_expr = "iw/2-(iw/zoom/2)"
                    y_expr = "ih/2-(ih/zoom/2)"

                # Resize/crop cleanly first into a temp JPEG so zoompan is rock solid on ANY aspect ratio!
                prep_jpg = work / f"prep_{i}.jpg"
                try:
                    with Image.open(src_path) as im:
                        im = im.convert("RGB")
                        target_ratio = width / height
                        im_ratio = im.width / im.height
                        if im_ratio > target_ratio:
                            new_w = int(im.height * target_ratio)
                            left = (im.width - new_w) // 2
                            im = im.crop((left, 0, left + new_w, im.height))
                        else:
                            new_h = int(im.width / target_ratio)
                            top = (im.height - new_h) // 2
                            im = im.crop((0, top, im.width, top + new_h))
                        im = im.resize((width, height), Image.LANCZOS)
                        im.save(prep_jpg, "JPEG", quality=92)
                except Exception:
                    make_fallback_card_image(text[:40], prep_jpg, width, height)

                vf = (
                    f"zoompan=z='{z_expr}':x='{x_expr}':y='{y_expr}':d={n_frames}:s={width}x{height}:fps={fps},"
                    f"{grade_ff},"
                    f"fade=t=in:st=0:d=0.22,fade=t=out:st={fade_out_st:.2f}:d=0.22,"
                    f"drawtext=fontfile={FONT_BOLD}:textfile={cap_file}:text_align=C:fontcolor=white:fontsize={fontsize}:"
                    f"line_spacing=10:box=1:boxcolor=black@0.58:boxborderw=18:"
                    f"x=(w-text_w)/2:y={box_y},format=yuv420p"
                )
                v_input = ["-loop", "1", "-i", str(prep_jpg)]

            clip_out = work / f"clip_{i:02d}.mp4"
            cmd = ["ffmpeg", "-y", *v_input]
            if has_vo:
                cmd += ["-i", str(vo_path), "-af", "apad", "-shortest"]
            else:
                cmd += ["-f", "lavfi", "-i", "anullsrc=r=44100:cl=stereo"]

            cmd += [
                "-t", f"{dur:.2f}",
                "-vf", vf,
                "-c:v", "libx264", "-preset", "veryfast", "-crf", "23",
                "-c:a", "aac", "-ar", "44100", "-ac", "2", "-b:a", "160k",
                "-movflags", "+faststart",
                str(clip_out)
            ]
            subprocess.run(cmd, check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=90)
            clip_paths.append(clip_out)

            # Build SRT entry
            def fmt_srt(s):
                ms = int(round(s * 1000))
                h, ms = divmod(ms, 3600000)
                m, ms = divmod(ms, 60000)
                sec, ms = divmod(ms, 1000)
                return f"{h:02d}:{m:02d}:{sec:02d},{ms:03d}"

            srt_lines.append(f"{i+1}\n{fmt_srt(t_cursor)} --> {fmt_srt(t_cursor + dur)}\n{text}\n")
            t_cursor += dur

        # Concat all scene clips cleanly
        list_file = work / "concat.txt"
        list_file.write_text("\n".join(f"file '{p.name}'" for p in clip_paths), encoding="utf-8")
        joined = work / "joined.mp4"
        subprocess.run(
            ["ffmpeg", "-y", "-f", "concat", "-safe", "0", "-i", str(list_file), "-c", "copy", str(joined)],
            check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=90
        )

        final_name = f"cutcraft_{job_id}.mp4"
        final_path = EXPORTS_DIR / final_name

        # Mix real background music track underneath narration with auto-fade-out!
        music_path = download_music_file(music_filename) if music_filename else None
        if music_path and music_path.exists():
            fade_start = max(0.5, t_cursor - 2.2)
            filter_c = (
                f"[1:a]aloop=loop=-1:size=2e+09,atrim=0:{t_cursor:.2f},"
                f"volume={music_volume:.2f},afade=t=in:st=0:d=1.0,afade=t=out:st={fade_start:.2f}:d=2.0[bg];"
                f"[0:a][bg]amix=inputs=2:duration=first:dropout_transition=2:normalize=0[aout]"
            )
            subprocess.run([
                "ffmpeg", "-y", "-i", str(joined), "-i", str(music_path),
                "-filter_complex", filter_c,
                "-map", "0:v", "-map", "[aout]",
                "-c:v", "copy", "-c:a", "aac", "-b:a", "192k",
                "-movflags", "+faststart", str(final_path)
            ], check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=90)
        else:
            shutil.copy(joined, final_path)

        srt_name = f"cutcraft_{job_id}.srt"
        (EXPORTS_DIR / srt_name).write_text("\n".join(srt_lines), encoding="utf-8")

        size_mb = round(final_path.stat().st_size / 1e6, 2)
        return jsonify({
            "videoUrl": f"/api/exports/{final_name}",
            "downloadUrl": f"/api/exports/{final_name}?download=1",
            "srtUrl": f"/api/exports/{srt_name}?download=1",
            "duration": round(t_cursor, 2),
            "sizeMb": size_mb,
        })
    except Exception as e:
        print("Render error:", e)
        return jsonify({"error": f"Render failed: {e}"}), 500
    finally:
        shutil.rmtree(work, ignore_errors=True)


if __name__ == "__main__":
    app.run(host="0.0.0.0", port=5055, debug=False)
