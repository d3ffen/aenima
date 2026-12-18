package com.fuwanime.data

import android.app.DownloadManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import com.fuwanime.R
import com.fuwanime.data.local.DownloadDao
import com.fuwanime.data.local.DownloadEntity
import com.fuwanime.data.local.SettingsStore
import com.fuwanime.data.remote.AnimeApiService
import com.fuwanime.data.remote.AnimekompiSource
import com.fuwanime.data.remote.RajadonghuaSource
import com.fuwanime.data.remote.isAnimekompiId
import com.fuwanime.data.remote.isRajadonghuaId
import com.fuwanime.data.remote.refererBaseFor
import com.fuwanime.util.localizedContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import java.io.File
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

enum class DownloadState { QUEUED, RUNNING, PAUSED, DONE, FAILED }

/** What a download request did: queued in the app's own downloader, or handed to ADM. */
enum class DownloadOutcome { QUEUED, SENT_TO_ADM }

/** "builtin" = the app's parallel downloader; "adm" = hand the link to Advanced Download Manager. */
const val DOWNLOAD_ENGINE_ADM = "adm"

/**
 * DONE only when the file exists and, when the expected total is known, every byte arrived;
 * a truncated file (downloaded < total) is FAILED, not DONE.
 */
internal fun doneState(fileExists: Boolean, downloadedBytes: Long, totalBytes: Long): DownloadState =
    if (fileExists && (totalBytes <= 0 || downloadedBytes >= totalBytes)) DownloadState.DONE else DownloadState.FAILED

data class DownloadItem(
    val entity: DownloadEntity,
    val state: DownloadState,
    val downloadedBytes: Long,
    val totalBytes: Long,
    /** Current download speed in bytes per second (0 when not known / finished). */
    val speedBytesPerSec: Long = 0,
) {
    val progress: Float get() = if (totalBytes > 0) (downloadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f
    val inProgress: Boolean get() = state == DownloadState.QUEUED || state == DownloadState.RUNNING || state == DownloadState.PAUSED
    /** Seconds left at the current speed, or null when it cannot be estimated. */
    val etaSeconds: Long?
        get() = if (speedBytesPerSec > 0 && totalBytes > downloadedBytes) (totalBytes - downloadedBytes) / speedBytesPerSec else null
}

/**
 * Offline episodes. The app's own downloader ([ParallelDownloader]) fetches files into the app's private Movies
 * folder — several HTTP Range connections per file, resumable from `*.partN`, a fresh link resolved for every
 * attempt — tracked in Room. Rows with a positive `systemId` are older system-DownloadManager downloads and keep
 * being tracked through DownloadManager.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DownloadRepository(
    private val context: Context,
    private val dao: DownloadDao,
    private val anime: AnimeRepository,
    private val appScope: CoroutineScope,
    private val settings: SettingsStore,
) {
    private val manager = context.getSystemService(DownloadManager::class.java)

    private val downloader = ParallelDownloader(
        OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build(),
    )

    /** Live progress of the own downloader, keyed by episodeId. */
    private class Progress {
        @Volatile var done: Long = 0
        @Volatile var total: Long = 0
        @Volatile var speed: Long = 0
        private var lastBytes = 0L
        private var lastAt = System.currentTimeMillis()

        fun update(done: Long, total: Long) {
            val now = System.currentTimeMillis()
            if (now - lastAt >= SPEED_WINDOW_MS) {
                speed = ((done - lastBytes) * 1000 / (now - lastAt)).coerceAtLeast(0)
                lastBytes = done
                lastAt = now
            }
            this.done = done
            if (total > 0) this.total = total
        }
    }

    private val active = ConcurrentHashMap<String, Progress>()
    private val cancelled = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
    private val paused = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
    private val notifier = DownloadNotifier(context)

    private fun onWifi(): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    /** Pushes the current queue state to the progress notification (throttled inside [DownloadNotifier]). */
    private fun updateNotification() {
        val running = active.values.toList()
        val head = pending.peek()
        notifier.update(
            running = running.size,
            pending = pending.size,
            total = running.sumOf { it.total },
            done = running.sumOf { it.done },
            speed = running.sumOf { it.speed },
            wifiWaiting = running.isEmpty() && head != null && head.wifiOnly && !onWifi(),
        )
    }

    /**
     * One episode at a time. Anime3rb's media host answers 503 to a burst, so queuing 11 episodes
     * ("Download all") fired six parallel jobs and every one that collided went to WAITING_TO_RETRY for minutes.
     * The queue starts the next episode only after the current one finished or failed; within one episode
     * [ParallelDownloader] uses several Range connections on the same link.
     */
    private data class QueuedDownload(
        val episodeId: String,
        val show: Anime,
        val episode: Episode,
        /** Quality label chosen by the user, e.g. "480p"; the link is resolved for it when its turn comes. */
        val quality: String,
        val wifiOnly: Boolean,
    )

    private val pending = java.util.concurrent.ConcurrentLinkedQueue<QueuedDownload>()
    private val pumpRunning = java.util.concurrent.atomic.AtomicBoolean(false)

    init {
        // Pick up episodes that were still downloading when the process died: their *.partN files make the
        // download resume from the bytes already on disk instead of starting over.
        appScope.launch(Dispatchers.IO) {
            runCatching {
                for (row in dao.all()) {
                    // >0: legacy DownloadManager rows; -1: failed, waiting for the user's Retry; only 0 rows resume.
                    if (row.systemId != 0L || isContent(row.filePath)) continue
                    val file = File(row.filePath)
                    if (isComplete(file)) continue
                    val show = Anime(id = row.animeId, title = row.animeTitle, poster = row.animePoster)
                    val ep = Episode(
                        id = row.episodeId,
                        number = row.episodeNumber,
                        title = row.episodeTitle,
                        thumbnail = row.episodeThumbnail,
                    )
                    pending.removeIf { it.episodeId == row.episodeId }
                    pending.add(QueuedDownload(row.episodeId, show, ep, row.quality, wifiOnly = false))
                }
                if (pending.isNotEmpty()) startPump()
            }
        }
    }

    /** All downloads with live progress; polls once a second while anything is in flight. */
    val downloads: Flow<List<DownloadItem>> = dao.observeAll()
        .flatMapLatest { rows ->
            flow {
                while (true) {
                    val items = rows.map(::status)
                    emit(items)
                    items.filter { it.state == DownloadState.DONE && !isContent(it.entity.filePath) }.forEach { appScope.launch { relocate(it.entity) } }
                    if (items.none { it.inProgress }) break
                    delay(1_000)
                }
            }
        }
        .flowOn(Dispatchers.IO)
        .distinctUntilChanged()
        .shareIn(appScope, SharingStarted.WhileSubscribed(5_000), replay = 1)

    fun forAnime(animeId: String): Flow<Map<String, DownloadItem>> =
        downloads.map { list -> list.filter { it.entity.animeId == animeId }.associateBy { it.entity.episodeId } }

    fun forEpisode(episodeId: String): Flow<DownloadItem?> =
        downloads.map { list -> list.firstOrNull { it.entity.episodeId == episodeId } }

    /** The finished download for this episode, if its file is still on disk. */
    suspend fun completed(episodeId: String): DownloadItem? = withContext(Dispatchers.IO) {
        dao.get(episodeId)?.let(::status)?.takeIf { it.state == DownloadState.DONE }
    }

    /** Resolves the stream links and queues (or hands to ADM) the source closest to [preferredHeight]. */
    suspend fun download(show: Anime, episode: Episode, preferredHeight: Int, wifiOnly: Boolean): Result<DownloadOutcome> {
        val stream = anime.stream(episode.id).getOrElse { return Result.failure(it) }
        val source = stream.sources.closestTo(preferredHeight)
            ?: return Result.failure(IllegalStateException(localizedContext(context).getString(R.string.system_download_no_source)))
        val merged = stream.episode?.let { info ->
            episode.copy(thumbnail = episode.thumbnail.ifBlank { info.thumbnail }, number = episode.number.ifBlank { info.number })
        } ?: episode
        return enqueue(show, merged, source, wifiOnly)
    }

    suspend fun enqueue(show: Anime, episode: Episode, source: StreamSource, wifiOnly: Boolean): Result<DownloadOutcome> =
        withContext(Dispatchers.IO) {
            if (settings.settings.first().downloadEngine == DOWNLOAD_ENGINE_ADM) {
                val sent = AdmDownload.send(
                    context,
                    source.url,
                    episodeFileName(show.title, episode.number, source.quality),
                    headersFor(episode.id, source.url),
                )
                return@withContext if (sent) Result.success(DownloadOutcome.SENT_TO_ADM)
                else Result.failure(IllegalStateException(localizedContext(context).getString(R.string.system_download_no_adm)))
            }
            runCatching {
                dao.get(episode.id)?.let { existing ->
                    val current = status(existing)
                    if (current.inProgress || current.state == DownloadState.DONE) return@runCatching DownloadOutcome.QUEUED
                    if (existing.systemId <= 0L && existing.episodeId !in cancelled) {
                        // FAILED / PAUSED row for this episode: reuse it and keep the *.part files so it resumes.
                        paused.remove(episode.id)
                        if (existing.systemId != 0L) dao.upsert(existing.copy(systemId = 0L))
                        pending.removeIf { it.episodeId == episode.id }
                        pending.add(QueuedDownload(episode.id, show, episode, source.quality, wifiOnly))
                        startPump()
                        updateNotification()
                        return@runCatching DownloadOutcome.QUEUED
                    }
                    removeFiles(existing)
                }
                // One folder per anime, files named by episode so they list in order.
                val relative = "fuwanime/${cleanFileName(show.title).ifEmpty { safeName(show.id) }}/${episodeFileName(show.title, episode.number, source.quality)}"
                val dir = context.getExternalFilesDir(Environment.DIRECTORY_MOVIES)
                    ?: error(localizedContext(context).getString(R.string.system_download_no_storage))
                val target = File(dir, relative)
                target.parentFile?.mkdirs()
                deleteDownloadFiles(target)

                dao.upsert(
                    DownloadEntity(
                        episodeId = episode.id,
                        animeId = show.id,
                        animeTitle = show.title,
                        animePoster = show.poster,
                        episodeNumber = episode.number,
                        episodeTitle = episode.title,
                        episodeThumbnail = episode.thumbnail,
                        quality = source.quality,
                        systemId = 0L, // 0 = the app's own downloader / waiting in [pending]
                        filePath = target.absolutePath,
                        createdAt = System.currentTimeMillis(),
                    ),
                )
                pending.removeIf { it.episodeId == episode.id }
                pending.add(QueuedDownload(episode.id, show, episode, source.quality, wifiOnly))
                startPump()
                updateNotification()
                DownloadOutcome.QUEUED
            }
        }

    /**
     * "Download all" / a range: in the built-in engine each episode is queued in order (the queue runs them one at a
     * time); in the ADM engine the links are resolved here and added to ADM in one batch intent.
     */
    suspend fun downloadBatch(
        show: Anime,
        episodes: List<Episode>,
        preferredHeight: Int,
        wifiOnly: Boolean,
        /** Called with (resolved/queued, total) after each episode so the UI can show progress. */
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): Result<Pair<DownloadOutcome, Int>> = withContext(Dispatchers.IO) {
        if (settings.settings.first().downloadEngine == DOWNLOAD_ENGINE_ADM) {
            val urls = mutableListOf<String>()
            for ((index, ep) in episodes.withIndex()) {
                onProgress(index, episodes.size)
                val source = runCatching { anime.stream(ep.id).getOrNull() }.getOrNull()
                    ?.sources?.closestTo(preferredHeight) ?: continue
                urls.add(source.url)
            }
            onProgress(episodes.size, episodes.size)
            if (urls.isEmpty()) return@withContext Result.failure(
                IllegalStateException(localizedContext(context).getString(R.string.system_download_no_source)),
            )
            val sent = AdmDownload.sendBatch(context, urls, emptyList())
            return@withContext if (sent) Result.success(DownloadOutcome.SENT_TO_ADM to urls.size)
            else Result.failure(IllegalStateException(localizedContext(context).getString(R.string.system_download_no_adm)))
        }
        var queued = 0
        for ((index, ep) in episodes.withIndex()) {
            onProgress(index, episodes.size)
            if (download(show, ep, preferredHeight, wifiOnly).isSuccess) queued++
        }
        onProgress(episodes.size, episodes.size)
        Result.success(DownloadOutcome.QUEUED to queued)
    }

    /** Request headers for a stream URL: the app's User-Agent plus the Referer some hosts require. */
    private fun headersFor(episodeId: String, url: String): List<Pair<String, String>> {
        val headers = mutableListOf("User-Agent" to AnimeApiService.USER_AGENT)
        val streamUrl = url.toHttpUrlOrNull() ?: return headers
        if (isAnimekompiId(episodeId)) {
            refererBaseFor(streamUrl, AnimekompiSource.BASE, anime.animekompiBase)?.let {
                headers.add("Referer" to "$it/")
                headers.add("Origin" to it)
            }
        } else if (isRajadonghuaId(episodeId)) {
            refererBaseFor(streamUrl, RajadonghuaSource.BASE, anime.rajadonghuaBase)?.let {
                headers.add("Referer" to "$it/")
            }
        }
        return headers
    }

    /** Starts the serial queue worker if it is not already running. */
    private fun startPump() {
        if (!pumpRunning.compareAndSet(false, true)) return
        appScope.launch(Dispatchers.IO) {
            try {
                while (true) {
                    val head = pending.peek() ?: break
                    if (head.wifiOnly && !onWifi()) {
                        // "Download on Wi-Fi only": keep the queue parked until Wi-Fi (or ethernet) is back.
                        updateNotification()
                        delay(WIFI_POLL_MS)
                        continue
                    }
                    val next = pending.poll() ?: break
                    runCatching { runQueued(next) }
                }
            } finally {
                pumpRunning.set(false)
                // A row added between poll() returning null and the flag being cleared starts the pump again.
                if (pending.isNotEmpty()) startPump()
            }
            updateNotification()
        }
    }

    private suspend fun runQueued(item: QueuedDownload) {
        val row = dao.get(item.episodeId) ?: return // cancelled while queued
        if (isContent(row.filePath)) return
        val target = File(row.filePath)
        if (isComplete(target)) return
        val threads = settings.settings.first().downloadThreads
        val ok = try {
            downloadWithRetries(item, target, threads)
        } catch (e: CancellationException) {
            false
        }
        active.remove(item.episodeId)
        if (!ok) {
            when {
                item.episodeId in cancelled -> {
                    // The user cancelled: the row and files are already gone, clean up any late write.
                    deleteDownloadFiles(target)
                }
                item.episodeId in paused -> {
                    // Paused: keep the row and the *.part files; resume() puts it back in the queue.
                }
                pending.any { it.episodeId == item.episodeId } -> {
                    // Resumed while the aborted run was winding down: the new queue entry takes over.
                }
                else -> {
                    // Failed after all retries: keep the row visible as FAILED with a Retry action, and keep the
                    // parts so Retry resumes instead of starting over.
                    val current = dao.get(item.episodeId)
                    if (current != null) runCatching { dao.upsert(current.copy(systemId = FAILED_ID)) }
                }
            }
        } else {
            paused.remove(item.episodeId)
        }
        updateNotification()
    }

    /**
     * Downloads [target] for [item], resolving a fresh link before every attempt (signed links expire) and resuming
     * from the `*.partN` files the previous attempt left behind. Returns true only when the file is complete.
     */
    private suspend fun downloadWithRetries(item: QueuedDownload, target: File, threads: Int): Boolean {
        val wanted = item.quality.filter { it.isDigit() }.toIntOrNull() ?: 0
        for (attempt in 0 until MAX_ATTEMPTS) {
            if (item.episodeId in cancelled) return false
            if (item.wifiOnly) {
                while (!onWifi() && item.episodeId !in cancelled && item.episodeId !in paused) {
                    updateNotification()
                    delay(WIFI_POLL_MS)
                }
                if (item.episodeId in cancelled || item.episodeId in paused) return false
            }
            val stream = runCatching { anime.stream(item.episodeId).getOrNull() }.getOrNull()
            val source = stream?.sources?.closestTo(wanted) ?: stream?.sources?.firstOrNull()
            if (source == null) {
                delay(1_000L * (attempt + 1))
                continue
            }
            val progress = Progress().also { active[item.episodeId] = it }
            val outcome = downloader.download(
                url = source.url,
                headers = headersFor(item.episodeId, source.url).associate { it.first to it.second },
                target = target,
                connections = threads,
            ) { done, total ->
                if (item.episodeId in cancelled) throw CancellationException("download cancelled")
                if (item.episodeId in paused) throw CancellationException("download paused")
                progress.update(done, total)
                updateNotification()
            }
            active.remove(item.episodeId)
            if (outcome is ParallelDownloader.Outcome.Done && isComplete(target)) return true
            val failed = outcome as? ParallelDownloader.Outcome.Failed
            if (failed != null && !failed.retryable) return false
            delay(1_500L * (attempt + 1))
        }
        return false
    }

    /** Pauses a queued/running download; its *.part files stay so [resume] continues from them. */
    suspend fun pause(episodeId: String) = withContext(Dispatchers.IO) {
        val row = dao.get(episodeId) ?: return@withContext
        if (row.systemId > 0L || isContent(row.filePath)) return@withContext
        if (!status(row).inProgress) return@withContext
        paused.add(episodeId)
        pending.removeIf { it.episodeId == episodeId }
        updateNotification()
    }

    /** Continues a paused download — or retries a failed one — from the bytes already on disk. */
    suspend fun resume(episodeId: String) = withContext(Dispatchers.IO) {
        val row = dao.get(episodeId) ?: return@withContext
        if (row.systemId > 0L || isContent(row.filePath)) return@withContext
        paused.remove(episodeId)
        cancelled.remove(episodeId)
        if (row.systemId == FAILED_ID) dao.upsert(row.copy(systemId = 0L))
        if (active.containsKey(episodeId)) {
            updateNotification()
            return@withContext
        }
        if (isComplete(File(row.filePath))) {
            updateNotification()
            return@withContext
        }
        if (pending.none { it.episodeId == episodeId }) {
            val show = Anime(id = row.animeId, title = row.animeTitle, poster = row.animePoster)
            val ep = Episode(id = row.episodeId, number = row.episodeNumber, title = row.episodeTitle, thumbnail = row.episodeThumbnail)
            pending.add(QueuedDownload(episodeId, show, ep, row.quality, settings.settings.first().downloadWifiOnly))
        }
        startPump()
        updateNotification()
    }

    /** Same as [resume], for a FAILED row shown with its Retry action. */
    suspend fun retry(episodeId: String) = resume(episodeId)

    suspend fun delete(episodeId: String) = withContext(Dispatchers.IO) {
        cancelled.add(episodeId)
        paused.remove(episodeId)
        pending.removeIf { it.episodeId == episodeId }
        dao.get(episodeId)?.let(::removeFiles)
        dao.delete(episodeId)
        updateNotification()
    }

    /** Cancels every download, deletes its files, and clears the tracking table. */
    suspend fun clearAll() = withContext(Dispatchers.IO) {
        val rows = dao.all()
        rows.forEach { cancelled.add(it.episodeId); paused.remove(it.episodeId) }
        pending.clear()
        rows.forEach(::removeFiles)
        dao.clear()
        notifier.cancel()
    }

    /** Like [clearAll] but leaves episodes moved into the user's picked folder alone (storage screen). */
    suspend fun clearAppFolder() = withContext(Dispatchers.IO) {
        val rows = dao.all().filterNot { isUserPickedDocument(it.filePath) }
        rows.forEach { cancelled.add(it.episodeId); paused.remove(it.episodeId) }
        pending.clear()
        rows.forEach { removeFiles(it); dao.delete(it.episodeId) }
        updateNotification()
    }

    private fun removeFiles(entity: DownloadEntity) {
        if (entity.systemId > 0L) runCatching { manager.remove(entity.systemId) }
        if (isContent(entity.filePath)) {
            runCatching { DocumentsContract.deleteDocument(context.contentResolver, Uri.parse(entity.filePath)) }
        } else {
            deleteDownloadFiles(File(entity.filePath))
        }
    }

    private val moving = java.util.Collections.synchronizedSet(HashSet<String>())

    /**
     * Moves a finished episode from the app folder into the folder picked in settings. On any failure the file stays
     * where it is, so nothing is lost.
     */
    private suspend fun relocate(entity: DownloadEntity) = withContext(Dispatchers.IO) {
        val folder = settings.settings.first().downloadFolder ?: return@withContext
        if (isContent(entity.filePath) || !moving.add(entity.episodeId)) return@withContext
        var target: Uri? = null
        try {
            val parent = subFolder(context.contentResolver, Uri.parse(folder), cleanFileName(entity.animeTitle)) ?: return@withContext
            val name = episodeFileName(entity.animeTitle, entity.episodeNumber, entity.quality)
            target = DocumentsContract.createDocument(context.contentResolver, parent, "video/x-matroska", name) ?: return@withContext
            val source = File(entity.filePath)
            context.contentResolver.openOutputStream(target)!!.use { out -> source.inputStream().use { it.copyTo(out) } }
            dao.upsert(entity.copy(filePath = target.toString()))
            source.delete()
        } catch (e: Exception) {
            target?.let { runCatching { DocumentsContract.deleteDocument(context.contentResolver, it) } }
        } finally {
            moving.remove(entity.episodeId)
        }
    }

    private fun isContent(path: String) = path.startsWith("content://")

    /** Size of a moved episode, or -1 when the document is gone or access was revoked. */
    private fun contentSize(path: String): Long = runCatching {
        context.contentResolver.query(Uri.parse(path), arrayOf(DocumentsContract.Document.COLUMN_SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getLong(0) else -1L
        } ?: -1L
    }.getOrDefault(-1L)

    /** True when the file is there and no `*.part*` leftover says a download is still incomplete. */
    private fun isComplete(file: File): Boolean =
        file.exists() && file.length() > 0 && partFiles(file).isEmpty() && !singlePartFile(file).exists()

    private fun singlePartFile(file: File): File = File(file.parentFile, file.name + ".part")

    private fun partialBytes(file: File): Long =
        partFiles(file).sumOf { it.length() } + singlePartFile(file).takeIf { it.exists() }?.length().let { it ?: 0L }

    private fun status(entity: DownloadEntity): DownloadItem {
        if (isContent(entity.filePath)) {
            val size = contentSize(entity.filePath)
            return DownloadItem(entity, if (size > 0) DownloadState.DONE else DownloadState.FAILED, size.coerceAtLeast(0), size.coerceAtLeast(0))
        }
        active[entity.episodeId]?.let { p ->
            val state = if (p.total > 0 && p.done >= p.total) DownloadState.DONE else DownloadState.RUNNING
            return DownloadItem(entity, state, p.done, p.total, p.speed)
        }
        val file = File(entity.filePath)
        if (entity.systemId == FAILED_ID) {
            return DownloadItem(entity, DownloadState.FAILED, partialBytes(file), 0)
        }
        if (entity.episodeId in paused && entity.systemId <= 0L) {
            return DownloadItem(entity, DownloadState.PAUSED, partialBytes(file), 0)
        }
        if (entity.systemId > 0L) {
            // Legacy rows from the system DownloadManager (1.0.7 and earlier).
            manager.query(DownloadManager.Query().setFilterById(entity.systemId))?.use { c ->
                if (c.moveToFirst()) {
                    val done = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                    val total = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                    val state = when (c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))) {
                        DownloadManager.STATUS_PENDING -> DownloadState.QUEUED
                        DownloadManager.STATUS_RUNNING -> DownloadState.RUNNING
                        DownloadManager.STATUS_PAUSED -> DownloadState.PAUSED
                        DownloadManager.STATUS_SUCCESSFUL -> doneState(file.exists(), done, total)
                        else -> DownloadState.FAILED
                    }
                    return DownloadItem(entity, state, done, total)
                }
            }
            // The system forgets finished downloads after a while; the file on disk is the source of truth.
            val size = if (file.exists()) file.length() else 0L
            return DownloadItem(entity, if (size > 0) DownloadState.DONE else DownloadState.FAILED, size, size)
        }
        // Own downloader row.
        if (isComplete(file)) {
            val size = file.length()
            return DownloadItem(entity, DownloadState.DONE, size, size)
        }
        return DownloadItem(entity, DownloadState.QUEUED, partialBytes(file), 0)
    }

    private fun safeName(value: String) = value.replace(Regex("[^A-Za-z0-9._-]"), "_")

    private companion object {
        const val MAX_ATTEMPTS = 4
        const val SPEED_WINDOW_MS = 500L

        /** `DownloadEntity.systemId` marker: the download failed after its retries and waits for Retry. */
        const val FAILED_ID = -1L
        const val WIFI_POLL_MS = 3_000L
    }
}
