package com.garickbox.deepapk

import com.garickbox.deepapk.harness.SecretRedactor

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import java.io.File
import java.io.RandomAccessFile

internal object TermuxStorageAndLog {
    fun writeBytesToDownloads(
        ctx: Context,
        fileName: String,
        mimeType: String,
        bytes: ByteArray
    ): String? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                val resolver = ctx.contentResolver
                val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
                var existingUri: Uri? = null
                resolver.query(
                    collection,
                    arrayOf(MediaStore.Downloads._ID, MediaStore.Downloads.DISPLAY_NAME),
                    "${MediaStore.Downloads.DISPLAY_NAME} = ?",
                    arrayOf(fileName),
                    null
                )?.use { cur ->
                    if (cur.moveToFirst()) {
                        existingUri = ContentUris.withAppendedId(collection, cur.getLong(0))
                    }
                }

                val targetUri = existingUri?.let { uri ->
                    runCatching {
                        resolver.openOutputStream(uri, "wt")?.use { os -> os.write(bytes) }
                        uri
                    }.getOrElse { e ->
                        Log.w("deep2run", "open existing $uri failed: ${e.javaClass.simpleName}: ${e.message}")
                        null
                    }
                } ?: run {
                    val values = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                        put(MediaStore.Downloads.MIME_TYPE, mimeType)
                        put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                    }
                    val newUri = resolver.insert(collection, values)
                    if (newUri == null) {
                        Log.w("deep2run", "MediaStore.insert returned null: name=$fileName mime=$mimeType")
                        return null
                    }
                    resolver.openOutputStream(newUri, "wt")?.use { os -> os.write(bytes) }
                    newUri
                }

                var actualName = fileName
                resolver.query(
                    targetUri,
                    arrayOf(MediaStore.Downloads.DISPLAY_NAME),
                    null,
                    null,
                    null
                )?.use { cur ->
                    if (cur.moveToFirst()) {
                        actualName = cur.getString(0) ?: fileName
                    }
                }
                "/sdcard/Download/$actualName"
            } catch (e: Exception) {
                Log.w("deep2run", "writeBytesToDownloads($fileName) failed: ${e.javaClass.simpleName}: ${e.message}")
                null
            }
        } else {
            try {
                @Suppress("DEPRECATION")
                val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                if (!dir.exists()) dir.mkdirs()
                val f = File(dir, fileName)
                f.writeBytes(bytes)
                f.absolutePath
            } catch (_: Exception) {
                null
            }
        }
    }

    fun cleanupOldJobs(jobsDir: File) {
        runCatching {
            val files = jobsDir.listFiles() ?: return@runCatching
            val cutoff = System.currentTimeMillis() - 86_400_000L
            files.filter { it.lastModified() < cutoff }.forEach { it.delete() }
            val rest = jobsDir.listFiles()?.sortedByDescending { it.lastModified() } ?: return@runCatching
            if (rest.size > 60) rest.drop(60).forEach { it.delete() }
        }
    }

    fun readTailUtf8(file: File, maxBytes: Int = 16384): String {
        if (!file.exists()) return ""
        return runCatching {
            val len = file.length()
            if (len <= 0L) return@runCatching ""
            RandomAccessFile(file, "r").use { raf ->
                val start = (len - maxBytes.toLong()).coerceAtLeast(0L)
                raf.seek(start)
                val buf = ByteArray((len - start).toInt())
                raf.readFully(buf)
                val raw = String(buf, Charsets.UTF_8)
                if (start > 0L) raw.substringAfter('\n', raw) else raw
            }
        }.getOrDefault("")
    }

    fun readLastLinesSummary(file: File): String =
        readTailUtf8(file, 4096)
            .lineSequence()
            .filter { it.isNotBlank() }
            .toList()
            .takeLast(2)
            .joinToString(" | ")
            .take(200)

    fun readLogSmart(file: File, maxChars: Int = 8000): String {
        if (!file.exists()) return ""
        return runCatching {
            val len = file.length()
            if (len <= 0L) return@runCatching ""
            if (len <= 24576L) {
                val full = file.readText(Charsets.UTF_8)
                if (full.length <= maxChars) return@runCatching full
                val head = full.take(1400)
                val tail = full.takeLast(maxChars - 1600)
                val skipped = full.length - head.length - tail.length
                return@runCatching "$head\n… (пропущено $skipped симв.) …\n$tail"
            }
            val head = RandomAccessFile(file, "r").use { raf ->
                val n = minOf(len, 4096L).toInt()
                val b = ByteArray(n)
                raf.readFully(b)
                String(b, Charsets.UTF_8).take(1400)
            }
            val tail = readTailUtf8(file, 24576).takeLast(maxChars - 1600)
            "$head\n… (лог ${len / 1024} КБ, показаны начало и хвост) …\n$tail"
        }.getOrDefault("").let { SecretRedactor.redact(it) }
    }

    fun escapeSingle(s: String): String = "'" + s.replace("'", "'\\''") + "'"

    fun copyToClipboard(ctx: Context, text: String) {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("deep3run", text))
    }
}
