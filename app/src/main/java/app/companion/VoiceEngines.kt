package app.companion

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.GeneratedAudio
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig

/**
 * Listens: turns recorded speech into text with a Whisper model.
 * newDetector() gives a voice detector that cuts the microphone audio into utterances.
 */
class Ears(whisper: List<String>, private val detectorModel: String) {
    private val recognizer = OfflineRecognizer(
        config = OfflineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
            modelConfig = OfflineModelConfig(
                whisper = OfflineWhisperModelConfig(
                    encoder = whisper[0],
                    decoder = whisper[1],
                    language = "en",
                    task = "transcribe",
                ),
                tokens = whisper[2],
                numThreads = 2,
            ),
            decodingMethod = "greedy_search",
        ),
    )

    /** A fresh detector. A pause of about 0.7 s ends an utterance. */
    fun newDetector(): Vad = Vad(
        config = VadModelConfig(
            sileroVadModelConfig = SileroVadModelConfig(
                model = detectorModel,
                threshold = 0.5f,
                minSilenceDuration = 0.7f,
                minSpeechDuration = 0.25f,
                windowSize = 512,
                maxSpeechDuration = 20f,
            ),
            sampleRate = SAMPLE_RATE,
        ),
    )

    fun transcribe(samples: FloatArray): String {
        val stream = recognizer.createStream()
        try {
            stream.acceptWaveform(samples, SAMPLE_RATE)
            recognizer.decode(stream)
            return recognizer.getResult(stream).text
        } finally {
            stream.release()
        }
    }

    fun release() = recognizer.release()

    companion object {
        const val SAMPLE_RATE = 16000
    }
}

/** Where a voice chat is: waiting to hear you, answering, or speaking the reply. */
enum class VoiceChatState { OFF, LOADING, LISTENING, THINKING, SPEAKING }

/** Speaks: generates speech from text with a Piper voice, then plays it on the phone. */
class Narrator(model: String, tokens: String) {
    private val tts = OfflineTts(
        config = OfflineTtsConfig(
            model = OfflineTtsModelConfig(
                vits = OfflineTtsVitsModelConfig(model = model, tokens = tokens),
                numThreads = 2,
            ),
        ),
    )

    fun generate(text: String): GeneratedAudio = tts.generate(text = text, sid = 0, speed = 1.0f)

    /** Plays the audio. Returns early when shouldStop() becomes true. */
    fun play(audio: GeneratedAudio, shouldStop: () -> Boolean) {
        val rate = audio.sampleRate
        // 16-bit PCM is accepted by every Android audio output. Float PCM at this
        // rate gave "Invalid audio buffer size" on some phones.
        val pcm = ShortArray(audio.samples.size) { i ->
            (audio.samples[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort()
        }
        val format = AudioFormat.ENCODING_PCM_16BIT
        val minBuffer = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, format)
        val bufferBytes = maxOf(if (minBuffer > 0) minBuffer else 0, rate)
        val track = AudioTrack(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build(),
            AudioFormat.Builder()
                .setSampleRate(rate)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .setEncoding(format)
                .build(),
            bufferBytes,
            AudioTrack.MODE_STREAM,
            AudioManager.AUDIO_SESSION_ID_GENERATE,
        )
        try {
            check(track.state == AudioTrack.STATE_INITIALIZED) { "the phone's audio output is unavailable" }
            track.play()
            val chunk = maxOf(rate / 10, 1)
            var offset = 0
            while (offset < pcm.size && !shouldStop()) {
                val n = minOf(chunk, pcm.size - offset)
                track.write(pcm, offset, n, AudioTrack.WRITE_BLOCKING)
                offset += n
            }
        } finally {
            track.stop()
            track.release()
        }
    }

    fun release() = tts.release()
}
