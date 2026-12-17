package com.fuwanime.data

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** The built-in downloader: parallel Range chunks, range-less fallback, and resume from `*.partN` files. */
class ParallelDownloaderTest {

    private val payload: ByteArray = ByteArray(300_000) { (it * 31 + 7).toByte() }

    private fun server(ignoreRanges: Boolean = false): MockWebServer {
        val s = MockWebServer()
        s.dispatcher = object : Dispatcher() {
            private val ranged = AtomicInteger(0)
            override fun dispatch(request: RecordedRequest): MockResponse {
                val range = request.getHeader("Range")
                if (range == null || ignoreRanges) {
                    return MockResponse().setResponseCode(200).setBody(Buffer().write(payload))
                }
                ranged.incrementAndGet()
                val spec = range.removePrefix("bytes=")
                val (startS, endS) = spec.split('-', limit = 2)
                val start = startS.toInt()
                val end = endS.toIntOrNull()?.coerceAtMost(payload.size - 1) ?: (payload.size - 1)
                if (start == 0 && end == 0) {
                    // probe
                    return MockResponse().setResponseCode(206)
                        .setHeader("Content-Range", "bytes 0-0/${payload.size}")
                        .setBody(Buffer().write(payload.copyOfRange(0, 1)))
                }
                val slice = payload.copyOfRange(start, end + 1)
                return MockResponse().setResponseCode(206)
                    .setHeader("Content-Range", "bytes $start-$end/${payload.size}")
                    .setBody(Buffer().write(slice))
            }
        }
        return s
    }

    @Test fun downloadsOverParallelRanges() = runBlocking {
        val s = server()
        s.start()
        val target = File.createTempFile("aenima-dl", ".mkv").also { it.delete() }
        try {
            val progress = AtomicLong(0)
            val outcome = ParallelDownloader(OkHttpClient()).download(
                url = s.url("/v.mp4").toString(),
                headers = mapOf("User-Agent" to "test"),
                target = target,
                connections = 4,
            ) { done, _ -> progress.set(done) }
            assertTrue(outcome is ParallelDownloader.Outcome.Done)
            assertEquals(payload.size.toLong(), target.length())
            assertArrayEquals(payload, target.readBytes())
            assertEquals(payload.size.toLong(), progress.get())
            assertTrue("no part files left", partFiles(target).isEmpty())
        } finally {
            s.shutdown()
            target.delete()
        }
    }

    @Test fun fallsBackToSingleStreamWhenServerIgnoresRanges() = runBlocking {
        val s = server(ignoreRanges = true)
        s.start()
        val target = File.createTempFile("aenima-dl", ".mkv").also { it.delete() }
        try {
            val outcome = ParallelDownloader(OkHttpClient()).download(
                url = s.url("/v.mp4").toString(), headers = emptyMap(), target = target, connections = 4,
            ) { _, _ -> }
            assertTrue(outcome is ParallelDownloader.Outcome.Done)
            assertArrayEquals(payload, target.readBytes())
        } finally {
            s.shutdown()
            target.delete()
        }
    }

    @Test fun resumesFromFinishedPartFiles() = runBlocking {
        val s = server()
        s.start()
        val target = File.createTempFile("aenima-dl", ".mkv").also { it.delete() }
        val connections = 4
        val chunk = (payload.size + connections - 1) / connections
        try {
            // Pretend part 0 and part 1 were fully downloaded by an earlier attempt.
            for (i in 0..1) {
                val start = i * chunk
                val end = minOf(payload.size, start + chunk)
                File(target.parentFile, "${target.name}.part$i").writeBytes(payload.copyOfRange(start, end))
            }
            // The server should only be asked for the missing ranges (bytes=chunk.. and beyond).
            val client = OkHttpClient()
            val outcome = ParallelDownloader(client).download(
                url = s.url("/v.mp4").toString(), headers = emptyMap(), target = target, connections = connections,
            ) { _, _ -> }
            assertTrue(outcome is ParallelDownloader.Outcome.Done)
            assertArrayEquals(payload, target.readBytes())
            assertTrue("no part files left", partFiles(target).isEmpty())
        } finally {
            s.shutdown()
            target.delete()
        }
    }

    @Test fun reportsFailureWhenServerErrors() = runBlocking {
        val s = MockWebServer()
        s.enqueue(MockResponse().setResponseCode(503))
        s.start()
        val target = File.createTempFile("aenima-dl", ".mkv").also { it.delete() }
        try {
            val outcome = ParallelDownloader(OkHttpClient()).download(
                url = s.url("/v.mp4").toString(), headers = emptyMap(), target = target, connections = 4,
            ) { _, _ -> }
            assertTrue(outcome is ParallelDownloader.Outcome.Failed)
            assertTrue((outcome as ParallelDownloader.Outcome.Failed).retryable)
        } finally {
            s.shutdown()
            target.delete()
        }
    }
}
