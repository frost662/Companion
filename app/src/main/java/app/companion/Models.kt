package app.companion

import android.net.Uri

/** A .gguf file in the download folder or app storage. */
data class LocalModel(val name: String, val sizeBytes: Long, val uri: Uri)

fun formatSize(bytes: Long): String = when {
    bytes <= 0 -> "unknown size"
    bytes >= 1L shl 30 -> "%.2f GB".format(bytes / (1L shl 30).toDouble())
    else -> "${bytes shr 20} MB"
}
