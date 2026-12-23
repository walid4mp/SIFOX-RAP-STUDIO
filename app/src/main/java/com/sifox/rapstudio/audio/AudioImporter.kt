package com.sifox.rapstudio.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.provider.OpenableColumns
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/** Decodes any audio file Android can play (MP3, M4A, OGG, FLAC, WAV...) to a 48 kHz WAV in the project. */
object AudioImporter {
    private const val MAX_SECONDS = 15 * 60L

    fun displayName(ctx: Context, uri: Uri): String = runCatching {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull()?.substringBeforeLast('.')?.take(40) ?: "Audio"

    @Throws(IOException::class)
    fun import(ctx: Context, uri: Uri, out: File) {
        val raw = File.createTempFile("decode", ".pcm", ctx.cacheDir)
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            ex.setDataSource(ctx, uri, null)
            val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true } ?: throw IOException("no audio track")
            ex.selectTrack(track)
            val fmt = ex.getTrackFormat(track)
            var rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE); var ch = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT); var float = false
            val c = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!).also { codec = it }
            c.configure(fmt, null, null, 0); c.start()
            val info = MediaCodec.BufferInfo(); var inDone = false; var outDone = false; var bytes = 0L
            BufferedOutputStream(FileOutputStream(raw), 1 shl 16).use { os ->
                while (!outDone) {
                    if (!inDone) { val i = c.dequeueInputBuffer(10_000); if (i >= 0) {
                        val n = ex.readSampleData(c.getInputBuffer(i)!!, 0)
                        if (n < 0) { c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true }
                        else { c.queueInputBuffer(i, 0, n, ex.sampleTime, 0); ex.advance() } } }
                    val o = c.dequeueOutputBuffer(info, 10_000)
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        val f = c.outputFormat; rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE); ch = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        float = f.containsKey(MediaFormat.KEY_PCM_ENCODING) && f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                    } else if (o >= 0) {
                        val b = ByteArray(info.size); c.getOutputBuffer(o)!!.apply { position(info.offset); get(b) }; os.write(b); bytes += b.size
                        c.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outDone = true
                        if (bytes / (ch * if (float) 4 else 2) / rate > MAX_SECONDS) throw IOException("file longer than 15 minutes")
                    }
                }
            }
            if (!Native.convertPcm(raw.path, rate, ch, float, out.path)) throw IOException("conversion failed")
        } catch (e: IOException) { out.delete(); throw e
        } catch (e: RuntimeException) { out.delete(); throw IOException("unsupported audio file", e)
        } finally { runCatching { codec?.stop() }; codec?.release(); ex.release(); raw.delete() }
    }
}
