package app.companion

import android.content.Context
import java.io.BufferedInputStream
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream

/** A downloadable model for voice chat. Archives are unpacked into their own folder on the phone. */
data class VoiceModel(
    val id: String,
    val title: String,
    val description: String,
    val kind: Kind,
    val url: String,
) {
    enum class Kind { LISTEN, SPEAK, DETECT }
}

/** The models come from the sherpa-onnx project's release pages and run fully on the phone. */
object VoiceModels {
    private const val RELEASES = "https://github.com/k2-fsa/sherpa-onnx/releases/download"

    val all = listOf(
        VoiceModel(
            id = "whisper-tiny-en",
            title = "Whisper tiny (English)",
            description = "Understands what you say. Needed for voice chat.",
            kind = VoiceModel.Kind.LISTEN,
            url = "$RELEASES/asr-models/sherpa-onnx-whisper-tiny.en.tar.bz2",
        ),
        VoiceModel(
            id = "silero-vad",
            title = "Silero voice detector",
            description = "Notices when you start and stop talking. Needed for voice chat.",
            kind = VoiceModel.Kind.DETECT,
            url = "$RELEASES/asr-models/silero_vad.onnx",
        ),
        VoiceModel(
            id = "piper-amy",
            title = "Amy (US English, female)",
            description = "Light and quick. Good on most phones.",
            kind = VoiceModel.Kind.SPEAK,
            url = "$RELEASES/tts-models/vits-piper-en_US-amy-low.tar.bz2",
        ),
        VoiceModel(
            id = "piper-lessac",
            title = "Lessac (US English)",
            description = "Clearer voice. Larger download.",
            kind = VoiceModel.Kind.SPEAK,
            url = "$RELEASES/tts-models/vits-piper-en_US-lessac-medium.tar.bz2",
        ),
        VoiceModel(
            id = "piper-libritts",
            title = "LibriTTS (US English, many speakers)",
            description = "Medium voice model with many speakers. Larger download.",
            kind = VoiceModel.Kind.SPEAK,
            url = "$RELEASES/tts-models/vits-piper-en_US-libritts_r-medium.tar.bz2",
        ),
    )

    fun find(id: String): VoiceModel? = all.find { it.id == id }

    private fun dir(context: Context, model: VoiceModel) = File(context.filesDir, "voices/${model.id}")

    fun isInstalled(context: Context, model: VoiceModel): Boolean =
        File(dir(context, model), ".installed").exists()

    fun installedIds(context: Context): Set<String> =
        all.filter { isInstalled(context, it) }.map { it.id }.toSet()

    /** Finds the first file in a model's folder that matches. */
    private fun file(context: Context, model: VoiceModel, accept: (File) -> Boolean): File? =
        dir(context, model).walkTopDown().firstOrNull { it.isFile && accept(it) }

    /** The Whisper encoder, decoder and token list, if the model is installed. */
    fun whisperFiles(context: Context): List<String>? {
        val model = find("whisper-tiny-en") ?: return null
        if (!isInstalled(context, model)) return null
        val encoder = file(context, model) { it.name.contains("encoder") && it.name.endsWith(".onnx") }
        val decoder = file(context, model) { it.name.contains("decoder") && it.name.endsWith(".onnx") }
        val tokens = file(context, model) { it.name.endsWith("tokens.txt") }
        if (encoder == null || decoder == null || tokens == null) return null
        return listOf(encoder.path, decoder.path, tokens.path)
    }

    /** The voice detector model file, if installed. */
    fun detectorFile(context: Context): String? {
        val model = find("silero-vad") ?: return null
        if (!isInstalled(context, model)) return null
        return file(context, model) { it.name.endsWith(".onnx") }?.path
    }

    /** The model and token files of a Piper voice, if installed. */
    fun piperFiles(context: Context, id: String): List<String>? {
        val model = find(id) ?: return null
        if (!isInstalled(context, model)) return null
        val onnx = file(context, model) { it.name.endsWith(".onnx") }
        val tokens = file(context, model) { it.name.endsWith("tokens.txt") }
        if (onnx == null || tokens == null) return null
        return listOf(onnx.path, tokens.path)
    }

    /**
     * Downloads a model and unpacks it. onProgress gets 0..1, or -1 when the size is unknown.
     * A failed download leaves nothing behind.
     */
    fun install(context: Context, model: VoiceModel, onProgress: (Float) -> Unit) {
        val target = dir(context, model).apply { deleteRecursively(); mkdirs() }
        try {
            val conn = (URL(model.url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 60_000
                instanceFollowRedirects = true
            }
            try {
                if (conn.responseCode !in 200..299) error("server answered ${conn.responseCode}")
                val total = conn.contentLengthLong
                val input = ProgressStream(conn.inputStream) { done ->
                    onProgress(if (total > 0) done.toFloat() / total else -1f)
                }
                if (model.url.endsWith(".tar.bz2")) {
                    unpack(input, target)
                } else {
                    File(target, model.url.substringAfterLast('/')).outputStream().use { input.copyTo(it) }
                }
            } finally {
                conn.disconnect()
            }
            File(target, ".installed").writeText("ok")
        } catch (e: Exception) {
            target.deleteRecursively()
            throw e
        }
    }

    private fun unpack(input: InputStream, target: File) {
        val root = target.canonicalPath + File.separator
        TarArchiveInputStream(BZip2CompressorInputStream(input)).use { tar ->
            generateSequence { tar.nextTarEntry }.forEach { entry ->
                val out = File(target, entry.name).canonicalFile
                // Refuse entries that would land outside the model folder.
                if (!out.path.startsWith(root)) error("unexpected file in the archive")
                if (entry.isDirectory) {
                    out.mkdirs()
                } else {
                    out.parentFile?.mkdirs()
                    out.outputStream().use { tar.copyTo(it) }
                }
            }
        }
    }

    /** Counts the bytes read and reports them every megabyte. */
    private class ProgressStream(stream: InputStream, private val report: (Long) -> Unit) :
        FilterInputStream(BufferedInputStream(stream)) {
        private var done = 0L
        private var lastReport = 0L

        override fun read(): Int {
            val b = super.read()
            if (b >= 0) count(1)
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = super.read(b, off, len)
            if (n > 0) count(n.toLong())
            return n
        }

        private fun count(n: Long) {
            done += n
            if (done - lastReport >= (1 shl 20)) {
                lastReport = done
                report(done)
            }
        }
    }
}
