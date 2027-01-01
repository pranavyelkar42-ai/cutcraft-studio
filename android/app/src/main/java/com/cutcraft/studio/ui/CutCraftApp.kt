package com.cutcraft.studio.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import com.cutcraft.studio.data.MediaRepository
import com.cutcraft.studio.data.PrefsStore
import com.cutcraft.studio.engine.ExportOutput
import com.cutcraft.studio.engine.VideoExporter
import com.cutcraft.studio.engine.VoiceHelper
import com.cutcraft.studio.model.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun CutCraftApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val prefs = remember { PrefsStore(context) }
    val repo = remember { MediaRepository(context) }
    val exporter = remember { VideoExporter(context, repo) }
    val voiceHelper = remember { VoiceHelper(context) }

    var musicPlayer by remember { mutableStateOf<MediaPlayer?>(null) }
    var isMusicPlaying by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        onDispose {
            voiceHelper.release()
            runCatching { musicPlayer?.release() }
        }
    }

    var activeStep by remember { mutableIntStateOf(1) }
    var format by remember { mutableStateOf(VideoFormat.REEL) }
    var mood by remember { mutableStateOf(MusicMood.DOCUMENTARY) }
    var topic by remember { mutableStateOf(prefs.lastTopic) }
    var customScript by remember { mutableStateOf("") }

    var isBuilding by remember { mutableStateOf(false) }
    var buildStatus by remember { mutableStateOf("") }
    var project by remember { mutableStateOf<CutCraftProject?>(null) }
    var activeSceneIdx by remember { mutableIntStateOf(0) }
    var isPlayingPreview by remember { mutableStateOf(false) }
    var recordingSceneId by remember { mutableStateOf<String?>(null) }

    // Export state
    var isExporting by remember { mutableStateOf(false) }
    var exportProgress by remember { mutableFloatStateOf(0f) }
    var exportStatus by remember { mutableStateOf("") }
    var exportOutput by remember { mutableStateOf<ExportOutput?>(null) }

    // Dialog states
    var showKeysDialog by remember { mutableStateOf(false) }
    var showMusicDialog by remember { mutableStateOf(false) }
    var swapSceneIdx by remember { mutableStateOf<Int?>(null) }
    var aiPromptScene by remember { mutableStateOf<SceneItem?>(null) }

    // Mic permission launcher
    var pendingRecordSceneIdx by remember { mutableStateOf<Int?>(null) }
    val micPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val idx = pendingRecordSceneIdx
        pendingRecordSceneIdx = null
        if (granted && idx != null) {
            val sc = project?.scenes?.getOrNull(idx) ?: return@rememberLauncherForActivityResult
            if (voiceHelper.startRecording(sc.id) != null) {
                recordingSceneId = sc.id
                toast(context, "Recording ${sc.id} — tap Stop when done")
            }
        } else {
            toast(context, "Mic permission needed to record voiceover")
        }
    }

    fun stopMusic() {
        runCatching { musicPlayer?.stop(); musicPlayer?.release() }
        musicPlayer = null
        isMusicPlaying = false
    }

    fun startMusic(track: MusicTrack, vol: Float) {
        stopMusic()
        scope.launch {
            val file = repo.downloadToCache(track.streamUrl, "mp3")
            if (file == null) {
                toast(context, "Could not load track right now")
                return@launch
            }
            runCatching {
                musicPlayer = MediaPlayer().apply {
                    setDataSource(file.absolutePath)
                    isLooping = true
                    setVolume(vol, vol)
                    prepare()
                    start()
                }
                isMusicPlaying = true
            }
        }
    }

    fun stopAllPlayback() {
        isPlayingPreview = false
        voiceHelper.stopSpeech()
        voiceHelper.stopAudio()
        stopMusic()
    }

    // Preview autoplay loop
    LaunchedEffect(isPlayingPreview, activeSceneIdx, project) {
        val proj = project ?: return@LaunchedEffect
        if (!isPlayingPreview) return@LaunchedEffect
        val sc = proj.scenes.getOrNull(activeSceneIdx) ?: run {
            stopAllPlayback()
            return@LaunchedEffect
        }
        // Play recorded mic take if user recorded one, else natural on-device English voice
        if (sc.recordedAudioPath != null) {
            voiceHelper.playAudioFile(sc.recordedAudioPath)
        } else {
            voiceHelper.speakPreview(sc.text)
        }
        delay((sc.durationSec * 1000).toLong().coerceAtLeast(1800L))
        if (!isPlayingPreview) return@LaunchedEffect
        if (activeSceneIdx + 1 < proj.scenes.size) {
            activeSceneIdx += 1
        } else {
            stopAllPlayback()
            activeSceneIdx = 0
        }
    }

    Scaffold(
        containerColor = StudioBg,
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(StudioSurface)
                    .statusBarsPadding()
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Brush.linearGradient(listOf(Color(0xFF3B82F6), Color(0xFF0EA5E9)))),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("CC", color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp)
                        }
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text("CutCraft Studio", color = StudioText, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            Text("v2 Native · Gallery MP4 Export", color = StudioMuted, fontSize = 11.sp)
                        }
                    }
                    OutlinedButton(
                        onClick = { showKeysDialog = true },
                        border = BorderStroke(1.dp, StudioBorder),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(Icons.Rounded.Key, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("Free Keys", fontSize = 12.sp)
                    }
                }

                Spacer(Modifier.height(10.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(1 to "1. Create", 2 to "2. Preview", 3 to "3. Export").forEach { (step, label) ->
                        val enabled = step == 1 || project != null
                        val active = activeStep == step
                        Button(
                            onClick = {
                                if (step != 2) stopAllPlayback()
                                activeStep = step
                            },
                            enabled = enabled,
                            modifier = Modifier.weight(1f).height(38.dp),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(0.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (active) StudioAccent else StudioCard,
                                contentColor = if (active) Color.White else StudioMuted,
                                disabledContainerColor = StudioCard.copy(alpha = 0.45f),
                                disabledContentColor = StudioMuted.copy(alpha = 0.45f)
                            )
                        ) {
                            Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        }
                    }
                }
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .navigationBarsPadding()
        ) {
            when (activeStep) {
                1 -> CreateScreen(
                    format = format,
                    onFormat = { format = it },
                    mood = mood,
                    onMood = { mood = it },
                    topic = topic,
                    onTopic = { topic = it },
                    customScript = customScript,
                    onCustomScript = { customScript = it },
                    isBuilding = isBuilding,
                    status = buildStatus,
                    onBuild = {
                        if (topic.isBlank()) {
                            toast(context, "Enter a video topic first")
                            return@CreateScreen
                        }
                        prefs.lastTopic = topic
                        isBuilding = true
                        exportOutput = null
                        scope.launch {
                            try {
                                val built = repo.buildProject(
                                    topic = topic,
                                    format = format,
                                    mood = mood,
                                    customScript = customScript,
                                    geminiKey = prefs.geminiKey,
                                    pexelsKey = prefs.pexelsKey,
                                    onStatus = { buildStatus = it }
                                )
                                project = built
                                activeSceneIdx = 0
                                buildStatus = ""
                                activeStep = 2
                                toast(context, "Built ${built.scenes.size} scenes!")
                            } catch (e: Exception) {
                                buildStatus = "Error: ${e.message ?: "Check internet"}"
                            } finally {
                                isBuilding = false
                            }
                        }
                    }
                )

                2 -> project?.let { proj ->
                    PreviewScreen(
                        project = proj,
                        activeSceneIdx = activeSceneIdx,
                        isPlaying = isPlayingPreview,
                        isMusicPlaying = isMusicPlaying,
                        recordingSceneId = recordingSceneId,
                        onSelectScene = {
                            stopAllPlayback()
                            activeSceneIdx = it
                        },
                        onPrev = {
                            stopAllPlayback()
                            activeSceneIdx = (activeSceneIdx - 1).coerceAtLeast(0)
                        },
                        onNext = {
                            stopAllPlayback()
                            activeSceneIdx = (activeSceneIdx + 1).coerceAtMost(proj.scenes.lastIndex)
                        },
                        onTogglePlay = {
                            if (isPlayingPreview) {
                                stopAllPlayback()
                            } else {
                                isPlayingPreview = true
                                proj.music?.let { startMusic(it, proj.musicVolume * 0.72f) }
                            }
                        },
                        onSelectGrade = { project = proj.copy(grade = it) },
                        onToggleMusicPreview = {
                            val m = proj.music ?: return@PreviewScreen
                            if (isMusicPlaying) stopMusic() else startMusic(m, proj.musicVolume)
                        },
                        onMusicVol = { v ->
                            project = proj.copy(musicVolume = v)
                            runCatching { musicPlayer?.setVolume(v, v) }
                        },
                        onOpenMusicPicker = { showMusicDialog = true },
                        onCopyCredit = {
                            proj.music?.credit?.let { copyToClipboard(context, it, "Music credit copied!") }
                        },
                        onUpdateText = { idx, newTxt ->
                            val updated = proj.scenes.toMutableList()
                            updated[idx] = updated[idx].copy(text = newTxt)
                            project = proj.copy(scenes = updated)
                        },
                        onCycleMotion = { idx ->
                            val updated = proj.scenes.toMutableList()
                            val vals = MotionStyle.entries
                            val next = vals[(vals.indexOf(updated[idx].motion) + 1) % vals.size]
                            updated[idx] = updated[idx].copy(motion = next)
                            project = proj.copy(scenes = updated)
                        },
                        onAdjustDuration = { idx, delta ->
                            val updated = proj.scenes.toMutableList()
                            val sc = updated[idx]
                            updated[idx] = sc.copy(durationSec = (sc.durationSec + delta).coerceIn(1.5f, 12f))
                            project = proj.copy(scenes = updated)
                        },
                        onSwapVisual = { swapSceneIdx = it },
                        onShowAiPrompt = { aiPromptScene = proj.scenes[it] },
                        onToggleRecord = { idx ->
                            val sc = proj.scenes[idx]
                            if (recordingSceneId == sc.id) {
                                val file = voiceHelper.stopRecording()
                                recordingSceneId = null
                                if (file != null) {
                                    val updated = proj.scenes.toMutableList()
                                    updated[idx] = sc.copy(recordedAudioPath = file.absolutePath)
                                    project = proj.copy(scenes = updated)
                                    toast(context, "Voice saved for ${sc.id}!")
                                }
                            } else {
                                val hasPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                                if (hasPerm) {
                                    if (voiceHelper.startRecording(sc.id) != null) {
                                        recordingSceneId = sc.id
                                        toast(context, "Recording ${sc.id}...")
                                    }
                                } else {
                                    pendingRecordSceneIdx = idx
                                    micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            }
                        },
                        onPlaySceneVoice = { idx ->
                            val sc = proj.scenes[idx]
                            stopAllPlayback()
                            activeSceneIdx = idx
                            if (sc.recordedAudioPath != null) voiceHelper.playAudioFile(sc.recordedAudioPath)
                            else voiceHelper.speakPreview(sc.text)
                        },
                        onGoExport = {
                            stopAllPlayback()
                            activeStep = 3
                        }
                    )
                }

                3 -> project?.let { proj ->
                    ExportScreen(
                        project = proj,
                        isExporting = isExporting,
                        progress = exportProgress,
                        status = exportStatus,
                        output = exportOutput,
                        onRender = {
                            stopAllPlayback()
                            isExporting = true
                            exportOutput = null
                            scope.launch {
                                try {
                                    val res = exporter.export(proj) { p, msg ->
                                        exportProgress = p
                                        exportStatus = msg
                                    }
                                    exportOutput = res
                                    toast(context, "Saved MP4 to Movies/CutCraft!")
                                } catch (e: Exception) {
                                    exportStatus = "Export failed: ${e.message}"
                                } finally {
                                    isExporting = false
                                }
                            }
                        },
                        onShareFile = { file, mime ->
                            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                            val intent = Intent(Intent.ACTION_SEND).apply {
                                type = mime
                                putExtra(Intent.EXTRA_STREAM, uri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(Intent.createChooser(intent, "Share from CutCraft"))
                        },
                        onCopyCredit = {
                            proj.music?.credit?.let { copyToClipboard(context, it, "Music credit copied!") }
                        }
                    )
                }
            }
        }
    }

    // ---------- OPTIONAL FREE KEYS DIALOG ----------
    if (showKeysDialog) {
        var pKey by remember { mutableStateOf(prefs.pexelsKey) }
        var gKey by remember { mutableStateOf(prefs.geminiKey) }
        Dialog(onDismissRequest = { showKeysDialog = false }) {
            Surface(shape = RoundedCornerShape(16.dp), color = StudioSurface, border = BorderStroke(1.dp, StudioBorder)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Optional Free API Keys", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = StudioText)
                    Text("CutCraft already works for $0 with no keys. Add these only for 4K Pexels stock photos or unlimited Gemini scripts.", fontSize = 12.sp, color = StudioMuted)
                    OutlinedTextField(
                        value = pKey, onValueChange = { pKey = it },
                        label = { Text("Pexels Key (pexels.com/api)") },
                        singleLine = true, visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = gKey, onValueChange = { gKey = it },
                        label = { Text("Gemini Key (aistudio.google.com)") },
                        singleLine = true, visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = { showKeysDialog = false }) { Text("Cancel") }
                        Button(onClick = {
                            prefs.pexelsKey = pKey
                            prefs.geminiKey = gKey
                            showKeysDialog = false
                            toast(context, "Saved privately on phone!")
                        }) { Text("Save") }
                    }
                }
            }
        }
    }

    // ---------- MUSIC PICKER DIALOG ----------
    if (showMusicDialog && project != null) {
        val proj = project!!
        Dialog(onDismissRequest = { showMusicDialog = false }) {
            Surface(shape = RoundedCornerShape(16.dp), color = StudioSurface, border = BorderStroke(1.dp, StudioBorder)) {
                Column(Modifier.padding(16.dp).heightIn(max = 460.dp)) {
                    Text("Choose Royalty-Free Track", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = StudioText)
                    Text("incompetech.com — free for YouTube w/ credit", fontSize = 12.sp, color = StudioMuted)
                    Spacer(Modifier.height(10.dp))
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        proj.musicOptions.forEach { t ->
                            val sel = proj.music?.id == t.id
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (sel) StudioAccent.copy(alpha = 0.16f) else StudioCard,
                                border = BorderStroke(1.dp, if (sel) StudioAccent else StudioBorder),
                                modifier = Modifier.fillMaxWidth().clickable {
                                    project = proj.copy(music = t)
                                    startMusic(t, proj.musicVolume)
                                    showMusicDialog = false
                                    toast(context, "Music: ${t.title}")
                                }
                            ) {
                                Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                    Column(Modifier.weight(1f)) {
                                        Text(t.title, color = StudioText, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("${t.feel} · ${t.bpm} BPM · ${t.length}", color = StudioMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    if (sel) Icon(Icons.Rounded.Check, null, tint = StudioAccent)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // ---------- SWAP VISUAL DIALOG ----------
    if (swapSceneIdx != null && project != null) {
        val idx = swapSceneIdx!!
        val proj = project!!
        var query by remember(idx) { mutableStateOf(proj.scenes[idx].searchQuery) }
        var items by remember { mutableStateOf<List<MediaCandidate>>(emptyList()) }
        var loading by remember { mutableStateOf(false) }

        LaunchedEffect(idx) {
            loading = true
            items = repo.searchVisuals(query, proj.format, prefs.pexelsKey)
            loading = false
        }

        Dialog(onDismissRequest = { swapSceneIdx = null }) {
            Surface(shape = RoundedCornerShape(16.dp), color = StudioSurface, border = BorderStroke(1.dp, StudioBorder)) {
                Column(Modifier.padding(14.dp).fillMaxWidth().heightIn(max = 520.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Swap Scene ${idx + 1} Visual", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = StudioText)
                        IconButton(onClick = { swapSceneIdx = null }) { Icon(Icons.Rounded.Close, null, tint = StudioMuted) }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = query, onValueChange = { query = it },
                            placeholder = { Text("Search real photos...") },
                            singleLine = true, modifier = Modifier.weight(1f)
                        )
                        Button(onClick = {
                            scope.launch {
                                loading = true
                                items = repo.searchVisuals(query, proj.format, prefs.pexelsKey)
                                loading = false
                            }
                        }, shape = RoundedCornerShape(10.dp)) { Text("Go") }
                    }
                    Spacer(Modifier.height(10.dp))
                    if (loading) {
                        Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = StudioAccent)
                        }
                    } else {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(2),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.heightIn(max = 360.dp)
                        ) {
                            items(items) { cand ->
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = StudioCard,
                                    border = BorderStroke(1.dp, StudioBorder),
                                    modifier = Modifier.clickable {
                                        val updated = proj.scenes.toMutableList()
                                        updated[idx] = updated[idx].copy(
                                            imageUrl = cand.imageUrl,
                                            imageTitle = cand.title,
                                            imageSource = cand.source,
                                        )
                                        project = proj.copy(scenes = updated)
                                        swapSceneIdx = null
                                        toast(context, "Updated Scene ${idx + 1}!")
                                    }
                                ) {
                                    Column {
                                        AsyncImage(
                                            model = cand.imageUrl,
                                            contentDescription = cand.title,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxWidth().height(98.dp)
                                        )
                                        Text(
                                            cand.title,
                                            color = StudioMuted,
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(6.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // ---------- AI VIDEO PROMPT DIALOG ----------
    aiPromptScene?.let { sc ->
        Dialog(onDismissRequest = { aiPromptScene = null }) {
            Surface(shape = RoundedCornerShape(16.dp), color = StudioSurface, border = BorderStroke(1.dp, StudioBorder)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("AI Video Prompt · ${sc.id}", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = StudioText)
                    Surface(shape = RoundedCornerShape(8.dp), color = StudioCard, border = BorderStroke(1.dp, StudioBorder)) {
                        Text("Best $0 model right now:\n${sc.aiModelHint}", fontSize = 12.sp, color = StudioWarn, modifier = Modifier.padding(10.dp))
                    }
                    Surface(shape = RoundedCornerShape(8.dp), color = StudioBg, border = BorderStroke(1.dp, StudioBorder)) {
                        Text(sc.aiPrompt, fontSize = 12.sp, color = StudioText, modifier = Modifier.padding(10.dp))
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = { aiPromptScene = null }) { Text("Close") }
                        Button(onClick = {
                            copyToClipboard(context, sc.aiPrompt, "AI video prompt copied!")
                            aiPromptScene = null
                        }) { Text("Copy Prompt") }
                    }
                }
            }
        }
    }
}

@Composable
private fun CreateScreen(
    format: VideoFormat,
    onFormat: (VideoFormat) -> Unit,
    mood: MusicMood,
    onMood: (MusicMood) -> Unit,
    topic: String,
    onTopic: (String) -> Unit,
    customScript: String,
    onCustomScript: (String) -> Unit,
    isBuilding: Boolean,
    status: String,
    onBuild: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Surface(shape = RoundedCornerShape(14.dp), color = StudioSurface, border = BorderStroke(1.dp, StudioBorder)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Make a Real Video on Android", color = StudioText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text("Real HD visuals, real royalty-free MP3 music, Ken Burns motion, color grading, captions, and MP4 export straight to your Gallery — 100% free.", color = StudioMuted, fontSize = 13.sp)

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    VideoFormat.entries.forEach { f ->
                        val active = format == f
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (active) StudioAccent.copy(alpha = 0.16f) else StudioBg,
                            border = BorderStroke(1.dp, if (active) StudioAccent else StudioBorder),
                            modifier = Modifier.weight(1f).clickable { onFormat(f) }
                        ) {
                            Column(Modifier.padding(vertical = 11.dp, horizontal = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(f.label, color = StudioText, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                                Text(f.ratioLabel, color = StudioMuted, fontSize = 11.sp)
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = topic, onValueChange = onTopic,
                    label = { Text("What is your video about?") },
                    placeholder = { Text("e.g., Apollo 11 moon landing") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("Apollo 11 moon landing", "Colosseum Rome", "Deep ocean whales", "Taj Mahal history").forEach { chip ->
                        SuggestionChip(onClick = { onTopic(chip) }, label = { Text(chip, fontSize = 12.sp) })
                    }
                }

                Text("Music Vibe", color = StudioMuted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    MusicMood.entries.forEach { m ->
                        FilterChip(
                            selected = mood == m,
                            onClick = { onMood(m) },
                            label = { Text(m.label, fontSize = 12.sp) }
                        )
                    }
                }

                OutlinedTextField(
                    value = customScript, onValueChange = onCustomScript,
                    label = { Text("Optional: Paste your own script") },
                    placeholder = { Text("Leave blank to auto-write a hook-first script") },
                    minLines = 3, maxLines = 5,
                    modifier = Modifier.fillMaxWidth()
                )

                Button(
                    onClick = onBuild,
                    enabled = !isBuilding,
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    if (isBuilding) {
                        CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(10.dp))
                        Text("Building...", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    } else {
                        Icon(Icons.Rounded.AutoAwesome, null, modifier = Modifier.size(19.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Build My Real Video", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    }
                }

                if (status.isNotBlank()) {
                    Text(status, color = if (status.startsWith("Error")) Color(0xFFFCA5A5) else Color(0xFF93C5FD), fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
private fun PreviewScreen(
    project: CutCraftProject,
    activeSceneIdx: Int,
    isPlaying: Boolean,
    isMusicPlaying: Boolean,
    recordingSceneId: String?,
    onSelectScene: (Int) -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onTogglePlay: () -> Unit,
    onSelectGrade: (ColorGrade) -> Unit,
    onToggleMusicPreview: () -> Unit,
    onMusicVol: (Float) -> Unit,
    onOpenMusicPicker: () -> Unit,
    onCopyCredit: () -> Unit,
    onUpdateText: (Int, String) -> Unit,
    onCycleMotion: (Int) -> Unit,
    onAdjustDuration: (Int, Float) -> Unit,
    onSwapVisual: (Int) -> Unit,
    onShowAiPrompt: (Int) -> Unit,
    onToggleRecord: (Int) -> Unit,
    onPlaySceneVoice: (Int) -> Unit,
    onGoExport: () -> Unit,
) {
    val activeScene = project.scenes.getOrNull(activeSceneIdx) ?: return
    val isPortrait = project.format == VideoFormat.REEL

    val animScale by animateFloatAsState(
        targetValue = if (isPlaying) {
            when (activeScene.motion) {
                MotionStyle.ZOOM_IN -> 1.14f
                MotionStyle.ZOOM_OUT -> 1.0f
                MotionStyle.PAN_RIGHT -> 1.12f
                MotionStyle.HOLD -> 1.06f
            }
        } else 1.03f,
        animationSpec = tween((activeScene.durationSec * 1000).toInt().coerceAtLeast(1000), easing = LinearEasing),
        label = "kb_scale"
    )

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Preview Stage Card
        item {
            Surface(shape = RoundedCornerShape(14.dp), color = StudioSurface, border = BorderStroke(1.dp, StudioBorder)) {
                Column(Modifier.padding(14.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(
                        modifier = Modifier
                            .then(if (isPortrait) Modifier.width(220.dp).aspectRatio(9f / 16f) else Modifier.fillMaxWidth().aspectRatio(16f / 9f))
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color.Black)
                            .border(1.dp, StudioBorder, RoundedCornerShape(14.dp))
                    ) {
                        AsyncImage(
                            model = activeScene.imageUrl,
                            contentDescription = activeScene.imageTitle,
                            contentScale = ContentScale.Crop,
                            colorFilter = ColorFilter.colorMatrix(androidx.compose.ui.graphics.ColorMatrix(project.grade.toColorMatrix().array)),
                            modifier = Modifier.fillMaxSize().graphicsLayer {
                                scaleX = animScale
                                scaleY = animScale
                            }
                        )
                        Box(
                            Modifier.fillMaxSize().background(
                                Brush.verticalGradient(listOf(Color.Black.copy(0.28f), Color.Transparent, Color.Black.copy(0.70f)))
                            )
                        )
                        Row(Modifier.fillMaxWidth().padding(10.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Surface(color = Color.Black.copy(0.6f), shape = RoundedCornerShape(6.dp)) {
                                Text("${activeSceneIdx + 1}/${project.scenes.size} · ${"%.1f".format(activeScene.durationSec)}s", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp))
                            }
                            Surface(
                                color = if (activeScene.paceTag == "HOOK") StudioWarn else if (activeScene.paceTag == "HOLD") StudioAccent else Color.Black.copy(0.6f),
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Text(activeScene.paceTag, color = if (activeScene.paceTag == "HOOK") Color.Black else Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp))
                            }
                        }
                        Box(Modifier.align(Alignment.BottomCenter).padding(horizontal = 12.dp, vertical = 14.dp)) {
                            Surface(color = Color.Black.copy(0.65f), shape = RoundedCornerShape(8.dp)) {
                                Text(
                                    activeScene.text,
                                    color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(onClick = onPrev, contentPadding = PaddingValues(horizontal = 10.dp)) {
                            Icon(Icons.Rounded.SkipPrevious, null, modifier = Modifier.size(18.dp))
                        }
                        Button(onClick = onTogglePlay, shape = RoundedCornerShape(10.dp)) {
                            Icon(if (isPlaying) Icons.Rounded.Stop else Icons.Rounded.PlayArrow, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(if (isPlaying) "Stop" else "Play Full", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        }
                        OutlinedButton(onClick = onNext, contentPadding = PaddingValues(horizontal = 10.dp)) {
                            Icon(Icons.Rounded.SkipNext, null, modifier = Modifier.size(18.dp))
                        }
                        OutlinedButton(
                            onClick = onGoExport,
                            border = BorderStroke(1.dp, StudioSuccess),
                            contentPadding = PaddingValues(horizontal = 10.dp)
                        ) {
                            Text("Export →", color = StudioSuccess, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }

                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ColorGrade.entries.forEach { g ->
                            FilterChip(
                                selected = project.grade == g,
                                onClick = { onSelectGrade(g) },
                                label = { Text(g.label, fontSize = 11.sp) }
                            )
                        }
                    }
                }
            }
        }

        // Music Bar Card
        item {
            Surface(shape = RoundedCornerShape(14.dp), color = StudioSurface, border = BorderStroke(1.dp, StudioBorder)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(Modifier.weight(1f)) {
                            Text(project.music?.title ?: "No music track", color = StudioText, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${project.music?.feel ?: ""} · ${project.music?.bpm ?: "—"} BPM (incompetech.com)", color = StudioMuted, fontSize = 11.sp)
                        }
                        FilledTonalButton(onClick = onToggleMusicPreview, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                            Icon(if (isMusicPlaying) Icons.Rounded.Pause else Icons.Rounded.MusicNote, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(if (isMusicPlaying) "Pause" else "Hear", fontSize = 12.sp)
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Vol", color = StudioMuted, fontSize = 11.sp)
                        Slider(value = project.musicVolume, onValueChange = onMusicVol, valueRange = 0f..0.6f, modifier = Modifier.weight(1f))
                        TextButton(onClick = onOpenMusicPicker) { Text("Change", fontSize = 12.sp) }
                        TextButton(onClick = onCopyCredit) { Text("Credit", fontSize = 12.sp) }
                    }
                }
            }
        }

        // Scene cards
        itemsIndexed(project.scenes) { idx, sc ->
            val isRec = recordingSceneId == sc.id
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = StudioCard,
                border = BorderStroke(1.dp, if (idx == activeSceneIdx) StudioAccent else StudioBorder)
            ) {
                Column(Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
                        AsyncImage(
                            model = sc.imageUrl,
                            contentDescription = sc.imageTitle,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(width = 74.dp, height = 96.dp)
                                .clip(RoundedCornerShape(9.dp))
                                .background(Color.Black)
                                .clickable { onSelectScene(idx) }
                        )
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(sc.id, color = StudioText, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                Text("· ${"%.1f".format(sc.durationSec)}s · ${sc.paceTag}", color = StudioMuted, fontSize = 11.sp)
                                if (sc.recordedAudioPath != null) Text("🎙", fontSize = 11.sp)
                            }
                            OutlinedTextField(
                                value = sc.text,
                                onValueChange = { onUpdateText(idx, it) },
                                textStyle = LocalTextStyle.current.copy(fontSize = 12.sp),
                                minLines = 2, maxLines = 4,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }

                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilledTonalButton(onClick = { onSwapVisual(idx) }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp), modifier = Modifier.height(34.dp)) {
                            Text("Swap Photo", fontSize = 11.sp)
                        }
                        FilledTonalButton(onClick = { onShowAiPrompt(idx) }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp), modifier = Modifier.height(34.dp)) {
                            Text("AI Prompt", fontSize = 11.sp)
                        }
                        FilledTonalButton(
                            onClick = { onToggleRecord(idx) },
                            colors = if (isRec) ButtonDefaults.filledTonalButtonColors(containerColor = Color(0xFFDC2626), contentColor = Color.White) else ButtonDefaults.filledTonalButtonColors(),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.height(34.dp)
                        ) {
                            Text(if (isRec) "Stop Rec" else "Mic VO", fontSize = 11.sp)
                        }
                        OutlinedButton(onClick = { onPlaySceneVoice(idx) }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp), modifier = Modifier.height(34.dp)) {
                            Text("Hear", fontSize = 11.sp)
                        }
                        OutlinedButton(onClick = { onCycleMotion(idx) }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp), modifier = Modifier.height(34.dp)) {
                            Text(sc.motion.label, fontSize = 11.sp)
                        }
                        OutlinedButton(onClick = { onAdjustDuration(idx, -0.5f) }, contentPadding = PaddingValues(horizontal = 8.dp), modifier = Modifier.height(34.dp)) { Text("-0.5s", fontSize = 11.sp) }
                        OutlinedButton(onClick = { onAdjustDuration(idx, 0.5f) }, contentPadding = PaddingValues(horizontal = 8.dp), modifier = Modifier.height(34.dp)) { Text("+0.5s", fontSize = 11.sp) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExportScreen(
    project: CutCraftProject,
    isExporting: Boolean,
    progress: Float,
    status: String,
    output: ExportOutput?,
    onRender: () -> Unit,
    onShareFile: (java.io.File, String) -> Unit,
    onCopyCredit: () -> Unit,
) {
    val totalSec = project.scenes.sumOf { it.durationSec.toDouble() }
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Surface(shape = RoundedCornerShape(14.dp), color = StudioSurface, border = BorderStroke(1.dp, StudioBorder)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Export Real MP4 to Gallery", color = StudioText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text("Renders hardware-accelerated H.264 video directly on your Android phone with smooth Ken Burns motion, color grade, fade dips, centered captions, and real royalty-free music via Media3.", color = StudioMuted, fontSize = 13.sp)

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatTile("Scenes", "${project.scenes.size}", Modifier.weight(1f))
                    StatTile("Length", "${"%.1f".format(totalSec)}s", Modifier.weight(1f))
                    StatTile("Size", project.format.ratioLabel, Modifier.weight(1f))
                }
                StatTile("Color Grade · Music", "${project.grade.label} · ${project.music?.title ?: "None"}", Modifier.fillMaxWidth())

                Button(
                    onClick = onRender,
                    enabled = !isExporting,
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Rounded.MovieCreation, null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (isExporting) "Rendering MP4..." else "Render MP4 to Gallery", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }

                if (isExporting || status.isNotBlank()) {
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)))
                    Text(status, color = StudioMuted, fontSize = 12.sp)
                }

                output?.let { res ->
                    Surface(shape = RoundedCornerShape(12.dp), color = StudioSuccess.copy(alpha = 0.14f), border = BorderStroke(1.dp, StudioSuccess)) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Saved to Gallery (Movies/CutCraft/)!", color = StudioSuccess, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Text("${"%.1f".format(res.durationSec)}s · ${"%.2f".format(res.sizeMb)} MB · H.264 MP4", color = StudioText, fontSize = 12.sp)
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { onShareFile(res.mp4File, "video/mp4") }, modifier = Modifier.weight(1f)) {
                                    Text("Share MP4", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                                OutlinedButton(onClick = { onShareFile(res.srtFile, "text/plain") }, modifier = Modifier.weight(1f)) {
                                    Text("Share .SRT", fontSize = 12.sp)
                                }
                            }
                            TextButton(onClick = onCopyCredit) {
                                Text("Copy YouTube Music Credit", fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatTile(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(modifier = modifier, shape = RoundedCornerShape(10.dp), color = StudioBg, border = BorderStroke(1.dp, StudioBorder)) {
        Column(Modifier.padding(10.dp)) {
            Text(label, color = StudioMuted, fontSize = 11.sp)
            Text(value, color = StudioText, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

private fun copyToClipboard(context: Context, text: String, msg: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("CutCraft", text))
    toast(context, msg)
}

private fun toast(context: Context, msg: String) {
    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
}
