package com.cutcraft.studio.engine

import android.content.Context
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import android.speech.tts.TextToSpeech
import java.io.File
import java.util.Locale

class VoiceHelper(private val context: Context) {
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var recorder: MediaRecorder? = null
    private var recordingFile: File? = null
    private var player: MediaPlayer? = null

    init {
        tts = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                ttsReady = true
                pickBestEnglishVoice()
            }
        }
    }

    private fun pickBestEnglishVoice() {
        val engine = tts ?: return
        engine.language = Locale.US
        try {
            val voices = engine.voices?.filter {
                it.locale.language == "en" && (it.locale.country == "US" || it.locale.country == "GB")
            }.orEmpty()
            val best = voices.sortedWith(
                compareByDescending<android.speech.tts.Voice> { it.quality }
                    .thenBy { if (it.name.contains("neural", true) || it.name.contains("wavenet", true)) 0 else 1 }
                    .thenBy { if (it.isNetworkConnectionRequired) 0 else 1 }
            ).firstOrNull()
            if (best != null) engine.voice = best
        } catch (_: Exception) {
        }
        engine.setSpeechRate(0.95f)
        engine.setPitch(0.96f)
    }

    fun speakPreview(text: String) {
        if (!ttsReady) return
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "cc_${System.currentTimeMillis()}")
    }

    fun stopSpeech() {
        tts?.stop()
    }

    fun startRecording(sceneId: String): File? {
        stopRecording()
        stopAudio()
        val out = File(context.filesDir, "media/vo_${sceneId}_${System.currentTimeMillis()}.m4a")
        out.parentFile?.mkdirs()
        return try {
            val rec = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(context)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            rec.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioEncodingBitRate(128_000)
                setAudioSamplingRate(44_100)
                setOutputFile(out.absolutePath)
                prepare()
                start()
            }
            recorder = rec
            recordingFile = out
            out
        } catch (_: Exception) {
            null
        }
    }

    fun stopRecording(): File? {
        val file = recordingFile
        try {
            recorder?.stop()
        } catch (_: Exception) {
        } finally {
            recorder?.release()
            recorder = null
            recordingFile = null
        }
        return if (file != null && file.exists() && file.length() > 1000L) file else null
    }

    fun playAudioFile(path: String, onDone: () -> Unit = {}) {
        stopAudio()
        try {
            player = MediaPlayer().apply {
                setDataSource(path)
                setOnCompletionListener {
                    onDone()
                }
                prepare()
                start()
            }
        } catch (_: Exception) {
            onDone()
        }
    }

    fun stopAudio() {
        try {
            player?.stop()
        } catch (_: Exception) {
        } finally {
            player?.release()
            player = null
        }
    }

    fun release() {
        stopSpeech()
        stopRecording()
        stopAudio()
        tts?.shutdown()
        tts = null
    }
}
