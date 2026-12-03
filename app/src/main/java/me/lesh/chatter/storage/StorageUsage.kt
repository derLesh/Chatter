package me.lesh.chatter.storage

import me.lesh.chatter.ui.recap.SHARED_FOLDER
import me.lesh.chatter.upload.CAMERA_FOLDER
import android.app.usage.StorageStatsManager
import android.content.Context
import android.os.Process
import android.os.storage.StorageManager
import me.lesh.chatter.badges.BadgeRepository
import me.lesh.chatter.chat.BotCommands
import me.lesh.chatter.chat.SavedMessages
import me.lesh.chatter.debug.AppLog
import me.lesh.chatter.emotes.EmoteListFiles
import coil3.disk.DiskCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import okhttp3.Cache

/** What Chatter keeps on the phone, in bytes. Null where Android did not say. */
data class StorageReport(
    val images: Long,
    val emoteLists: Long,
    val botCommands: Long,
    /** Who wears which 7TV badge and paint. */
    val sevenTvNames: Long,
    /** Settings, channels, inbox and stats: everything clearing the cache keeps. */
    val saved: Long?,
    /** The log, its earlier days and the crashes; part of [saved]. */
    val logs: Long,
    /** The messages and snippets the user saved; part of [saved]. */
    val savedMessages: Long,
    val app: Long?,
) {
    /** [saved] without the parts listed on their own, so nothing is counted twice. */
    val otherSaved: Long? get() = saved?.let { (it - logs - savedMessages).coerceAtLeast(0) }

    /** Null where a part is unknown, as a sum without it would be too small. */
    val total: Long?
        get() {
            val other = otherSaved ?: return null
            val app = app ?: return null
            return images + emoteLists + botCommands + sevenTvNames + other + logs + savedMessages + app
        }
}

/**
 * Measures what Chatter stores and clears what it can download again: the pictures, the emote and
 * badge lists, the bots' commands and the 7TV badges and paints.
 */
class StorageUsage(
    private val context: Context,
    private val images: () -> DiskCache,
    private val emoteLists: Cache?,
    private val keptEmoteLists: EmoteListFiles,
    private val botCommands: BotCommands,
    private val badges: BadgeRepository,
    /** Has 7TV tell again who wears what, which it does once per connection. */
    private val askSevenTvAgain: () -> Unit,
) {
    suspend fun measure(): StorageReport = withContext(Dispatchers.IO) {
        // An app may ask about itself without a permission.
        val stats = runCatching {
            context.getSystemService(StorageStatsManager::class.java)
                .queryStatsForPackage(StorageManager.UUID_DEFAULT, context.packageName, Process.myUserHandle())
        }.onFailure { AppLog.w(TAG, "Android did not say how much space Chatter takes", it) }.getOrNull()
        StorageReport(
            // The shared pictures of the look back at the year count as pictures too, and so does
            // a photo whose camera app never came back.
            images = runCatching { images().size }.getOrDefault(0L) +
                PICTURE_DIRS.sumOf { name -> context.cacheDir.resolve(name).walk().filter { it.isFile }.sumOf { it.length() } },
            emoteLists = (runCatching { emoteLists?.size() }.getOrNull() ?: 0L) + runCatching { keptEmoteLists.size() }.getOrDefault(0L),
            botCommands = runCatching { botCommands.size() }.getOrDefault(0L),
            sevenTvNames = badges.keptCosmeticsSize(),
            saved = stats?.let { it.dataBytes - it.cacheBytes },
            logs = LOG_DIRS.sumOf { name -> context.filesDir.resolve(name).walk().filter { it.isFile }.sumOf { it.length() } },
            savedMessages = context.filesDir.resolve("datastore/${SavedMessages.STORE_NAME}.preferences_pb").length(),
            app = stats?.appBytes,
        )
    }

    /** Finishes once begun: leaving the page that asked for it would otherwise keep half of the cache. */
    suspend fun clearCache() = withContext(Dispatchers.IO + NonCancellable) {
        runCatching { images().clear() }.onFailure { AppLog.w(TAG, "Could not clear the image cache", it) }
        runCatching { emoteLists?.evictAll() }.onFailure { AppLog.w(TAG, "Could not clear the list cache", it) }
        keptEmoteLists.clear()
        botCommands.forget()
        badges.forgetCosmetics()
        askSevenTvAgain()
        // Pictures of the look back at the year that were shared, and a photo left by the camera app.
        PICTURE_DIRS.forEach { context.cacheDir.resolve(it).deleteRecursively() }
    }

    private companion object {
        const val TAG = "StorageUsage"

        /** Where `ChatterApp` keeps the log and the crashes. */
        val LOG_DIRS = listOf("log", "crashes")

        /** Under the cache. */
        val PICTURE_DIRS = listOf(SHARED_FOLDER, CAMERA_FOLDER)
    }
}
