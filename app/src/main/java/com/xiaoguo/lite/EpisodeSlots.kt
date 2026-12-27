// SPDX-License-Identifier: GPL-3.0-only
// Preload warm-up, buffer rule and keeping the episode just left follow HongguoAndroid (GPL-3.0).
package com.xiaoguo.lite

import android.os.SystemClock
import android.util.Log
import com.xiaoguo.lite.api.service.ProgressiveMedia
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlin.concurrent.thread

private const val WARM_BYTES = 512L * 1024
private const val KEEP_MS = 2 * 60_000L

/** Enough of the current episode is in hand to spend bandwidth on the next one. */
internal fun enoughBuffered(aheadMs: Long, remainingMs: Long) =
    aheadMs >= 5_000 || (remainingMs > 0 && aheadMs >= remainingMs)

/** Closing deletes cached files, so it is done off the main thread. */
internal fun release(video: PreparedVideo) {
    video.session?.let { session -> thread { session.close() } }
}

/**
 * Opens the next episode ahead of time and reads its beginning. It keeps opening if the person swipes
 * before it is done, so the player can wait for the rest instead of starting over. Main thread only.
 */
internal class NextEpisode(private val scope: CoroutineScope) {
    private var page = -1
    private var job: Deferred<PreparedVideo?>? = null
    private var readyAt = 0L
    private var warming: Job? = null
    @Volatile
    private var warmReader: ProgressiveMedia.Reader? = null

    // The video address is signed and expires, so an old one is not worth trying.
    fun has(target: Int) = job != null && page == target &&
            (job?.isCompleted != true || SystemClock.elapsedRealtime() - readyAt < 5 * 60_000)

    fun start(target: Int, load: suspend () -> PreparedVideo) {
        if (has(target)) return
        close()
        page = target
        val opening = scope.async {
            try {
                load().also { readyAt = SystemClock.elapsedRealtime() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logFailure("preload failed; it will load normally", e)
                null
            }
        }
        job = opening
        warming = scope.launch { opening.await()?.session?.let { warm(it) } }
    }

    private suspend fun warm(session: ProgressiveMedia.Session) {
        val started = SystemClock.elapsedRealtime()
        try {
            runInterruptible(Dispatchers.IO) {
                session.newReader().use { reader ->
                    warmReader = reader
                    val buffer = ByteArray(64 * 1024)
                    val end = minOf(session.length(), WARM_BYTES)
                    var at = 0L
                    while (at < end) {
                        val count = reader.read(
                            at,
                            buffer,
                            0,
                            minOf(buffer.size.toLong(), end - at).toInt()
                        )
                        if (count <= 0) break
                        at += count
                    }
                }
            }
            Log.i("XGPlay", "preload warmed: ${SystemClock.elapsedRealtime() - started} ms")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            logFailure("preload warm-up failed", e)
        }
    }

    /** The warm-up holds the download turn, so it must stop as soon as the player wants the episode. */
    private fun stopWarm() {
        warming?.cancel()
        warming = null
        warmReader?.close()
        warmReader = null
    }

    /** Hands the video over, waiting if it is still opening; the caller then closes its session. */
    suspend fun take(target: Int): PreparedVideo? {
        // Going somewhere else: stop the unwanted preload so it does not slow down this episode.
        if (!has(target)) {
            close(); return null
        }
        val taken = job ?: return null
        stopWarm()
        job = null
        try {
            return taken.await()
        } catch (e: CancellationException) {
            discard(taken)
            throw e
        }
    }

    fun close() {
        stopWarm()
        job?.let(::discard)
        job = null
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun discard(old: Deferred<PreparedVideo?>) {
        old.cancel()
        // Runs at once if it had already finished, and then there is a session to close.
        old.invokeOnCompletion { failure ->
            if (failure == null) old.getCompleted()?.let(::release)
        }
    }
}

/**
 * Keeps the last episodes left open for a short while, so swiping back reuses what was downloaded.
 * Two places, because the one being returned to must survive the one being left. Main thread only.
 */
internal class LeftEpisodes {
    private class Left(val page: Int, val video: PreparedVideo, val at: Long)

    private val kept = ArrayDeque<Left>()

    fun keep(page: Int, video: PreparedVideo) {
        val session = video.session
        if (session == null || !session.hasCachedBlocks() || session.retainedIndexBytes() > 8L * 1024 * 1024) {
            release(video)
            return
        }
        take(page)?.let(::release)
        kept.addLast(Left(page, video, SystemClock.elapsedRealtime()))
        while (kept.size > 2) release(kept.removeFirst().video)
    }

    /** The caller owns the video it gets. */
    fun take(page: Int): PreparedVideo? {
        val found = kept.firstOrNull { it.page == page } ?: return null
        kept.remove(found)
        if (SystemClock.elapsedRealtime() - found.at < KEEP_MS) return found.video
        release(found.video)
        return null
    }

    fun close() {
        kept.forEach { release(it.video) }
        kept.clear()
    }
}
