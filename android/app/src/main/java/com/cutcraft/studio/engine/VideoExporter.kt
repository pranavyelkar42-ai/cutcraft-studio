package com.cutcraft.studio.engine

import android.content.ContentValues
import android.content.Context
import android.graphics.*
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import com.cutcraft.studio.data.MediaRepository
import com.cutcraft.studio.model.ColorGrade
import com.cutcraft.studio.model.CutCraftProject
import com.cutcraft.studio.model.MotionStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.min

data class ExportOutput(
    val mp4File: File,
    val srtFile: File,
    val galleryUri: Uri?,
    val durationSec: Float,
    val sizeMb: Float,
)

class VideoExporter(
    private val context: Context,
    private val repo: MediaRepository,
) {
    private val exportsDir = File(context.cacheDir, "exports").apply { mkdirs() }

    suspend fun export(
        project: CutCraftProject,
        onProgress: (Float, String) -> Unit,
    ): ExportOutput = withContext(Dispatchers.IO) {
        val width = project.format.width
        val height = project.format.height
        val fps = 24
        val stamp = System.currentTimeMillis()
        val videoOnlyFile = File(exportsDir, "raw_$stamp.mp4")
        val finalMp4 = File(exportsDir, "cutcraft_$stamp.mp4")
        val srtFile = File(exportsDir, "cutcraft_$stamp.srt")

        // 1. Pre-load & crop bitmaps for every scene
        onProgress(0.05f, "Downloading HD visuals...")
        val bitmaps = project.scenes.mapIndexed { idx, sc ->
            onProgress(0.05f + 0.15f * (idx.toFloat() / max(1, project.scenes.size)), "Preparing scene ${idx + 1}/${project.scenes.size}...")
            val downloaded = repo.downloadToCache(sc.imageUrl, "jpg")
            loadAndCoverCrop(downloaded, width, height, sc.text)
        }

        // 2. Encode smooth Ken Burns + Color Grade + Vignette + Fade Dips + Centered Captions via MediaCodec Surface
        onProgress(0.22f, "Rendering H.264 video frames...")
        val totalDurationSec = project.scenes.sumOf { it.durationSec.toDouble() }.toFloat()
        renderVideoOnly(
            project = project,
            bitmaps = bitmaps,
            outFile = videoOnlyFile,
            width = width,
            height = height,
            fps = fps,
            onFrameProgress = { frac ->
                onProgress(0.22f + frac * 0.56f, "Encoding video ${(frac * 100).toInt()}%...")
            }
        )
        bitmaps.forEach { it.recycle() }

        // 3. Mix real Incompetech background music MP3 using Google Media3 Transformer
        val musicFile = project.music?.let {
            onProgress(0.82f, "Adding royalty-free music...")
            repo.downloadToCache(it.streamUrl, "mp3")
        }

        if (musicFile != null && musicFile.exists()) {
            onProgress(0.88f, "Mixing final MP4 with Media3...")
            val muxOk = muxWithMedia3(videoOnlyFile, musicFile, finalMp4, totalDurationSec)
            if (!muxOk || !finalMp4.exists() || finalMp4.length() < 10_000L) {
                videoOnlyFile.copyTo(finalMp4, overwrite = true)
            }
        } else {
            videoOnlyFile.copyTo(finalMp4, overwrite = true)
        }
        videoOnlyFile.delete()

        // 4. Write synced .SRT captions
        srtFile.writeText(buildSrt(project))

        // 5. Save straight to Android Gallery (Movies/CutCraft/)
        onProgress(0.96f, "Saving to Gallery...")
        val galleryUri = saveToGallery(finalMp4, "CutCraft_$stamp.mp4")
        onProgress(1f, "Done!")

        ExportOutput(
            mp4File = finalMp4,
            srtFile = srtFile,
            galleryUri = galleryUri,
            durationSec = totalDurationSec,
            sizeMb = (finalMp4.length() / 1_000_000f),
        )
    }

    private fun renderVideoOnly(
        project: CutCraftProject,
        bitmaps: List<Bitmap>,
        outFile: File,
        width: Int,
        height: Int,
        fps: Int,
        onFrameProgress: (Float) -> Unit,
    ) {
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, if (width > height) 4_200_000 else 3_800_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
        }

        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val inputSurface = encoder.createInputSurface()
        encoder.start()

        val muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var trackIndex = -1
        var muxerStarted = false
        val bufferInfo = MediaCodec.BufferInfo()

        fun drain(endOfStream: Boolean) {
            if (endOfStream) encoder.signalEndOfInputStream()
            while (true) {
                val outIdx = encoder.dequeueOutputBuffer(bufferInfo, 10_000)
                when {
                    outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> if (!endOfStream) return
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        if (muxerStarted) throw IllegalStateException("Format changed twice")
                        trackIndex = muxer.addTrack(encoder.outputFormat)
                        muxer.start()
                        muxerStarted = true
                    }
                    outIdx >= 0 -> {
                        val buf = encoder.getOutputBuffer(outIdx) ?: continue
                        if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                            bufferInfo.size = 0
                        }
                        if (bufferInfo.size != 0 && muxerStarted) {
                            buf.position(bufferInfo.offset)
                            buf.limit(bufferInfo.offset + bufferInfo.size)
                            muxer.writeSampleData(trackIndex, buf, bufferInfo)
                        }
                        encoder.releaseOutputBuffer(outIdx, false)
                        if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                    }
                }
            }
        }

        val grade = project.grade
        val imgPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(grade.toColorMatrix())
        }
        val vignettePaint = Paint().apply {
            shader = RadialGradient(
                width / 2f, height / 2f, max(width, height) * 0.68f,
                Color.TRANSPARENT, Color.argb(grade.vignetteAlpha, 0, 0, 0),
                Shader.TileMode.CLAMP
            )
        }
        val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = if (width < height) 38f else 34f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setShadowLayer(6f, 0f, 2f, Color.argb(210, 0, 0, 0))
        }
        val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(150, 0, 0, 0)
        }
        val fadePaint = Paint()

        val totalFrames = max(1, project.scenes.sumOf { max(12, (it.durationSec * fps).toInt()) })
        var writtenFrames = 0
        val matrix = Matrix()
        val rectF = RectF()
        val maxTextW = (width * 0.84f).toInt()

        try {
            project.scenes.forEachIndexed { idx, scene ->
                val bmp = bitmaps[idx]
                val sceneFrames = max(12, (scene.durationSec * fps).toInt())
                val fadeFrames = max(3, (fps * 0.22f).toInt())

                val captionLayout = StaticLayout.Builder
                    .obtain(scene.text, 0, scene.text.length, textPaint, maxTextW)
                    .setAlignment(Layout.Alignment.ALIGN_CENTER)
                    .setLineSpacing(6f, 1.0f)
                    .setMaxLines(3)
                    .build()

                for (f in 0 until sceneFrames) {
                    val t = f.toFloat() / max(1, sceneFrames - 1)
                    val ease = 1f - (1f - t) * (1f - t) // smooth ease-out physics

                    val scale: Float
                    val dx: Float
                    when (scene.motion) {
                        MotionStyle.ZOOM_IN -> { scale = 1.0f + 0.14f * ease; dx = 0f }
                        MotionStyle.ZOOM_OUT -> { scale = 1.14f - 0.14f * ease; dx = 0f }
                        MotionStyle.PAN_RIGHT -> { scale = 1.14f; dx = (width * 0.05f) * (ease * 2f - 1f) }
                        MotionStyle.HOLD -> { scale = 1.02f + 0.04f * ease; dx = 0f }
                    }

                    val canvas = inputSurface.lockCanvas(null)
                    try {
                        canvas.drawColor(Color.BLACK)
                        matrix.reset()
                        matrix.postTranslate(-bmp.width / 2f, -bmp.height / 2f)
                        matrix.postScale(scale, scale)
                        matrix.postTranslate(width / 2f + dx, height / 2f)
                        canvas.drawBitmap(bmp, matrix, imgPaint)
                        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), vignettePaint)

                        // Centered translucent rounded caption pill in safe zone
                        val capTop = if (width < height) height * 0.72f - captionLayout.height / 2f else height * 0.80f - captionLayout.height / 2f
                        val capLeft = (width - maxTextW) / 2f
                        val padX = 24f
                        val padY = 16f
                        rectF.set(capLeft - padX, capTop - padY, capLeft + maxTextW + padX, capTop + captionLayout.height + padY)
                        canvas.drawRoundRect(rectF, 18f, 18f, boxPaint)
                        canvas.save()
                        canvas.translate(capLeft, capTop)
                        captionLayout.draw(canvas)
                        canvas.restore()

                        // Subtle cinema dip-fade in/out
                        val fadeAlpha = when {
                            f < fadeFrames -> ((1f - f.toFloat() / fadeFrames) * 235).toInt()
                            f > sceneFrames - fadeFrames -> (((f - (sceneFrames - fadeFrames)).toFloat() / fadeFrames) * 235).toInt()
                            else -> 0
                        }
                        if (fadeAlpha > 0) {
                            fadePaint.color = Color.argb(min(255, fadeAlpha), 0, 0, 0)
                            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), fadePaint)
                        }
                    } finally {
                        inputSurface.unlockCanvasAndPost(canvas)
                    }

                    drain(false)
                    writtenFrames++
                    if (writtenFrames % 6 == 0) {
                        onFrameProgress(writtenFrames.toFloat() / totalFrames)
                    }
                }
            }
            drain(true)
        } finally {
            encoder.stop()
            encoder.release()
            inputSurface.release()
            if (muxerStarted) {
                muxer.stop()
            }
            muxer.release()
        }
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    private suspend fun muxWithMedia3(
        videoFile: File,
        musicFile: File,
        outFile: File,
        durationSec: Float,
    ): Boolean = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { cont ->
            try {
                if (outFile.exists()) outFile.delete()
                val durationMs = (durationSec * 1000L).toLong().coerceAtLeast(1000L)

                val videoItem = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(videoFile))).build()
                val musicMediaItem = MediaItem.Builder()
                    .setUri(Uri.fromFile(musicFile))
                    .setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder()
                            .setStartPositionMs(0)
                            .setEndPositionMs(durationMs)
                            .build()
                    )
                    .build()
                val audioItem = EditedMediaItem.Builder(musicMediaItem).setRemoveVideo(true).build()

                val videoSeq = EditedMediaItemSequence(listOf(videoItem))
                val audioSeq = EditedMediaItemSequence(listOf(audioItem))
                val composition = Composition.Builder(listOf(videoSeq, audioSeq)).build()

                val transformer = Transformer.Builder(context)
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            if (cont.isActive) cont.resume(true)
                        }

                        override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                            if (cont.isActive) cont.resume(false)
                        }
                    })
                    .build()

                transformer.start(composition, outFile.absolutePath)
                cont.invokeOnCancellation { transformer.cancel() }
            } catch (_: Exception) {
                if (cont.isActive) cont.resume(false)
            }
        }
    }

    private fun loadAndCoverCrop(file: File?, width: Int, height: Int, fallbackText: String): Bitmap {
        val raw = if (file != null && file.exists()) {
            BitmapFactory.decodeFile(file.absolutePath)
        } else null

        if (raw == null) {
            val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            val p = Paint().apply {
                shader = LinearGradient(0f, 0f, width.toFloat(), height.toFloat(), Color.parseColor("#111827"), Color.parseColor("#1e293b"), Shader.TileMode.CLAMP)
            }
            c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), p)
            return bmp
        }

        val targetRatio = width.toFloat() / height
        val srcRatio = raw.width.toFloat() / raw.height
        val cropRect = if (srcRatio > targetRatio) {
            val cw = (raw.height * targetRatio).toInt()
            val left = (raw.width - cw) / 2
            Rect(left, 0, left + cw, raw.height)
        } else {
            val ch = (raw.width / targetRatio).toInt()
            val top = (raw.height - ch) / 2
            Rect(0, top, raw.width, top + ch)
        }
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawBitmap(raw, cropRect, Rect(0, 0, width, height), Paint(Paint.FILTER_BITMAP_FLAG))
        raw.recycle()
        return out
    }

    private fun buildSrt(project: CutCraftProject): String {
        fun fmt(sec: Float): String {
            var ms = (sec * 1000).toLong().coerceAtLeast(0L)
            val h = ms / 3_600_000; ms %= 3_600_000
            val m = ms / 60_000; ms %= 60_000
            val s = ms / 1000; ms %= 1000
            return "%02d:%02d:%02d,%03d".format(h, m, s, ms)
        }
        val sb = StringBuilder()
        var cursor = 0f
        project.scenes.forEachIndexed { idx, sc ->
            sb.appendLine(idx + 1)
            sb.appendLine("${fmt(cursor)} --> ${fmt(cursor + sc.durationSec)}")
            sb.appendLine(sc.text)
            sb.appendLine()
            cursor += sc.durationSec
        }
        return sb.toString()
    }

    private fun saveToGallery(file: File, displayName: String): Uri? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/CutCraft")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return null
                resolver.openOutputStream(uri)?.use { out ->
                    file.inputStream().use { it.copyTo(out) }
                }
                values.clear()
                values.put(MediaStore.Video.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                uri
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }
}
