package com.example.media

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.FileProvider
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import androidx.core.graphics.toColorInt
import androidx.core.graphics.withSave
import androidx.core.graphics.withTranslation
import com.example.data.model.CoverConfig
import com.example.data.model.SubtitleSegment
import com.example.data.model.VideoMetadataInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sin

object MediaEngine {

    suspend fun extractVideoMetadata(context: Context, uri: Uri): VideoMetadataInfo =
        withContext(Dispatchers.IO) {
            var displayName = "video.mp4"
            var fileSizeBytes = 0L
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0) displayName = cursor.getString(nameIdx) ?: displayName
                    if (sizeIdx >= 0) fileSizeBytes = cursor.getLong(sizeIdx)
                }
            }

            val retriever = MediaMetadataRetriever()
            var width = 720
            var height = 1280
            var durationMs = 60_000L
            var bitrate = 2_500_000
            var mime = "video/mp4"
            try {
                retriever.setDataSource(context, uri)
                val rawW = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 720
                val rawH = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 1280
                val rot = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                if (rot == 90 || rot == 270) {
                    width = rawH
                    height = rawW
                } else {
                    width = rawW
                    height = rawH
                }
                durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 60_000L
                bitrate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toIntOrNull() ?: 2_500_000
                mime = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE) ?: "video/mp4"
            } catch (_: Exception) {
                // Keep safe defaults if metadata is unavailable
            } finally {
                try {
                    retriever.release()
                } catch (_: Exception) {
                }
            }

            VideoMetadataInfo(
                displayName = displayName,
                uriString = uri.toString(),
                width = width,
                height = height,
                durationMs = durationMs.coerceAtLeast(1000L),
                fileSizeBytes = fileSizeBytes,
                mimeType = mime,
                bitrateBps = bitrate,
                isSampleDemo = false
            )
        }

    suspend fun extractVideoFrames(
        context: Context,
        uri: Uri,
        frameCount: Int = 6
    ): List<Pair<Long, Bitmap>> = withContext(Dispatchers.IO) {
        val frames = mutableListOf<Pair<Long, Bitmap>>()
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 10_000L
            val step = (durationMs / frameCount.coerceAtLeast(1)).coerceAtLeast(500L)
            for (i in 0 until frameCount) {
                val timeMs = (i * step + step / 3).coerceAtMost((durationMs - 200L).coerceAtLeast(0L))
                val bmp = retriever.getFrameAtTime(timeMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                if (bmp != null) {
                    val scale = min(480f / bmp.width.coerceAtLeast(1), 480f / bmp.height.coerceAtLeast(1)).coerceAtMost(1f)
                    val scaled = bmp.scale(
                        (bmp.width * scale).toInt().coerceAtLeast(1),
                        (bmp.height * scale).toInt().coerceAtLeast(1),
                        true
                    )
                    if (scaled !== bmp) bmp.recycle()
                    frames.add(timeMs to scaled)
                }
            }
        } catch (_: Exception) {
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
            }
        }
        frames
    }

    suspend fun generateWaveformPeaks(context: Context, uri: Uri?, barCount: Int = 44): List<Float> =
        withContext(Dispatchers.IO) {
            if (uri != null) {
                try {
                    val extractor = MediaExtractor()
                    extractor.setDataSource(context, uri, null)
                    var audioTrack = -1
                    for (i in 0 until extractor.trackCount) {
                        val format = extractor.getTrackFormat(i)
                        val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                        if (mime.startsWith("audio/")) {
                            audioTrack = i
                            break
                        }
                    }
                    if (audioTrack >= 0) {
                        extractor.selectTrack(audioTrack)
                        val buf = ByteBuffer.allocate(16 * 1024)
                        val samples = mutableListOf<Float>()
                        var steps = 0
                        while (steps < 200) {
                            val size = extractor.readSampleData(buf, 0)
                            if (size < 0) break
                            var sum = 0.0
                            for (b in 0 until min(size, 512)) {
                                sum += abs(buf.get(b).toInt())
                            }
                            samples.add(((sum / min(size, 512).coerceAtLeast(1)) / 90.0).toFloat().coerceIn(0.14f, 1.0f))
                            buf.clear()
                            extractor.advance()
                            steps++
                        }
                        extractor.release()
                        if (samples.isNotEmpty()) {
                            return@withContext List(barCount) { idx ->
                                val pos = (idx * samples.size) / barCount
                                samples[pos.coerceIn(0, samples.lastIndex)]
                            }
                        }
                    } else {
                        extractor.release()
                    }
                } catch (_: Exception) {
                }
            }
            List(barCount) { i ->
                (0.28f + 0.62f * abs(sin(i * 0.55f)) * (0.65f + 0.35f * sin(i * 1.3f))).coerceIn(0.15f, 1.0f)
            }
        }

    /**
     * Real lossless MP4 splitting using MediaExtractor + MediaMuxer.
     * Saves each clip into Movies/MyaRecap via MediaStore.
     */
    suspend fun splitVideoLossless(
        context: Context,
        sourceUri: Uri,
        segmentDurationSec: Int,
        totalDurationMs: Long,
        onProgress: (Float, String) -> Unit
    ): List<String> = withContext(Dispatchers.IO) {
        val tempFile = copyUriToCache(context, sourceUri, "split_source.mp4")
            ?: return@withContext emptyList()
        val savedNames = mutableListOf<String>()
        val segMs = segmentDurationSec.coerceAtLeast(5) * 1000L
        val numParts = ((totalDurationMs + segMs - 1) / segMs).toInt().coerceIn(1, 20)
        val baseStamp = System.currentTimeMillis() / 1000

        try {
            for (part in 0 until numParts) {
                val startUs = part * segMs * 1000L
                val endUs = ((part + 1) * segMs * 1000L).coerceAtMost(totalDurationMs * 1000L)
                onProgress(part.toFloat() / numParts, "Splitting part ${part + 1}/$numParts...")
                val outCache = File(context.cacheDir, "myarecap_part_${part + 1}.mp4")
                if (outCache.exists()) outCache.delete()

                val wroteOk = try {
                    remuxRange(tempFile, outCache, startUs, endUs)
                } catch (_: Exception) {
                    false
                }
                if (wroteOk && outCache.exists() && outCache.length() > 0L) {
                    val fileName = "MyaRecap_${baseStamp}_part${part + 1}.mp4"
                    val uri = saveFileToMediaStore(
                        context = context,
                        sourceFile = outCache,
                        displayName = fileName,
                        mimeType = "video/mp4",
                        relativePath = "${Environment.DIRECTORY_MOVIES}/MyaRecap"
                    )
                    if (uri != null) savedNames.add(fileName)
                }
                outCache.delete()
            }
            onProgress(1f, "Completed ${savedNames.size} clips")
        } finally {
            tempFile.delete()
        }
        savedNames
    }

    /**
     * Real lossless audio track extraction using MediaExtractor + MediaMuxer.
     */
    /**
     * Extracts the audio track to a cache .m4a file and returns it for
     * speech-to-text upload. Caller owns the returned file.
     */
    suspend fun extractAudioToCacheFile(
        context: Context,
        sourceUri: Uri
    ): File? = withContext(Dispatchers.IO) {
        val tempIn = copyUriToCache(context, sourceUri, "stt_src.mp4") ?: return@withContext null
        val tempOut = File(context.cacheDir, "stt_audio.m4a")
        if (tempOut.exists()) tempOut.delete()
        var extractor: MediaExtractor? = null
        var muxer: MediaMuxer? = null
        try {
            extractor = MediaExtractor()
            extractor.setDataSource(tempIn.absolutePath)
            var audioIdx = -1
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                if (fmt.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/")) {
                    audioIdx = i
                    break
                }
            }
            if (audioIdx < 0) return@withContext null
            extractor.selectTrack(audioIdx)
            val format = extractor.getTrackFormat(audioIdx)
            muxer = MediaMuxer(tempOut.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val muxTrack = muxer.addTrack(format)
            muxer.start()
            val buffer = ByteBuffer.allocate(512 * 1024)
            val info = MediaCodec.BufferInfo()
            while (true) {
                info.offset = 0
                info.size = extractor.readSampleData(buffer, 0)
                if (info.size < 0) break
                info.presentationTimeUs = extractor.sampleTime
                info.flags = mapSampleFlagsToCodecFlags(extractor.sampleFlags)
                muxer.writeSampleData(muxTrack, buffer, info)
                extractor.advance()
            }
            muxer.stop()
            if (tempOut.exists() && tempOut.length() > 0L) tempOut else null
        } catch (_: Exception) {
            null
        } finally {
            try { extractor?.release() } catch (_: Exception) {}
            try { muxer?.release() } catch (_: Exception) {}
            tempIn.delete()
        }
    }

    suspend fun extractAudioTrackLossless(
        context: Context,
        sourceUri: Uri,
        displayBaseName: String
    ): String? = withContext(Dispatchers.IO) {
        val tempIn = copyUriToCache(context, sourceUri, "audio_src.mp4") ?: return@withContext null
        val tempOut = File(context.cacheDir, "extracted_audio.m4a")
        if (tempOut.exists()) tempOut.delete()
        var extractor: MediaExtractor? = null
        var muxer: MediaMuxer? = null
        try {
            extractor = MediaExtractor()
            extractor.setDataSource(tempIn.absolutePath)
            var audioIdx = -1
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                if (fmt.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/")) {
                    audioIdx = i
                    break
                }
            }
            if (audioIdx < 0) return@withContext null
            extractor.selectTrack(audioIdx)
            val format = extractor.getTrackFormat(audioIdx)
            muxer = MediaMuxer(tempOut.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val muxTrack = muxer.addTrack(format)
            muxer.start()

            val buffer = ByteBuffer.allocate(512 * 1024)
            val info = MediaCodec.BufferInfo()
            while (true) {
                info.offset = 0
                info.size = extractor.readSampleData(buffer, 0)
                if (info.size < 0) break
                info.presentationTimeUs = extractor.sampleTime
                info.flags = mapSampleFlagsToCodecFlags(extractor.sampleFlags)
                muxer.writeSampleData(muxTrack, buffer, info)
                extractor.advance()
            }
            muxer.stop()
            val outName = "${displayBaseName.substringBeforeLast('.')}_audio.m4a"
            val saved = saveFileToMediaStore(
                context,
                tempOut,
                outName,
                "audio/mp4",
                "${Environment.DIRECTORY_MUSIC}/MyaRecap"
            )
            if (saved != null) outName else null
        } catch (_: Exception) {
            null
        } finally {
            try {
                extractor?.release()
            } catch (_: Exception) {
            }
            try {
                muxer?.release()
            } catch (_: Exception) {
            }
            tempIn.delete()
            tempOut.delete()
        }
    }

    suspend fun exportSrtToDocuments(
        context: Context,
        srtContent: String,
        fileName: String
    ): String? = withContext(Dispatchers.IO) {
        val safeName = if (fileName.endsWith(".srt")) fileName else "$fileName.srt"
        val cacheFile = File(context.cacheDir, safeName)
        cacheFile.writeText(srtContent, Charsets.UTF_8)
        val uri = saveFileToMediaStore(
            context = context,
            sourceFile = cacheFile,
            displayName = safeName,
            mimeType = "application/x-subrip",
            relativePath = "${Environment.DIRECTORY_DOCUMENTS}/MyaRecap"
        )
        if (uri != null) "Documents/MyaRecap/$safeName" else null
    }

    suspend fun exportCoverPng(
        context: Context,
        bitmap: Bitmap,
        fileName: String
    ): String? = withContext(Dispatchers.IO) {
        val safeName = if (fileName.endsWith(".png")) fileName else "$fileName.png"
        val cacheFile = File(context.cacheDir, safeName)
        FileOutputStream(cacheFile).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        val uri = saveFileToMediaStore(
            context = context,
            sourceFile = cacheFile,
            displayName = safeName,
            mimeType = "image/png",
            relativePath = "${Environment.DIRECTORY_PICTURES}/MyaRecap"
        )
        if (uri != null) "Pictures/MyaRecap/$safeName" else null
    }

    suspend fun exportVideoPackageToGallery(
        context: Context,
        sourceUri: Uri?,
        baseName: String,
        segments: List<SubtitleSegment>,
        onProgress: (Int, String) -> Unit
    ): Pair<String?, String?> = withContext(Dispatchers.IO) {
        val srtText = SrtUtils.generateSrt(segments, useTranslated = true)
        onProgress(20, "Generating Myanmar SRT subtitles...")
        val srtPath = exportSrtToDocuments(context, srtText, "${baseName}.srt")

        var videoPath: String? = null
        if (sourceUri != null) {
            onProgress(45, "Packaging MP4 into Gallery / MyaRecap...")
            val cacheCopy = copyUriToCache(context, sourceUri, "${baseName}.mp4")
            if (cacheCopy != null) {
                onProgress(80, "Saving to MediaStore (Movies/MyaRecap)...")
                val savedUri = saveFileToMediaStore(
                    context = context,
                    sourceFile = cacheCopy,
                    displayName = "${baseName}.mp4",
                    mimeType = "video/mp4",
                    relativePath = "${Environment.DIRECTORY_MOVIES}/MyaRecap"
                )
                if (savedUri != null) {
                    videoPath = "Gallery / MyaRecap/${baseName}.mp4"
                }
                cacheCopy.delete()
            }
        }
        onProgress(100, "Complete!")
        videoPath to srtPath
    }

    fun renderCoverBitmap(
        sourceFrame: Bitmap?,
        coverConfig: CoverConfig
    ): Bitmap {
        val w = 720
        val h = when (coverConfig.aspectRatio.label) {
            "16:9" -> 405
            "1:1" -> 720
            "3:4" -> 960
            else -> 1280
        }
        val out = createBitmap(w, h)
        val canvas = Canvas(out)
        canvas.drawColor("#0B0C0E".toColorInt())

        val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { isFilterBitmap = true }
        val photoTop = h * 0.25f
        val photoBottom = h * 0.87f
        val photoRect = RectF(w * 0.06f, photoTop, w * 0.94f, photoBottom)

        if (coverConfig.useAccentBorder) {
            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 6f
                color = "#FBBF24".toColorInt()
            }
            canvas.drawRoundRect(RectF(20f, 20f, w - 20f, h - 20f), 32f, 32f, borderPaint)
        }

        if (sourceFrame != null) {
            canvas.withSave {
                val clipPath = android.graphics.Path().apply {
                    addRoundRect(photoRect, 28f, 28f, android.graphics.Path.Direction.CW)
                }
                clipPath(clipPath)
                val srcRatio = sourceFrame.width.toFloat() / sourceFrame.height.coerceAtLeast(1)
                val dstRatio = photoRect.width() / photoRect.height()
                val drawRect = if (srcRatio > dstRatio) {
                    val drawW = photoRect.height() * srcRatio
                    val dx = (drawW - photoRect.width()) / 2f
                    RectF(photoRect.left - dx, photoRect.top, photoRect.right + dx, photoRect.bottom)
                } else {
                    val drawH = photoRect.width() / srcRatio
                    val dy = (drawH - photoRect.height()) / 2f
                    RectF(photoRect.left, photoRect.top - dy, photoRect.right, photoRect.bottom + dy)
                }
                drawBitmap(sourceFrame, null, drawRect, framePaint)
            }
        } else {
            val grad = Paint().apply {
                shader = LinearGradient(
                    0f, photoTop, 0f, photoBottom,
                    "#1D3338".toColorInt(), "#14161A".toColorInt(), Shader.TileMode.CLAMP
                )
            }
            canvas.drawRoundRect(photoRect, 28f, 28f, grad)
        }

        // Headline
        val headlinePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = "#FDE047".toColorInt()
            textSize = 42f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        drawCenteredTextBlock(canvas, coverConfig.headline, headlinePaint, w * 0.08f, h * 0.06f, (w * 0.84f).toInt())

        // Highlight subtitle pill
        val highlightPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 30f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        drawCenteredTextBlock(canvas, coverConfig.highlight, highlightPaint, w * 0.08f, h * 0.16f, (w * 0.84f).toInt())

        // Footer
        val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = "#DDF26B".toColorInt()
            textSize = 24f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        canvas.drawText(coverConfig.footer, w / 2f, h * 0.93f, footerPaint)

        return out
    }

    private fun drawCenteredTextBlock(
        canvas: Canvas,
        text: String,
        paint: TextPaint,
        left: Float,
        top: Float,
        maxWidth: Int
    ) {
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, maxWidth)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setMaxLines(2)
            .build()
        canvas.withTranslation(left, top) {
            layout.draw(this)
        }
    }

    private fun mapSampleFlagsToCodecFlags(sampleFlags: Int): Int {
        var codecFlags = 0
        if ((sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
            codecFlags = codecFlags or MediaCodec.BUFFER_FLAG_KEY_FRAME
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            (sampleFlags and MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME) != 0
        ) {
            codecFlags = codecFlags or MediaCodec.BUFFER_FLAG_PARTIAL_FRAME
        }
        return codecFlags
    }

    private fun remuxRange(sourceFile: File, outputFile: File, startUs: Long, endUs: Long): Boolean {
        val extractor = MediaExtractor()
        extractor.setDataSource(sourceFile.absolutePath)
        val muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val trackMap = mutableMapOf<Int, Int>()
        var wroteAny = false
        try {
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("video/") || mime.startsWith("audio/")) {
                    extractor.selectTrack(i)
                    trackMap[i] = muxer.addTrack(fmt)
                }
            }
            if (trackMap.isEmpty()) return false
            muxer.start()
            extractor.seekTo(startUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            val buffer = ByteBuffer.allocate(1024 * 1024)
            val info = MediaCodec.BufferInfo()
            while (true) {
                val trackIndex = extractor.sampleTrackIndex
                if (trackIndex < 0) break
                val sampleTime = extractor.sampleTime
                if (sampleTime > endUs) break
                val dstTrack = trackMap[trackIndex]
                if (dstTrack != null) {
                    info.offset = 0
                    info.size = extractor.readSampleData(buffer, 0)
                    if (info.size < 0) break
                    info.presentationTimeUs = (sampleTime - startUs).coerceAtLeast(0L)
                    info.flags = mapSampleFlagsToCodecFlags(extractor.sampleFlags)
                    muxer.writeSampleData(dstTrack, buffer, info)
                    wroteAny = true
                }
                extractor.advance()
            }
            if (wroteAny) muxer.stop()
            return wroteAny
        } finally {
            try {
                extractor.release()
            } catch (_: Exception) {
            }
            try {
                muxer.release()
            } catch (_: Exception) {
            }
        }
    }

    private fun copyUriToCache(context: Context, uri: Uri, fileName: String): File? {
        return try {
            val out = File(context.cacheDir, fileName)
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(out).use { output -> input.copyTo(output) }
            }
            if (out.exists() && out.length() > 0L) out else null
        } catch (_: Exception) {
            null
        }
    }

    private fun saveFileToMediaStore(
        context: Context,
        sourceFile: File,
        displayName: String,
        mimeType: String,
        relativePath: String
    ): Uri? {
        return try {
            val collection = when {
                mimeType.startsWith("video/") -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                } else MediaStore.Video.Media.EXTERNAL_CONTENT_URI

                mimeType.startsWith("image/") -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                } else MediaStore.Images.Media.EXTERNAL_CONTENT_URI

                mimeType.startsWith("audio/") -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                } else MediaStore.Audio.Media.EXTERNAL_CONTENT_URI

                else -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                } else MediaStore.Files.getContentUri("external")
            }

            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
            }
            val uri = context.contentResolver.insert(collection, values) ?: return null
            context.contentResolver.openOutputStream(uri)?.use { out ->
                sourceFile.inputStream().use { input -> input.copyTo(out) }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                context.contentResolver.update(uri, values, null, null)
            }
            uri
        } catch (_: Exception) {
            null
        }
    }

    fun getAvailableStorageGb(): String {
        return try {
            val stat = StatFs(Environment.getDataDirectory().path)
            val bytes = stat.availableBlocksLong * stat.blockSizeLong
            val gb = bytes / (1024.0 * 1024.0 * 1024.0)
            "%.1f GB".format(gb)
        } catch (_: Exception) {
            "N/A"
        }
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "—"
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1.0) "%.1f MB".format(mb) else "${bytes / 1024} KB"
    }

    fun shareText(context: Context, text: String, chooserTitle: String = "Share caption") {
        runCatching {
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, text)
            }
            context.startActivity(Intent.createChooser(intent, chooserTitle))
        }
    }

    fun shareSrtFile(context: Context, srtContent: String, fileName: String) {
        runCatching {
            val safeName = if (fileName.endsWith(".srt")) fileName else "$fileName.srt"
            val file = File(context.cacheDir, safeName)
            file.writeText(srtContent, Charsets.UTF_8)
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "application/x-subrip"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(intent, "Share SRT File"))
        }
    }
}
