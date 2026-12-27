package app.companion

import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import org.json.JSONArray

/** A model you can download with one tap. Sizes are approximate. */
data class CatalogEntry(
    val title: String,
    val description: String,
    val repoId: String,
    val fileName: String,
    val approxSize: String,
) {
    val url: String get() = HuggingFace.fileUrl(repoId, fileName)
}

val CATALOG = listOf(
    CatalogEntry(
        "Llama 3.2 1B Instruct",
        "Small and quick. Good for everyday chat.",
        "bartowski/Llama-3.2-1B-Instruct-GGUF",
        "Llama-3.2-1B-Instruct-Q4_K_M.gguf",
        "about 0.8 GB",
    ),
    CatalogEntry(
        "Llama 3.2 3B Instruct",
        "Larger and more capable. Still runs on 8 GB phones.",
        "bartowski/Llama-3.2-3B-Instruct-GGUF",
        "Llama-3.2-3B-Instruct-Q4_K_M.gguf",
        "about 2.0 GB",
    ),
    CatalogEntry(
        "Qwen 2.5 1.5B Instruct",
        "Small model with good multilingual chat.",
        "bartowski/Qwen2.5-1.5B-Instruct-GGUF",
        "Qwen2.5-1.5B-Instruct-Q4_K_M.gguf",
        "about 1.1 GB",
    ),
    CatalogEntry(
        "Qwen 2.5 3B Instruct",
        "Stronger reasoning at 3B.",
        "bartowski/Qwen2.5-3B-Instruct-GGUF",
        "Qwen2.5-3B-Instruct-Q4_K_M.gguf",
        "about 2.0 GB",
    ),
    CatalogEntry(
        "Qwen 3 1.7B",
        "Recent small model from the Qwen 3 family.",
        "unsloth/Qwen3-1.7B-GGUF",
        "Qwen3-1.7B-Q4_K_M.gguf",
        "about 1.1 GB",
    ),
    CatalogEntry(
        "Gemma 3 1B IT",
        "Google's small chat model.",
        "unsloth/gemma-3-1b-it-GGUF",
        "gemma-3-1b-it-Q4_K_M.gguf",
        "about 0.8 GB",
    ),
    CatalogEntry(
        "Phi-3 Mini 4K Instruct",
        "Microsoft's 3.8B model. Slower on most phones.",
        "microsoft/Phi-3-mini-4k-instruct-gguf",
        "Phi-3-mini-4k-instruct-q4.gguf",
        "about 2.2 GB",
    ),
)

data class RemoteRepo(val id: String, val downloads: Int)

data class RemoteFile(val repoId: String, val path: String, val sizeBytes: Long)

/** Reads the public Hugging Face API. Only used when you search or download. */
object HuggingFace {
    fun fileUrl(repoId: String, path: String): String =
        "https://huggingface.co/$repoId/resolve/main/$path"

    fun search(query: String): List<RemoteRepo> {
        val q = URLEncoder.encode(query, "UTF-8")
        val json = JSONArray(getText("https://huggingface.co/api/models?search=$q&filter=gguf&sort=downloads&direction=-1&limit=25"))
        return (0 until json.length()).map {
            val o = json.getJSONObject(it)
            RemoteRepo(o.getString("id"), o.optInt("downloads", 0))
        }
    }

    fun ggufFiles(repoId: String): List<RemoteFile> {
        val json = JSONArray(getText("https://huggingface.co/api/models/$repoId/tree/main"))
        return (0 until json.length())
            .map { json.getJSONObject(it) }
            .filter { it.optString("type") == "file" && it.optString("path").endsWith(".gguf", ignoreCase = true) }
            .map { RemoteFile(repoId, it.getString("path"), it.optLong("size", 0L)) }
    }

    private fun getText(url: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 30_000
        try {
            if (conn.responseCode !in 200..299) error("Hugging Face answered ${conn.responseCode}")
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }
}
