package herz.cronos.utility.download

import android.content.Context
import android.os.Environment
import herz.cronos.utility.util.hasStorageAccess
import java.io.File
import java.io.IOException

/** Where browser and download-manager files are written. */
fun downloadDirectory(context: Context): File {
    if (hasStorageAccess(context)) {
        @Suppress("DEPRECATION")
        val publicDir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Cronos")
        if (publicDir.exists() || runCatching { publicDir.mkdirs() }.getOrDefault(false)) {
            return publicDir
        }
    }
    val appBase = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
        ?: File(context.filesDir, "downloads")
    return File(appBase, "Cronos").apply { mkdirs() }
}

fun downloadDirectoryLabel(context: Context): String =
    if (hasStorageAccess(context)) "Download/Cronos" else "App storage/Download/Cronos"

/** Saves an in-memory payload (used for blob: downloads from the browser). */
@Throws(IOException::class)
fun saveBytesToDownloads(context: Context, bytes: ByteArray, fileName: String, mimeType: String?): File {
    val dir = downloadDirectory(context)
    if (!dir.isDirectory && !dir.mkdirs()) {
        throw IOException("Could not create the download folder.")
    }
    val existing = buildSet {
        dir.list()?.let { addAll(it) }
        addAll(
            CronosDownloadManager.state.value.tasks
                .filter { File(it.filePath).parentFile?.absolutePath == dir.absolutePath }
                .map { it.fileName },
        )
    }
    val safeName = DownloadLogic.uniqueFileName(DownloadLogic.sanitizeFileName(fileName), existing)
    val target = File(dir, safeName)
    target.writeBytes(bytes)
    return target
}
