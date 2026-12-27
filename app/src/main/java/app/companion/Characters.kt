package app.companion

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import java.util.zip.Inflater
import org.json.JSONObject

/** A character card: who the companion plays and how the chat starts. */
data class Character(
    val id: Long,
    val name: String,
    val description: String = "",
    val personality: String = "",
    val scenario: String = "",
    val firstMessage: String = "",
    val exampleDialogue: String = "",
)

/** Saves character cards and their avatars in app storage. */
class CharacterStore(context: Context) {
    private val dir = File(context.filesDir, "characters").apply { mkdirs() }

    fun newId(): Long = System.currentTimeMillis()

    fun list(): List<Character> = (dir.listFiles() ?: emptyArray())
        .filter { it.name.endsWith(".json") }
        .mapNotNull { file -> runCatching { fromJson(JSONObject(file.readText())) }.getOrNull() }
        .sortedBy { it.name.lowercase() }

    /** Saves a character. A null avatar keeps the avatar already saved. */
    fun save(character: Character, avatarPng: ByteArray?) {
        File(dir, "${character.id}.json").writeText(toJson(character).toString())
        if (avatarPng != null) File(dir, "${character.id}.png").writeBytes(avatarPng)
    }

    fun delete(id: Long) {
        File(dir, "$id.json").delete()
        File(dir, "$id.png").delete()
    }

    fun avatar(id: Long): File? = File(dir, "$id.png").takeIf { it.exists() }

    private fun toJson(c: Character): JSONObject = JSONObject()
        .put("id", c.id)
        .put("name", c.name)
        .put("description", c.description)
        .put("personality", c.personality)
        .put("scenario", c.scenario)
        .put("firstMessage", c.firstMessage)
        .put("exampleDialogue", c.exampleDialogue)

    private fun fromJson(o: JSONObject): Character = Character(
        id = o.getLong("id"),
        name = o.getString("name"),
        description = o.optString("description"),
        personality = o.optString("personality"),
        scenario = o.optString("scenario"),
        firstMessage = o.optString("firstMessage"),
        exampleDialogue = o.optString("exampleDialogue"),
    )
}

/**
 * Reads SillyTavern / TavernAI character cards: JSON files, or PNG images with the card
 * stored in a text chunk named "chara" or "ccv3".
 */
object CardImport {
    private val PNG_SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

    /** Returns the new character, and for PNG cards the image to use as its avatar. */
    fun read(bytes: ByteArray, newId: Long): Pair<Character, ByteArray?> {
        val isPng = bytes.size >= 8 && bytes.copyOfRange(0, 8).contentEquals(PNG_SIGNATURE)
        return if (isPng) {
            val card = readPngCard(bytes) ?: error("this PNG has no character card in it")
            parse(card, newId) to bytes
        } else {
            parse(String(bytes, Charsets.UTF_8), newId) to null
        }
    }

    private fun parse(text: String, newId: Long): Character {
        val trimmed = text.trim()
        // Cards inside PNGs are base64 encoded. JSON files are plain text.
        val json = if (trimmed.startsWith("{")) {
            trimmed
        } else {
            String(Base64.getDecoder().decode(trimmed), Charsets.UTF_8)
        }
        val root = JSONObject(json)
        val d = if (root.has("data")) root.getJSONObject("data") else root
        val name = d.optString("name").trim()
        if (name.isEmpty()) error("the file has no character name")
        return Character(
            id = newId,
            name = name,
            description = d.optString("description"),
            personality = d.optString("personality"),
            scenario = d.optString("scenario"),
            firstMessage = d.optString("first_mes"),
            exampleDialogue = d.optString("mes_example"),
        )
    }

    private fun readPngCard(bytes: ByteArray): String? {
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        buf.position(8)
        var fallback: String? = null
        while (buf.remaining() >= 12) {
            val length = buf.int
            val typeBytes = ByteArray(4)
            buf.get(typeBytes)
            val type = String(typeBytes, Charsets.US_ASCII)
            if (length < 0 || length > buf.remaining() - 4) break
            val data = ByteArray(length)
            buf.get(data)
            buf.int // CRC, not checked
            if (type == "tEXt" || type == "zTXt" || type == "iTXt") {
                val (keyword, text) = decodeText(type, data) ?: continue
                if (keyword == "ccv3") return text
                if (keyword == "chara") fallback = text
            }
            if (type == "IEND") break
        }
        return fallback
    }

    private fun decodeText(type: String, data: ByteArray): Pair<String, String>? {
        val sep = data.nextZero(0)
        if (sep <= 0) return null
        val keyword = String(data, 0, sep, Charsets.ISO_8859_1)
        val rest = data.copyOfRange(sep + 1, data.size)
        val text = when (type) {
            "tEXt" -> String(rest, Charsets.ISO_8859_1)
            "zTXt" -> {
                if (rest.size < 2) return null
                String(inflate(rest.copyOfRange(1, rest.size)), Charsets.ISO_8859_1)
            }
            else -> decodeInternationalText(rest)
        }
        return keyword to text
    }

    private fun decodeInternationalText(rest: ByteArray): String {
        if (rest.size < 2) return ""
        val compressed = rest[0].toInt() == 1
        var pos = rest.nextZero(2) + 1 // skip the language tag
        pos = rest.nextZero(pos) + 1 // skip the translated keyword
        val body = rest.copyOfRange(pos, rest.size)
        return String(if (compressed) inflate(body) else body, Charsets.UTF_8)
    }

    private fun ByteArray.nextZero(from: Int): Int {
        for (i in from until size) {
            if (this[i] == 0.toByte()) return i
        }
        return -1
    }

    private fun inflate(data: ByteArray): ByteArray {
        val inflater = Inflater()
        inflater.setInput(data)
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        try {
            while (!inflater.finished()) {
                val n = inflater.inflate(buffer)
                if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) break
                out.write(buffer, 0, n)
            }
        } finally {
            inflater.end()
        }
        return out.toByteArray()
    }
}

/** Reads an image and returns it as a PNG no larger than 512 pixels on its longest side. */
fun encodeAvatar(context: Context, uri: Uri): ByteArray {
    val original = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
        ?: error("can't open the image")
    val scale = minOf(1f, 512f / maxOf(original.width, original.height))
    val scaled = if (scale < 1f) {
        Bitmap.createScaledBitmap(
            original,
            (original.width * scale).toInt().coerceAtLeast(1),
            (original.height * scale).toInt().coerceAtLeast(1),
            true,
        )
    } else {
        original
    }
    return ByteArrayOutputStream().use { out ->
        scaled.compress(Bitmap.CompressFormat.PNG, 100, out)
        out.toByteArray()
    }
}
