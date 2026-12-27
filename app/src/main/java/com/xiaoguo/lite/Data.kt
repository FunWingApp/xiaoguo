// SPDX-License-Identifier: GPL-3.0-only
// Rank page parsing adapted from the original app's WebsiteCatalog.
package com.xiaoguo.lite

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.xiaoguo.lite.api.service.AppSource
import com.xiaoguo.lite.api.service.Client
import com.xiaoguo.lite.api.service.ProgressiveMedia
import com.xiaoguo.lite.api.service.Stream
import com.xiaoguo.lite.api.util.Json
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.runInterruptible
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.IOException
import java.util.concurrent.TimeUnit

data class Show(val id: String, val title: String, val cover: String, val count: Int = 0)
data class Episode(val id: String, val index: Int, val albumId: String = "")

/** A show plus where to start: `episode` is the zero based position in the episode list. */
data class Watch(val show: Show, val episode: Int = 0, val positionMs: Long = 0)
data class Listing(val shows: List<Show>, val next: Int?)
data class PreparedVideo(
    val episodeId: String, val path: String, val requestId: Long = 0,
    val session: ProgressiveMedia.Session? = null
)

enum class Category(val route: String, val en: String, val zh: String) {
    ALL("hot-drama", "All", "全部"), REAL("hot-real-drama", "Live action", "真人剧"),
    ANIMATION("hot-comic-drama", "Animation", "漫剧"), AI("hot-ai-drama", "AI drama", "AI 剧")
}

private val ID = Regex("[0-9]{1,30}")

/** "" is the highest the show offers; the others pick the closest one available. */
val Qualities = listOf("", "1080p", "720p", "480p")
fun qualityLabel(quality: String) = quality.ifEmpty { t("Best", "最高") }

object Catalog {
    val http: OkHttpClient by lazy {
        OkHttpClient.Builder().callTimeout(25, TimeUnit.SECONDS).build()
    }

    /**
     * runInterruptible only turns InterruptedException into a cancellation. The network code reports an
     * interrupted thread as InterruptedIOException, which would reach the screen as a real failure and
     * show Retry over whatever replaced the cancelled load. A cancelled caller only gets a cancellation.
     */
    private suspend fun <T> blocking(block: () -> T): T = try {
        runInterruptible(Dispatchers.IO, block)
    } catch (e: Exception) {
        currentCoroutineContext().ensureActive()
        throw e
    }

    /** The single ranked list, from the public website. `page` starts at 1. */
    suspend fun popular(category: Category, page: Int): Listing = blocking {
        val url =
            "https://hongguoduanju.com/rank/${category.route}" + if (page > 1) "?page=$page" else ""
        val request = Request.Builder().url(url).header(
            "User-Agent",
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/141.0.0.0 Safari/537.36"
        ).build()
        val html = http.newCall(request).execute().use {
            if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
            it.body?.string().orEmpty()
        }
        val content = rankContent(html, "rank_${category.route}/page")
            ?: throw IOException(t("The list format changed", "榜单格式已变化"))
        val rows = content.optJSONArray("rankList") ?: throw IOException(
            t(
                "List unavailable",
                "榜单暂不可用"
            )
        )
        val shows = (0 until rows.length()).mapNotNull { i ->
            val row = rows.optJSONObject(i) ?: return@mapNotNull null
            val id = row.optString("seriesId").ifEmpty { row.optString("id") }
            val title = row.optString("title")
            if (!id.matches(ID) || title.isBlank()) null
            else Show(
                id,
                title,
                row.optString("cover").replace("&amp;", "&"),
                row.optInt("episodeCount")
            )
        }.distinctBy { it.id }
        val total = content.optJSONObject("pagination")?.optInt("totalPages") ?: 1
        Listing(shows, if (page < minOf(total, 100)) page + 1 else null)
    }

    private fun rankContent(html: String, loader: String): JSONObject? {
        val marker = "_ROUTER_DATA = "
        var at = html.indexOf(marker)
        while (at >= 0) {
            val root =
                runCatching { JSONTokener(html.substring(at + marker.length)).nextValue() as? JSONObject }.getOrNull()
            root?.optJSONObject("loaderData")?.optJSONObject(loader)?.optJSONObject("content")
                ?.let { return it }
            at = html.indexOf(marker, at + marker.length)
        }
        return null
    }

    /** Best effort: a failure here only means the first search does this work itself. */
    suspend fun warmUp() = runInterruptible(Dispatchers.IO) {
        runCatching { Client.warmUp() }
        Unit
    }

    suspend fun search(query: String, offset: Int): Listing = blocking {
        val started = System.currentTimeMillis()
        val page = Client.searchBatch(query, offset)
        android.util.Log.i(
            "XGSearch",
            "offset $offset: ${page.items.size} results in ${System.currentTimeMillis() - started} ms"
        )
        val shows = page.items.mapNotNull { raw ->
            val item = Json.optObj(raw) ?: return@mapNotNull null
            val id = Json.optStr(item["series_id"], "")
            if (id.isBlank()) null else Show(
                id, Json.optStr(item["title"], id),
                Json.optStr(item["cover"], ""), Json.optInt(item["episode_cnt"], 0)
            )
        }
        Listing(shows, if (page.hasMore && page.nextSkip > offset) page.nextSkip else null)
    }

    suspend fun episodes(showId: String): List<Episode> = blocking {
        val started = System.currentTimeMillis()
        val result = Client.getEpisodes(showId)
        android.util.Log.i("XGPlay", "episode list: ${System.currentTimeMillis() - started} ms")
        val meta = Json.optObj(result["meta"]) ?: emptyMap<String, Any>()
        val album = Json.optInt(meta["content_type"], 0) == 1003
        Json.optArr(result["episodes"]).mapNotNull { raw ->
            val item = Json.optObj(raw) ?: return@mapNotNull null
            val id = Json.optStr(item["vid"], "")
            if (id.isBlank()) null else Episode(
                id,
                Json.optInt(item["index"], 0),
                if (album) showId else ""
            )
        }.sortedBy { it.index }
            .ifEmpty { throw IOException(t("No episodes available", "暂无剧集")) }
    }

    /** Streams while downloading; falls back to a full download for files that cannot be streamed. */
    suspend fun prepare(episode: Episode, showId: String): PreparedVideo {
        val context = currentCoroutineContext()
        val quality = Store.quality
        var session: ProgressiveMedia.Session? = null
        var handedOff = false
        try {
            val video = blocking {
                Stream.cachedPath(episode.id, quality)
                    ?.let { return@blocking PreparedVideo(episode.id, it) }
                var opening = true
                val started = System.currentTimeMillis()
                val listener = object : Stream.Progress {
                    override fun update(stage: String, done: Long, total: Long) = Unit
                    override fun isCancelled(): Boolean =
                        Thread.currentThread().isInterrupted || (opening && !context.isActive)
                }
                val track =
                    if (episode.albumId.isEmpty()) AppSource.fetch(episode.id, quality, showId)
                    else AppSource.fetchAlbumChild(episode.id, quality, episode.albumId)
                val resolved = System.currentTimeMillis()
                android.util.Log.i(
                    "XGPlay",
                    "address: ${resolved - started} ms; asked ${quality.ifEmpty { "best" }}, "
                            + "got ${track.definition}, ${track.size / 1024} KB"
                )
                try {
                    session = ProgressiveMedia.open(track, listener)
                    android.util.Log.i(
                        "XGPlay", "open file: ${System.currentTimeMillis() - resolved} ms, "
                                + "${(session?.downloadedBytes() ?: 0) / 1024} KB"
                    )
                    opening = false
                    PreparedVideo(episode.id, "", session = session)
                } catch (e: ProgressiveMedia.UnsupportedException) {
                    android.util.Log.i(
                        "XGPlay",
                        "cannot stream (${e.message}); downloading the whole file"
                    )
                    PreparedVideo(episode.id, Stream.prepare(episode.id, quality, track, listener))
                }
            }
            handedOff = true
            return video
        } finally {
            if (!handedOff) session?.close()
        }
    }
}

/** Everything is kept on this device only. Phone and TV are deliberately not synchronised. */
object Store {
    private lateinit var prefs: SharedPreferences
    var followed by mutableStateOf<List<Show>>(emptyList()); private set
    var history by mutableStateOf<List<Watch>>(emptyList()); private set
    private var danmakuState by mutableStateOf(true)

    private var qualityState by mutableStateOf("")
    var quality: String
        get() = qualityState
        set(value) {
            qualityState = value; prefs.edit().putString("quality", value).apply()
        }

    var danmaku: Boolean
        get() = danmakuState
        set(value) {
            danmakuState = value; prefs.edit().putBoolean("danmaku", value).apply()
        }

    fun init(context: Context) {
        prefs = context.getSharedPreferences("lite", Context.MODE_PRIVATE)
        danmakuState = prefs.getBoolean("danmaku", true)
        qualityState = prefs.getString("quality", "").orEmpty().takeIf { it in Qualities }.orEmpty()
        followed = read("followed").map { it.first }
        history = read("history").map { (show, json) ->
            Watch(
                show,
                json.optInt("ep"),
                json.optLong("pos")
            )
        }
    }

    fun toggleFollow(show: Show) {
        followed =
            if (followed.any { it.id == show.id }) followed.filterNot { it.id == show.id } else listOf(
                show
            ) + followed
        write("followed", followed.map { json(it) })
    }

    fun record(watch: Watch) {
        history = (listOf(watch) + history.filterNot { it.show.id == watch.show.id }).take(50)
        write(
            "history",
            history.map { json(it.show).put("ep", it.episode).put("pos", it.positionMs) })
    }

    fun resume(show: Show): Watch =
        history.firstOrNull { it.show.id == show.id }?.copy(show = show) ?: Watch(show)

    fun json(show: Show): JSONObject = JSONObject().put("id", show.id).put("title", show.title)
        .put("cover", show.cover).put("count", show.count)

    fun show(json: JSONObject): Show? {
        val id = json.optString("id")
        val title = json.optString("title").take(300)
        val cover = json.optString("cover").takeIf { it.startsWith("https://") }.orEmpty()
        return if (id.matches(ID) && title.isNotBlank()) Show(
            id,
            title,
            cover,
            json.optInt("count")
        ) else null
    }

    private fun read(key: String): List<Pair<Show, JSONObject>> {
        val array = runCatching { JSONArray(prefs.getString(key, "[]")) }.getOrElse { JSONArray() }
        return (0 until array.length()).mapNotNull { i ->
            array.optJSONObject(i)?.let { json -> show(json)?.let { it to json } }
        }
    }

    private fun write(key: String, rows: List<JSONObject>) =
        prefs.edit().putString(key, JSONArray(rows).toString()).apply()
}
