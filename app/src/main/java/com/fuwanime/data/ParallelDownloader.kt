package com.fuwanime.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong

/**
 * Downloads one file over several HTTP Range connections into [target].
 *
 * Each connection owns a byte range and writes it to its own `*.partN` file next to [target], so a killed download
 * resumes from what is already on disk instead of starting over; when every part is complete they are merged into
 * [target] and removed. Servers that ignore Range fall back to one plain stream. Progress is reported as
 * (downloaded bytes, total bytes) with throttling, and the callback may throw to cancel the download.
 */
class ParallelDownloader(private val client: OkHttpClient) {

    sealed interface Outcome {
        data class Done(val bytes: Long) : Outcome
        /** [retryable] means a fresh link (signed URLs expire) has a real chance of working. */
        data class Failed(val reason: String, val retryable: Boolean) : Outcome
    }

    private class Probe(val total: Long, val ranges: Boolean)

    suspend fun download(
        url: String,
        headers: Map<String, String>,
        target: File,
        connections: Int,
        onProgress: (done: Long, total: Long) -> Unit,
    ): Outcome = withContext(Dispatchers.IO) {
        target.parentFile?.mkdirs()
        val probe = try {
            probe(url, headers)
        } catch (e: Exception) {
            return@withContext Outcome.Failed(e.message ?: "probe failed", retryable = true)
        }

        val parts = partFiles(target)
        if (!probe.ranges || probe.total <= 0) {
            // No Range support (or unknown length): single stream, still resumable where the server allows it.
            parts.forEach { it.delete() }
            return@withContext single(url, headers, target, probe.total, onProgress)
        }
        val perConnection = connections.coerceIn(1, 8)
        val usable = if (probe.total < MIN_RANGED_BYTES) 1 else perConnection
        if (usable == 1) {
            parts.forEach { it.delete() }
            return@withContext single(url, headers, target, probe.total, onProgress)
        }
        ranged(url, headers, target, probe.total, usable, onProgress)
    }

    private fun request(url: String, headers: Map<String, String>, range: String?): Request {
        val builder = Request.Builder().url(url).get()
        headers.forEach { (name, value) -> builder.header(name, value) }
        if (range != null) builder.header("Range", range)
        return builder.build()
    }

    private fun probe(url: String, headers: Map<String, String>): Probe {
        client.newCall(request(url, headers, "bytes=0-0")).execute().use { response ->
            val code = response.code
            if (code == 206) {
                val total = response.header("Content-Range").orEmpty().substringAfter('/', "").trim().toLongOrNull() ?: -1L
                return Probe(total, ranges = total > 0)
            }
            if (code == 200) {
                val length = response.body?.contentLength() ?: -1L
                return Probe(length, ranges = false)
            }
            throw IOException("HTTP $code")
        }
    }

    private suspend fun single(
        url: String,
        headers: Map<String, String>,
        target: File,
        expectedTotal: Long,
        onProgress: (Long, Long) -> Unit,
    ): Outcome {
        val part = singlePart(target)
        val have = if (part.exists()) part.length() else 0L
        val useRange = have > 0
        val response = try {
            client.newCall(request(url, headers, if (useRange) "bytes=$have-" else null)).execute()
        } catch (e: IOException) {
            return Outcome.Failed(e.message ?: "network error", retryable = true)
        }
        response.use { r ->
            if (!r.isSuccessful) {
                return Outcome.Failed("HTTP ${r.code}", retryable = r.code >= 500 || r.code == 403 || r.code == 416)
            }
            val append = useRange && r.code == 206
            var done = if (append) have else 0L
            val total = r.header("Content-Length")?.toLongOrNull()?.let { if (append) have + it else it }
                ?: expectedTotal
            val throttle = Throttle(total)
            onProgress(done, if (total > 0) total else 0)
            val body = r.body ?: return Outcome.Failed("empty body", retryable = true)
            FileOutputStream(part, append).use { out ->
                body.byteStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        done += n
                        throttle.emit(done, total, onProgress)
                    }
                }
            }
            if (total > 0 && done < total) {
                return Outcome.Failed("short download ($done/$total)", retryable = true)
            }
            if (!part.renameTo(target)) {
                // rename fails only on odd filesystems; copy instead
                part.inputStream().use { input -> FileOutputStream(target).use { input.copyTo(it) } }
                part.delete()
            }
            onProgress(done, done)
            return Outcome.Done(done)
        }
    }

    private suspend fun ranged(
        url: String,
        headers: Map<String, String>,
        target: File,
        total: Long,
        connections: Int,
        onProgress: (Long, Long) -> Unit,
    ): Outcome = coroutineScope {
        val chunk = (total + connections - 1) / connections
        val parts = (0 until connections).map { i -> File(target.parentFile, "${target.name}.part$i") }
        fun startOf(i: Int) = i.toLong() * chunk
        fun sizeOf(i: Int) = ((total - startOf(i)).coerceIn(0, chunk)).toInt()
        val done = AtomicLong(0)
        for (i in 0 until connections) {
            done.addAndGet((if (parts[i].exists()) parts[i].length() else 0L).coerceAtMost(sizeOf(i).toLong()))
        }
        val throttle = Throttle(total)
        onProgress(done.get(), total)

        val results = (0 until connections).map { i ->
            async(Dispatchers.IO) {
                val part = parts[i]
                val expected = sizeOf(i)
                val have = (if (part.exists()) part.length() else 0L).coerceAtMost(expected.toLong())
                if (have >= expected) return@async true
                val start = startOf(i) + have
                val end = startOf(i) + expected - 1
                val response = try {
                    client.newCall(request(url, headers, "bytes=$start-$end")).execute()
                } catch (e: IOException) {
                    return@async false
                }
                response.use { r ->
                    if (r.code == 200) return@async false // server ignored the range: fall back to one stream
                    if (r.code != 206) {
                        if (r.code >= 500 || r.code == 403) return@async false
                        throw IOException("HTTP ${r.code}")
                    }
                    val body = r.body ?: return@async false
                    var local = have
                    FileOutputStream(part, true).use { out ->
                        body.byteStream().use { input ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val n = input.read(buffer)
                                if (n < 0) break
                                out.write(buffer, 0, n)
                                local += n
                                val now = done.addAndGet(n.toLong())
                                throttle.emit(now, total, onProgress)
                            }
                        }
                    }
                    local >= expected
                }
            }
        }.awaitAll()

        if (results.any { !it }) {
            // Something could not range-download: drop the parts and use a single stream.
            parts.forEach { runCatching { it.delete() } }
            return@coroutineScope single(url, headers, target, total, onProgress)
        }
        // Merge the completed parts into the target file, in order.
        FileOutputStream(target).use { out ->
            for ((i, part) in parts.withIndex()) {
                if (part.length() != sizeOf(i).toLong()) {
                    parts.forEach { runCatching { it.delete() } }
                    return@coroutineScope Outcome.Failed("part $i incomplete", retryable = true)
                }
                part.inputStream().use { it.copyTo(out) }
            }
        }
        parts.forEach { runCatching { it.delete() } }
        if (target.length() != total) {
            return@coroutineScope Outcome.Failed("merged ${target.length()} of $total", retryable = true)
        }
        onProgress(total, total)
        Outcome.Done(total)
    }

    /** Emits progress at most every [INTERVAL_MS] (and always on completion) so parallel connections do not flood. */
    private class Throttle(private val total: Long) {
        private val lastAt = AtomicLong(0)

        fun emit(done: Long, total: Long = this.total, onProgress: (Long, Long) -> Unit) {
            val now = System.currentTimeMillis()
            val last = lastAt.get()
            val finished = total in 1..done
            if (!finished && now - last < INTERVAL_MS) return
            if (lastAt.compareAndSet(last, now)) onProgress(done, total)
        }
    }

    private companion object {
        const val MIN_RANGED_BYTES = 4L * 1024 * 1024
        const val INTERVAL_MS = 250L
    }
}

/** `*.part0`, `*.part1`, … next to [target] — a leftover part means the download is incomplete and resumable. */
internal fun partFiles(target: File): List<File> {
    val dir = target.parentFile ?: return emptyList()
    val prefix = target.name + ".part"
    return dir.listFiles { f -> f.name.startsWith(prefix) && f.name.removePrefix(prefix).toIntOrNull() != null }
        ?.sortedBy { it.name.removePrefix(prefix).toIntOrNull() ?: 0 }
        .orEmpty()
}

private fun singlePart(target: File): File = File(target.parentFile, target.name + ".part")

/** Removes the target and every part file next to it. */
internal fun deleteDownloadFiles(target: File) {
    runCatching { target.delete() }
    partFiles(target).forEach { runCatching { it.delete() } }
    runCatching { singlePart(target).delete() }
}
