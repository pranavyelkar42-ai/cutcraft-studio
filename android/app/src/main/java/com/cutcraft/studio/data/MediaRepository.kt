package com.cutcraft.studio.data

import android.content.Context
import com.cutcraft.studio.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.math.max

class MediaRepository(private val context: Context) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val userAgent = "CutCraftStudio/2.0 (Android; https://github.com/pranavyelkar42-ai/cutcraft-studio)"
    private val cacheDir = File(context.filesDir, "media").apply { mkdirs() }
    private val catalogFile = File(context.filesDir, "incompetech_catalog.json")

    suspend fun buildProject(
        topic: String,
        format: VideoFormat,
        mood: MusicMood,
        customScript: String,
        geminiKey: String,
        pexelsKey: String,
        onStatus: (String) -> Unit,
    ): CutCraftProject = withContext(Dispatchers.IO) {
        val cleanTopic = topic.trim().ifEmpty { "Apollo 11 moon landing" }

        onStatus("Writing hook-first script...")
        val script = if (customScript.trim().split(Regex("\\s+")).size >= 8) {
            customScript.trim()
        } else {
            generateScript(cleanTopic, format, mood, geminiKey)
        }

        val lines = script.lines()
            .map { it.replace(Regex("\\[[^\\]]*]"), "").replace("*", "").trim() }
            .filter { it.split(Regex("\\s+")).size >= 2 }
            .take(12)
            .ifEmpty { listOf("Everyone thinks they know $cleanTopic. They do not.") }

        onStatus("Finding royalty-free music (1,443 tracks)...")
        val musicOptions = searchMusic(mood, limit = 10)
        val pickedMusic = musicOptions.firstOrNull()

        onStatus("Fetching real HD documentary visuals...")
        val pool = mutableListOf<MediaCandidate>()
        if (pexelsKey.isNotBlank()) {
            pool += searchPexelsPhotos(cleanTopic, format, pexelsKey, limit = 8)
        }
        pool += searchWikipediaImages(cleanTopic, limit = 16)
        if (pool.size < lines.size) {
            pool += searchWikimediaPhotos(extractKeywords(cleanTopic), limit = 10)
        }
        if (pool.size < 4) {
            val shortTopic = cleanTopic.split(" ").take(2).joinToString(" ")
            pool += searchWikipediaImages(shortTopic, limit = 12)
        }

        val usedUrls = mutableSetOf<String>()
        val motions = listOf(MotionStyle.ZOOM_IN, MotionStyle.PAN_RIGHT, MotionStyle.ZOOM_OUT, MotionStyle.HOLD)

        val scenes = lines.mapIndexed { i, line ->
            val words = line.split(Regex("\\s+")).size
            val isHook = i < 2
            val isHold = (i == lines.size - 3) || line.contains("pause", true) || line.contains("second", true)
            val rawSec = (words / (format.wpm / 60f)) + if (isHold) 1.1f else 0.45f
            val duration = max(2.2f, rawSec).coerceAtMost(9.0f)

            val candidate = pool.firstOrNull { it.imageUrl !in usedUrls } ?: pool.getOrNull(i % max(1, pool.size))
            if (candidate != null) usedUrls += candidate.imageUrl

            val motion = if (isHold) MotionStyle.HOLD else motions[i % 3]
            val aiHint = when {
                isHook -> "Google Flow (Veo 3.1 Lite / Omni Flash 1.2) — free daily clips with sound"
                isHold -> "Leonardo.Ai (Still → Video) or smooth Ken Burns zoom"
                else -> "Dreamina (Seedance 2.0) / PixVerse · Wan 2.2 (PC GPU)"
            }
            val aiPrompt = "Cinematic documentary visual representing: \"$line\". Topic: $cleanTopic. Natural moody lighting, 35mm cinema lens, subtle film grain, ${motion.label.lowercase()} camera movement, zero text, no watermark, ${format.ratioLabel} aspect ratio."

            SceneItem(
                id = "S%02d".format(i + 1),
                index = i,
                text = line,
                durationSec = duration,
                paceTag = if (isHook) "HOOK" else if (isHold) "HOLD" else "FLOW",
                motion = motion,
                imageUrl = candidate?.imageUrl ?: "",
                imageTitle = candidate?.title ?: cleanTopic,
                imageSource = candidate?.source ?: "Fallback Card",
                searchQuery = extractKeywords("$cleanTopic $line"),
                aiPrompt = aiPrompt,
                aiModelHint = aiHint,
            )
        }

        val defaultGrade = when (mood) {
            MusicMood.DOCUMENTARY -> ColorGrade.WARM_DOC
            MusicMood.MYSTERY -> ColorGrade.DARK_THRILLER
            MusicMood.EMOTIONAL -> ColorGrade.GOLDEN_FILM
            MusicMood.MODERN -> ColorGrade.CLEAN_MODERN
            MusicMood.EPIC -> if (format == VideoFormat.REEL) ColorGrade.VIRAL_PUNCH else ColorGrade.WARM_DOC
        }

        CutCraftProject(
            topic = cleanTopic,
            format = format,
            mood = mood,
            grade = defaultGrade,
            scenes = scenes,
            music = pickedMusic,
            musicOptions = musicOptions,
        )
    }

    suspend fun searchVisuals(query: String, format: VideoFormat, pexelsKey: String): List<MediaCandidate> =
        withContext(Dispatchers.IO) {
            val out = mutableListOf<MediaCandidate>()
            if (pexelsKey.isNotBlank()) {
                out += searchPexelsPhotos(query, format, pexelsKey, limit = 8)
            }
            out += searchWikipediaImages(query, limit = 10)
            out += searchWikimediaPhotos(query, limit = 8)
            out.distinctBy { it.imageUrl }
        }

    private fun generateScript(topic: String, format: VideoFormat, mood: MusicMood, geminiKey: String): String {
        if (geminiKey.isNotBlank()) {
            try {
                val targetWords = if (format == VideoFormat.REEL) "75-95 words (7-9 short punchy lines)" else "180-230 words (10-12 documentary lines)"
                val prompt = "Write a gripping English ${format.label} voiceover script about '$topic'. Mood: ${mood.label}. Target: $targetWords. Line 1 must be a shocking short hook (<14 words). One clean sentence per line. Spoken words ONLY, no brackets, no markdown, no labels."
                val bodyJson = JSONObject().put(
                    "contents", JSONArray().put(
                        JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt)))
                    )
                )
                val req = Request.Builder()
                    .url("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=$geminiKey")
                    .post(bodyJson.toString().toRequestBody("application/json".toMediaType()))
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val txt = JSONObject(resp.body?.string().orEmpty())
                            .getJSONArray("candidates").getJSONObject(0)
                            .getJSONObject("content").getJSONArray("parts")
                            .getJSONObject(0).getString("text").trim()
                        if (txt.split(Regex("\\s+")).size >= 20) return txt
                    }
                }
            } catch (_: Exception) {
            }
        }

        val t = topic.trim().trimEnd('.', '!', '?')
        return if (format == VideoFormat.REEL) {
            listOf(
                "Everyone thinks they understand $t. They are completely wrong.",
                "Look closer at what really happened right beneath the surface.",
                "At first, everything looked calm and totally unstoppable.",
                "Then one overlooked mistake quietly cracked the entire foundation.",
                "Within moments, pressure built faster than anyone could stop it.",
                "Stop and picture how fragile that single moment really was.",
                "The truth is simple: history rarely shifts from one giant shock.",
                "It turns on small silent choices — and $t proves it.",
            ).joinToString("\n")
        } else {
            listOf(
                "Everyone thinks they know the story behind $t. They do not.",
                "For decades, the surface version sounded simple, neat, and easy to believe.",
                "When you look closer at the real timeline, a very different picture appears.",
                "Before anything collapses or transforms, it always looks invincible from outside.",
                "People trusted the old pattern because yesterday looked just like tomorrow.",
                "Then came the first quiet crack — small enough to ignore on a busy morning.",
                "By the time warning signs turned impossible to hide, momentum had taken over.",
                "Take a second to pause and imagine standing inside that exact turning point.",
                "That is why this story still matters today, long after the headlines faded.",
                "Once you see the real pattern inside $t, you start spotting it everywhere.",
            ).joinToString("\n")
        }
    }

    private fun searchWikipediaImages(query: String, limit: Int): List<MediaCandidate> {
        val list = mutableListOf<MediaCandidate>()
        try {
            val q = URLEncoder.encode(query, "UTF-8")
            val url = "https://en.wikipedia.org/w/api.php?action=query&generator=search&gsrsearch=$q&gsrlimit=$limit&prop=pageimages&piprop=thumbnail&pithumbsize=1080&format=json"
            val req = Request.Builder().url(url).header("User-Agent", userAgent).build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                val pages = JSONObject(resp.body?.string().orEmpty()).optJSONObject("query")?.optJSONObject("pages") ?: return emptyList()
                val keys = pages.keys()
                while (keys.hasNext()) {
                    val p = pages.getJSONObject(keys.next())
                    val th = p.optJSONObject("thumbnail") ?: continue
                    val src = th.optString("source").substringBefore("?")
                    val w = th.optInt("width", 0)
                    if (src.isEmpty() || w < 350) continue
                    if (src.contains("upload.wikimedia.org")) continue
                    val low = src.lowercase()
                    if (listOf(".svg", ".gif", "icon", "logo", "flag_of").any { low.contains(it) }) continue
                    list += MediaCandidate(
                        title = p.optString("title").take(60),
                        source = "Wikipedia HD",
                        imageUrl = src,
                    )
                }
            }
        } catch (_: Exception) {
        }
        return list
    }

    private fun searchWikimediaPhotos(query: String, limit: Int): List<MediaCandidate> {
        val list = mutableListOf<MediaCandidate>()
        try {
            val q = URLEncoder.encode("$query filetype:bitmap", "UTF-8")
            val url = "https://commons.wikimedia.org/w/api.php?action=query&generator=search&gsrsearch=$q&gsrnamespace=6&gsrlimit=${limit + 6}&prop=imageinfo&iiprop=url|mime|size&iiurlwidth=1080&format=json"
            val req = Request.Builder().url(url).header("User-Agent", userAgent).build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                val pages = JSONObject(resp.body?.string().orEmpty()).optJSONObject("query")?.optJSONObject("pages") ?: return emptyList()
                val keys = pages.keys()
                while (keys.hasNext()) {
                    val p = pages.getJSONObject(keys.next())
                    val ii = p.optJSONArray("imageinfo")?.optJSONObject(0) ?: continue
                    val mime = ii.optString("mime")
                    if (mime != "image/jpeg" && mime != "image/png" && mime != "image/webp") continue
                    val src = ii.optString("thumburl", ii.optString("url")).substringBefore("?")
                    if (src.isEmpty() || src.contains("upload.wikimedia.org")) continue
                    list += MediaCandidate(
                        title = p.optString("title").removePrefix("File:").take(60),
                        source = "Wikimedia Photo",
                        imageUrl = src,
                    )
                    if (list.size >= limit) break
                }
            }
        } catch (_: Exception) {
        }
        return list
    }

    private fun searchPexelsPhotos(query: String, format: VideoFormat, apiKey: String, limit: Int): List<MediaCandidate> {
        val list = mutableListOf<MediaCandidate>()
        try {
            val orient = if (format == VideoFormat.REEL) "portrait" else "landscape"
            val q = URLEncoder.encode(query, "UTF-8")
            val url = "https://api.pexels.com/v1/search?query=$q&orientation=$orient&per_page=$limit"
            val req = Request.Builder().url(url).header("Authorization", apiKey).build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                val photos = JSONObject(resp.body?.string().orEmpty()).optJSONArray("photos") ?: return emptyList()
                for (i in 0 until photos.length()) {
                    val ph = photos.getJSONObject(i)
                    val src = ph.optJSONObject("src")?.optString("large2x").orEmpty()
                        .ifEmpty { ph.optJSONObject("src")?.optString("large").orEmpty() }
                    if (src.isNotEmpty()) {
                        list += MediaCandidate(
                            title = ph.optString("alt").ifEmpty { "Pexels HD" }.take(60),
                            source = "Pexels HD",
                            imageUrl = src,
                        )
                    }
                }
            }
        } catch (_: Exception) {
        }
        return list
    }

    suspend fun searchMusic(mood: MusicMood, limit: Int = 10): List<MusicTrack> = withContext(Dispatchers.IO) {
        val catalog = loadIncompetechCatalog() ?: return@withContext emptyList()
        val scored = mutableListOf<Pair<Int, JSONObject>>()
        for (i in 0 until catalog.length()) {
            val obj = catalog.getJSONObject(i)
            val fn = obj.optString("filename")
            if (!fn.lowercase().endsWith(".mp3")) continue
            val hay = "${obj.optString("title")} ${obj.optString("feel")} ${obj.optString("description")} ${obj.optString("instruments")}".lowercase()
            var score = 0
            for (kw in mood.keywords) {
                if (hay.contains(kw)) score += 3
            }
            if (score > 0) scored += score to obj
        }
        scored.sortByDescending { it.first }
        scored.take(limit).map { (_, t) ->
            val fn = t.getString("filename")
            val enc = URLEncoder.encode(fn, "UTF-8").replace("+", "%20")
            val title = t.optString("title", fn)
            MusicTrack(
                id = md5(fn).take(10),
                title = title,
                filename = fn,
                length = t.optString("length", "02:30"),
                bpm = t.optString("bpm", "—").ifEmpty { "—" },
                feel = t.optString("feel", "Cinematic").ifEmpty { "Cinematic" },
                streamUrl = "https://incompetech.com/music/royalty-free/mp3-royaltyfree/$enc",
                credit = "\"$title\" Kevin MacLeod (incompetech.com) — Licensed under Creative Commons: By Attribution 4.0",
            )
        }
    }

    private fun loadIncompetechCatalog(): JSONArray? {
        try {
            val fresh = catalogFile.exists() && (System.currentTimeMillis() - catalogFile.lastModified()) < 7L * 86400_000L
            if (fresh) return JSONArray(catalogFile.readText())
            val req = Request.Builder()
                .url("https://incompetech.com/music/royalty-free/pieces.json")
                .header("User-Agent", userAgent)
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val body = resp.body?.string().orEmpty()
                    if (body.startsWith("[")) {
                        catalogFile.writeText(body)
                        return JSONArray(body)
                    }
                }
            }
        } catch (_: Exception) {
        }
        return if (catalogFile.exists()) runCatching { JSONArray(catalogFile.readText()) }.getOrNull() else null
    }

    suspend fun downloadToCache(url: String, ext: String): File? = withContext(Dispatchers.IO) {
        if (url.isBlank()) return@withContext null
        val dest = File(cacheDir, "c_${md5(url).take(14)}.$ext")
        if (dest.exists() && dest.length() > 4000L) return@withContext dest
        try {
            val req = Request.Builder().url(url).header("User-Agent", userAgent).build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext null
                val bytes = resp.body?.bytes() ?: return@withContext null
                if (bytes.size < 2000) return@withContext null
                dest.writeBytes(bytes)
                return@withContext dest
            }
        } catch (_: Exception) {
            return@withContext null
        }
    }

    private fun extractKeywords(text: String): String {
        val stop = setOf("the","and","that","this","with","from","into","your","what","when","they","were","have","been","most","very","just","actually","about","here","only","once","over","next","will","look","like","than","them","there","every","even","before","after","people","never","still","right","first","everyone","thinks","know","completely","wrong")
        return text.replace(Regex("[^a-zA-Z0-9\\s]"), " ")
            .lowercase().split(Regex("\\s+"))
            .filter { it.length > 3 && it !in stop }
            .distinct().take(3).joinToString(" ").ifEmpty { "history documentary" }
    }

    private fun md5(input: String): String {
        val bytes = MessageDigest.getInstance("MD5").digest(input.toByteArray())
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
