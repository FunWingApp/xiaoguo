// SPDX-License-Identifier: GPL-3.0-only
// Read-only, anonymous episode comments, reduced from the original EpisodeCommentClient.
package com.xiaoguo.lite

import com.xiaoguo.lite.api.core.PlayerSign
import com.xiaoguo.lite.api.playback.AndroidPlaybackProfile
import com.xiaoguo.lite.api.playback.Signer
import com.xiaoguo.lite.api.service.PlaybackDevice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException

data class Comment(val id: String, val author: String, val text: String, val likes: Int)
data class CommentPage(val comments: List<Comment>, val cursor: String?)

object Comments {
    private const val HOST = "api5-normal-sinfonlinea.fqnovel.com"

    suspend fun page(showId: String, episodeId: String, cursor: String?): CommentPage =
        runInterruptible(Dispatchers.IO) {
            val path = "/novel/commentapi/comment/list/$episodeId/v1/"
            val body = JSONObject()
                .put("aid", 8662).put("comment_source", 4).put("server_channel", 18)
                .put("group_id", episodeId).put("group_type", 30).put("comment_type", 4)
                .put("sort", 1).put("count", 20).put("need_count", true)
                .put("cursor", cursor.orEmpty()).put("compliance_status", 0)
                .put(
                    "business_param",
                    JSONObject().put("book_id", showId).put("req_type", 0).put("need_count", true)
                )
                .toString().toByteArray()
            val device = PlaybackDevice.recommendation() ?: throw IOException(
                t(
                    "Comments unavailable",
                    "评论暂不可用"
                )
            )
            val hardware = device.hardware ?: AndroidPlaybackProfile.DEFAULT_HARDWARE
            val profile = AndroidPlaybackProfile.query(hardware).apply {
                put("device_id", device.deviceId)
                put("iid", device.iid)
                if (device.cdid.isNotEmpty()) put("cdid", device.cdid)
                if (device.egdi.isNotEmpty()) put("klink_egdi", device.egdi)
            }
            val now = System.currentTimeMillis()
            val signed = Signer(mobileV5 = true).signPlayback(
                "https://$HOST$path",
                profile.toSortedMap(),
                body,
                now
            )
            val url = signed.url.toHttpUrl()
            check(url.isHttps && url.host == HOST && url.encodedPath == path)
            val headers =
                PlayerSign.headers(checkNotNull(url.encodedQuery), body, now, device.deviceId)
            headers.putAll(signed.headers)
            headers["x-ss-req-ticket"] = checkNotNull(url.queryParameter("_rticket"))
            val request = Request.Builder().url(url)
                .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .apply {
                    headers.forEach { (name, value) -> header(name, value) }
                    header("User-Agent", hardware.userAgent())
                    header("Accept", "application/json")
                    header("Comment-Source", "4")
                    header("Server-Channel", "18")
                    header("Sdk-Version", "2")
                    header("x-xs-from-web", "0")
                    if (device.cookie.isNotEmpty()) header("Cookie", device.cookie)
                }.build()
            val root = Catalog.http.newCall(request).execute().use {
                if (it.code != 200) throw IOException("HTTP ${it.code}")
                JSONObject(it.body?.string().orEmpty())
            }
            if (root.optString("code") != "0") throw IOException(
                t(
                    "Comments unavailable",
                    "评论暂不可用"
                )
            )
            parse(root.optJSONObject("data") ?: JSONObject(), episodeId, cursor)
        }

    private fun parse(data: JSONObject, episodeId: String, cursor: String?): CommentPage {
        val rows = data.optJSONArray("data_list")
        val comments = (0 until (rows?.length() ?: 0)).mapNotNull { i ->
            val row = rows?.optJSONObject(i)?.optJSONObject("comment") ?: return@mapNotNull null
            val common = row.optJSONObject("common") ?: return@mapNotNull null
            if (common.has("status") && common.optString("status") != "1") return@mapNotNull null
            // Drop rows that the server says belong to another episode.
            val group = common.optString("group_id")
            if (group.isNotEmpty() && group != "0" && group != episodeId) return@mapNotNull null
            val text = common.optJSONObject("content")?.optString("text").orEmpty()
            if (text.isEmpty()) return@mapNotNull null
            val user = common.optJSONObject("user_info")
            val author = user?.optJSONObject("base_info")?.optString("user_name").orEmpty()
                .ifEmpty { user?.optString("user_name").orEmpty() }.ifEmpty { t("Viewer", "观众") }
            Comment(
                row.optString("comment_id").ifEmpty { "$i-${text.hashCode()}" },
                author.take(120),
                text.take(2000),
                row.optJSONObject("stat")?.optInt("digg_count") ?: 0
            )
        }
        val info = data.optJSONObject("common_list_info")
        val next = info?.optString("cursor")?.takeIf {
            info.optString("has_more") in setOf("true", "1") && it.isNotEmpty() && it != cursor
        }
        return CommentPage(comments, next)
    }
}
