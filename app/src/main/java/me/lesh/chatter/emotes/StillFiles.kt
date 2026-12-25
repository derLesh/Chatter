package me.lesh.chatter.emotes

import coil3.Extras
import coil3.disk.DiskCache
import coil3.getExtra
import coil3.intercept.Interceptor
import coil3.memory.MemoryCache
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.ImageResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val STILL_FILE = Extras.Key<String?>(default = null)

/** Asks for [emote]'s picture at [address]; a loader with [StillFiles] takes its still file instead. */
fun ImageRequest.Builder.emote(emote: Emote, address: String = emote.url): ImageRequest.Builder =
    emoteFile(address, emote.stillOf(address))

fun ImageRequest.Builder.emoteFile(address: String, still: String?): ImageRequest.Builder =
    data(address).apply { extras[STILL_FILE] = still }

/**
 * For the loader that shows only the first frame of an animation: loads an emote's still file, about a
 * twentieth of the size. The ordinary file is taken where it is on the phone already, so turning
 * animations off downloads nothing again, and where the still one does not load.
 */
class StillFiles(private val memory: () -> MemoryCache?, private val disk: () -> DiskCache) : Interceptor {
    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val still = chain.request.getExtra(STILL_FILE) ?: return chain.proceed()
        // The memory comes first: a picture found there is drawn without waiting for the disk.
        if (!inMemory(still) && hasOrdinary(chain.request.data.toString())) return chain.proceed()
        val result = chain.withRequest(chain.request.newBuilder().data(still).build()).proceed()
        return if (result is ErrorResult) chain.proceed() else result
    }

    private suspend fun hasOrdinary(address: String) =
        inMemory(address) || withContext(Dispatchers.IO) { disk().openSnapshot(address)?.close() != null }

    private fun inMemory(address: String) = memory()?.get(MemoryCache.Key(address)) != null
}
