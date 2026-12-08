package com.musheer360.swiftslate.service

import android.content.Context
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

internal object VoskModelInstaller {
    private const val MODEL_NAME = "vosk-model-small-pt-0.3"
    private const val MODEL_URL = "https://alphacephei.com/vosk/models/$MODEL_NAME.zip"
    private const val MAX_ARCHIVE_BYTES = 150L * 1024L * 1024L

    suspend fun ensureModel(context: Context, onProgress: (Int) -> Unit): File {
        currentCoroutineContext().ensureActive()
        val target = File(context.filesDir, MODEL_NAME)
        if (isUsable(target)) return target

        val archive = File(context.cacheDir, "$MODEL_NAME.zip.tmp")
        val staging = File(context.filesDir, "$MODEL_NAME.tmp")
        deleteTree(archive)
        deleteTree(staging)
        check(staging.mkdirs() || staging.isDirectory) { "Could not create temporary Vosk model directory" }
        var connection: HttpURLConnection? = null
        try {
            connection = URL(MODEL_URL).openConnection() as HttpURLConnection
            connection.connectTimeout = 20_000
            connection.readTimeout = 60_000
            connection.setRequestProperty("User-Agent", "SwiftSlate")
            val length = connection.getHeaderField("Content-Length")?.toLongOrNull() ?: -1L
            if (length > MAX_ARCHIVE_BYTES) error("Vosk model archive exceeds the download limit")
            if (connection.responseCode !in 200..299) error("Vosk model download failed: HTTP ${connection.responseCode}")

            var downloaded = 0L
            var lastReportedProgress = -1
            BufferedInputStream(connection.inputStream).use { input ->
                BufferedOutputStream(FileOutputStream(archive)).use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        currentCoroutineContext().ensureActive()
                        downloaded += count
                        require(downloaded <= MAX_ARCHIVE_BYTES) { "Vosk model archive exceeds the download limit" }
                        output.write(buffer, 0, count)
                        if (length > 0) {
                            val progress = ((downloaded * 100) / length).toInt().coerceIn(0, 99)
                            if (progress > lastReportedProgress) {
                                lastReportedProgress = progress
                                onProgress(progress)
                            }
                        }
                    }
                }
            }
            connection.disconnect()
            connection = null

            var total = 0L
            ZipInputStream(BufferedInputStream(FileInputStream(archive))).use { zip ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val entry = zip.nextEntry ?: break
                    require(entry.name == MODEL_NAME || entry.name.startsWith("$MODEL_NAME/")) {
                        "Unexpected path in Vosk model archive"
                    }
                    val relative = if (entry.name == MODEL_NAME) {
                        require(entry.isDirectory) { "Invalid root entry in Vosk model archive" }
                        ""
                    } else {
                        entry.name.removePrefix("$MODEL_NAME/").trimStart('/')
                    }
                    if (relative.isNotEmpty()) {
                        val output = File(staging, relative)
                        val canonicalRoot = staging.canonicalFile
                        val canonicalOutput = output.canonicalFile
                        require(canonicalOutput.path.startsWith(canonicalRoot.path + File.separator)) {
                            "Invalid path in Vosk model archive"
                        }
                        if (entry.isDirectory) {
                            output.mkdirs()
                        } else {
                            output.parentFile?.mkdirs()
                            BufferedOutputStream(output.outputStream()).use { sink ->
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val count = zip.read(buffer)
                                    if (count < 0) break
                                    currentCoroutineContext().ensureActive()
                                    total += count
                                    require(total <= MAX_ARCHIVE_BYTES) { "Vosk model archive exceeds the extraction limit" }
                                    sink.write(buffer, 0, count)
                                }
                            }
                        }
                    }
                    zip.closeEntry()
                }
            }
            require(isUsable(staging)) { "Downloaded Vosk model is incomplete" }
            deleteTree(target)
            check(staging.renameTo(target)) { "Could not install Vosk model" }
            onProgress(100)
            return target
        } finally {
            connection?.disconnect()
            deleteTree(archive)
            if (staging.exists()) deleteTree(staging)
        }
    }

    private fun isUsable(directory: File): Boolean =
        File(directory, "am/final.mdl").isFile &&
            File(directory, "conf/model.conf").isFile &&
            File(directory, "graph/Gr.fst").isFile

    private fun deleteTree(file: File) {
        if (!file.exists()) return
        if (file.isDirectory) file.listFiles()?.forEach(::deleteTree)
        check(file.delete()) { "Could not remove temporary Vosk model file" }
    }
}
