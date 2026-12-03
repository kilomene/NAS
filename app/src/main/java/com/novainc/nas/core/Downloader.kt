package com.novainc.nas.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.TimeUnit

/** Resumable artefact download (spec §10.3). Bytes land in a `.part` file;
 *  an interrupted download resumes with a Range request instead of
 *  restarting. Completion is only claimed when size matches the registry. */
class Downloader {
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    sealed class Result {
        data class Done(val file: File) : Result()
        data class Failed(val reason: String) : Result()
        object Cancelled : Result()
    }

    private class CancelledException : Exception("cancelled")

    suspend fun download(
        url: String,
        destDir: File,
        fileName: String,
        expectedSize: Long,
        onProgress: (downloaded: Long, total: Long) -> Unit,
        isCancelled: () -> Boolean = { false },
    ): Result = withContext(Dispatchers.IO) {
        destDir.mkdirs()
        val part = File(destDir, "$fileName.part")
        val final = File(destDir, fileName)
        var attempt = 0
        var lastError = "unknown error"
        while (attempt < 3) {
            attempt++
            try {
                val existing = if (part.exists()) part.length() else 0L
                if (existing == expectedSize && expectedSize > 0) {
                    part.renameTo(final)
                    return@withContext Result.Done(final)
                }
                val builder = Request.Builder().url(url)
                if (existing > 0 && existing < expectedSize) {
                    builder.header("Range", "bytes=$existing-")
                }
                http.newCall(builder.build()).execute().use { resp ->
                    if (resp.code == 200) {
                        // Server ignored Range (or fresh download): restart clean.
                        if (part.exists()) part.delete()
                    } else if (resp.code != 206) {
                        throw IllegalStateException("HTTP ${resp.code}")
                    }
                    val body = resp.body ?: throw IllegalStateException("empty response body")
                    val append = resp.code == 206
                    RandomAccessFile(part, "rw").use { raf ->
                        if (append) raf.seek(existing) else raf.setLength(0)
                        val buf = ByteArray(1024 * 256)
                        var downloaded = if (append) existing else 0L
                        body.byteStream().use { input ->
                            while (true) {
                                if (isCancelled()) throw CancelledException()
                                val n = input.read(buf)
                                if (n < 0) break
                                raf.write(buf, 0, n)
                                downloaded += n
                                onProgress(downloaded, expectedSize)
                            }
                        }
                    }
                }
                val size = part.length()
                if (size != expectedSize) {
                    throw IllegalStateException("size mismatch: got $size, registry says $expectedSize")
                }
                part.renameTo(final)
                return@withContext Result.Done(final)
            } catch (e: CancelledException) {
                // The partial file stays: a later attempt resumes from it.
                return@withContext Result.Cancelled
            } catch (e: Exception) {
                lastError = e.message ?: e.javaClass.simpleName
                if (attempt < 3) {
                    kotlinx.coroutines.delay(1000L * attempt * 2)
                }
            }
        }
        Result.Failed("Download failed after 3 attempts: $lastError")
    }
}
