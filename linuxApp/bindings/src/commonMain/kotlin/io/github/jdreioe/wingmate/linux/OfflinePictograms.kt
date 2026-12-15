package io.github.jdreioe.wingmate.linux

import io.github.jdreioe.wingmate.infrastructure.ArasaacDownloadProgress
import io.github.jdreioe.wingmate.infrastructure.ArasaacSymbolDownloadService
import io.github.jdreioe.wingmate.infrastructure.ImageCacher
import io.ktor.client.HttpClient
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.isSuccess
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.io.readByteArray
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okio.FileSystem

internal const val MAX_SYMBOL_BYTES = 5L * 1024 * 1024
internal fun arasaacUrl(id: Long) = "https://api.arasaac.org/api/pictograms/$id?download=false&resolution=500"

private val apiImage = Regex("""https://api\.arasaac\.org/(?:api|v1)/pictograms/(\d+)(?:\?(?:download=false&)?resolution=\d+)?""")
private val staticImage = Regex("""https://static\.arasaac\.org/pictograms/(\d+)/\1(?:_\d+)?\.png""")

internal fun arasaacId(url: String): Long? =
    (apiImage.matchEntire(url) ?: staticImage.matchEntire(url))?.groupValues?.get(1)?.toLongOrNull()

/** One cancellable job per profile. No worker holds the communication or Screen locks. */
internal class OfflinePictograms(
    private val store: LinuxStore,
    private val fs: FileSystem,
    private val client: HttpClient,
    private val canDecode: (ByteArray) -> Boolean,
) : ImageCacher {
    private val service = ArasaacSymbolDownloadService(this, client)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Mutex()
    private val progress = MutableStateFlow(ArasaacDownloadProgress(0, 0))
    private var job: Job? = null
    private var locale = ""
    private var error = false

    suspend fun start(language: String) = lock.withLock {
        if (job?.isCompleted != false) {
            locale = language
            error = false
            progress.value = ArasaacDownloadProgress(0, 0)
            job = scope.launch {
                try {
                    service.downloadAll(language) { progress.value = it }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    lock.withLock { error = true }
                }
            }
        }
        statusLocked()
    }

    suspend fun status() = lock.withLock { statusLocked() }

    suspend fun cancel() = lock.withLock {
        job?.cancel()
        statusLocked()
    }

    private fun statusLocked() = buildJsonObject {
        val counts = progress.value
        put("locale", locale)
        put("running", job?.isCompleted == false)
        put("cancelled", job?.isCancelled == true)
        put("error", error)
        put("completed", counts.completed)
        put("total", counts.total)
        put("failed", counts.failed)
    }

    fun close() = runBlocking { scope.coroutineContext.job.cancelAndJoin() }

    override suspend fun getCachedImagePath(url: String): String {
        val id = arasaacId(url) ?: return url
        return try {
            if (cacheArasaacSymbol(id)) "file://${store.pictogramPath(id)}" else url
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            url
        }
    }

    private fun valid(bytes: ByteArray) = bytes.size >= 45 &&
        bytes.copyOfRange(0, 8).contentEquals(byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)) &&
        bytes.decodeToString(bytes.size - 8, bytes.size - 4) == "IEND" && canDecode(bytes)

    override suspend fun cacheArasaacSymbol(id: Long): Boolean {
        currentCoroutineContext().ensureActive()
        val path = store.pictogramPath(id)
        if (fs.metadataOrNull(path)?.size in 1L..MAX_SYMBOL_BYTES && valid(fs.read(path) { readByteArray() })) return true
        val bytes = client.prepareGet(arasaacUrl(id)).execute { response ->
            if (!response.status.isSuccess()) null
            else response.bodyAsChannel().readRemaining(MAX_SYMBOL_BYTES + 1).readByteArray()
        } ?: return false
        if (bytes.size > MAX_SYMBOL_BYTES || !valid(bytes)) return false
        currentCoroutineContext().ensureActive()
        store.atomicWriteBytes(path.toString(), bytes, ownerOnly = true)
        return true
    }
}
