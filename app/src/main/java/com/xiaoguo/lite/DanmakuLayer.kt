// SPDX-License-Identifier: GPL-3.0-only
package com.xiaoguo.lite

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val LANES = 5
private const val CROSS_MS = 8000f
private const val LOOKBACK_MS = 20_000L

private class Placed(val offsetMs: Long, val lane: Int, val layout: TextLayoutResult)

private class Lanes {
    val items = LinkedHashMap<String, Placed>()
    val last = arrayOfNulls<Placed>(LANES)
    var position = 0L
    fun reset() {
        items.clear(); last.fill(null)
    }
}

/** Bullet comments scrolling right to left, timed to the video. They freeze when it is paused. */
@Composable
fun DanmakuLayer(player: Player, showId: String, episodeId: String, modifier: Modifier = Modifier) {
    val loader = remember(episodeId) { DanmakuLoader(DanmakuApi.repository, showId, episodeId, 0L) }
    val lanes = remember(episodeId) { Lanes() }
    val measurer = rememberTextMeasurer()
    var position by remember(episodeId) { mutableLongStateOf(0L) }
    LaunchedEffect(loader) {
        while (true) {
            val duration = player.duration
            if (duration > 0) {
                loader.durationMs = duration
                val at = player.currentPosition
                withContext(Dispatchers.IO) { loader.loadUpTo(at) }
            }
            delay(1000)
        }
    }
    LaunchedEffect(loader) {
        while (true) withFrameMillis { position = player.currentPosition }
    }
    val style = TextStyle(
        color = Color.White,
        fontSize = 17.sp,
        shadow = Shadow(Color.Black, Offset(1f, 1f), 4f)
    )
    Canvas(modifier) {
        val now = position
        // After a seek the old lane bookings no longer apply.
        if (now < lanes.position - 500 || now > lanes.position + 2000) lanes.reset()
        lanes.position = now
        lanes.items.values.removeAll { it.offsetMs < now - LOOKBACK_MS }
        val speed = size.width / CROSS_MS
        val gap = 24.dp.toPx()
        for (comment in loader.between(now - LOOKBACK_MS, now + 1)) {
            val offset = comment.original.offsetMs
            val key = "$offset:${comment.text}"
            if (key in lanes.items) continue
            val layout = measurer.measure(
                comment.text.replace('\n', ' ').take(60),
                style,
                softWrap = false,
                maxLines = 1
            )
            // A lane is free once its previous comment has fully entered the screen. Otherwise drop this one.
            val lane =
                lanes.last.indexOfFirst { it == null || (offset - it.offsetMs) * speed > it.layout.size.width + gap }
            val placed = Placed(offset, lane, layout)
            lanes.items[key] = placed
            if (lane >= 0) lanes.last[lane] = placed
        }
        for (item in lanes.items.values) {
            val x = size.width - (now - item.offsetMs) * speed
            if (item.lane < 0 || x + item.layout.size.width < 0) continue
            drawText(
                item.layout,
                topLeft = Offset(x, 110.dp.toPx() + item.lane * item.layout.size.height * 1.3f)
            )
        }
    }
}
