// SPDX-License-Identifier: GPL-3.0-only
package com.xiaoguo.lite

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlin.concurrent.thread
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun PlayerScreen(start: Watch, tv: Boolean, onClose: () -> Unit) {
    var episodes by remember { mutableStateOf<List<Episode>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    BackHandler(onBack = onClose)
    LaunchedEffect(attempt) {
        error = null
        try { episodes = Catalog.episodes(start.show.id) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = t("Could not load episodes. Check the connection.", "剧集加载失败，请检查网络。") }
    }
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        when {
            episodes.isNotEmpty() -> Playing(start, episodes, tv, onClose)
            error != null -> Message(error!!) { attempt++ }
            else -> CircularProgressIndicator()
        }
    }
}

private enum class Sheet { EPISODES, COMMENTS, SEND }

@OptIn(UnstableApi::class)
@Composable
private fun Playing(start: Watch, episodes: List<Episode>, tv: Boolean, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val show = start.show
    val first = start.episode.coerceIn(0, episodes.lastIndex)
    val pager = rememberPagerState(initialPage = first) { episodes.size }
    val page = pager.settledPage
    val player = remember {
        ExoPlayer.Builder(context).setHandleAudioBecomingNoisy(true).setAudioAttributes(
            AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true,
        ).build()
    }
    var loaded by remember { mutableIntStateOf(-1) }
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var resumeAt by remember { mutableStateOf(first to start.positionMs) }
    var position by remember { mutableLongStateOf(0) }
    var duration by remember { mutableLongStateOf(0) }
    var playing by remember { mutableStateOf(true) }
    var buffering by remember { mutableStateOf(true) }
    var controls by remember { mutableStateOf(true) }
    var touched by remember { mutableIntStateOf(0) }
    var sheet by remember { mutableStateOf<Sheet?>(null) }
    val rootFocus = remember { FocusRequester() }
    val playFocus = remember { FocusRequester() }

    fun save() {
        // A finished episode restarts from the beginning next time.
        val at = if (player.playbackState == Player.STATE_ENDED) 0L else player.currentPosition.coerceAtLeast(0)
        if (loaded >= 0) Store.record(Watch(show, loaded, at))
    }
    fun go(target: Int) {
        if (target in episodes.indices) scope.launch { pager.animateScrollToPage(target) }
    }
    fun toggle() { if (player.isPlaying) player.pause() else player.play() }
    fun seekBy(ms: Long) = player.seekTo((player.currentPosition + ms).coerceAtLeast(0))

    val currentPage by rememberUpdatedState(page)
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                buffering = state == Player.STATE_BUFFERING || state == Player.STATE_IDLE
                if (state == Player.STATE_ENDED && Store.autoNext && loaded == currentPage) go(currentPage + 1)
            }
            override fun onPlayWhenReadyChanged(ready: Boolean, reason: Int) { playing = ready }
            override fun onPlayerError(e: PlaybackException) {
                resumeAt = currentPage to player.currentPosition
                error = t("Playback failed", "播放失败")
            }
        }
        player.addListener(listener)
        onDispose { player.release() }
    }
    // Declared after the release above, so it saves the position while the player is still alive.
    DisposableEffect(page) { onDispose { save(); player.stop() } }

    LaunchedEffect(page, attempt) {
        loaded = -1
        error = null
        buffering = true
        position = 0
        duration = 0
        var video: PreparedVideo? = null
        var handle: VideoSourceHandle? = null
        try {
            video = Catalog.prepare(episodes[page], show.id)
            handle = videoSourceHandleFor(video)
            player.setMediaSource(handle.mediaSource)
            if (resumeAt.first == page) player.seekTo(resumeAt.second)
            resumeAt = -1 to 0L
            player.setPlaybackSpeed(Store.speed)
            player.prepare()
            player.play()
            loaded = page
            save()
            var ticks = 0
            while (true) {
                position = player.currentPosition
                duration = player.duration.coerceAtLeast(0)
                if (++ticks % 10 == 0 && player.isPlaying) save()
                delay(500)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = t("This episode is not available right now", "本集暂时无法播放")
        } finally {
            // A slow, cancelled load must not clear the episode that replaced it.
            if (handle != null) {
                handle.cancelActiveReads()
                player.clearMediaItems()
            }
            video?.session?.let { session -> thread { session.close() } }
        }
    }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) { save(); player.pause() }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(controls, touched, playing, sheet) {
        if (controls && playing && sheet == null) { delay(5000); controls = false }
    }
    LaunchedEffect(controls, sheet) {
        if (tv && sheet == null) {
            delay(50)
            runCatching { (if (controls) playFocus else rootFocus).requestFocus() }
        }
    }
    BackHandler(enabled = tv && controls) { controls = false }

    Box(Modifier.fillMaxSize().onPreviewKeyEvent { event ->
        val native = event.nativeKeyEvent
        if (native.action != KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
        touched++
        when (native.keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> toggle()
            KeyEvent.KEYCODE_MEDIA_NEXT -> go(page + 1)
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> go(page - 1)
            else -> {
                if (controls) return@onPreviewKeyEvent false
                when (native.keyCode) {
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> controls = true
                    KeyEvent.KEYCODE_DPAD_LEFT -> seekBy(-10_000)
                    KeyEvent.KEYCODE_DPAD_RIGHT -> seekBy(10_000)
                    KeyEvent.KEYCODE_DPAD_UP -> go(page - 1)
                    KeyEvent.KEYCODE_DPAD_DOWN -> go(page + 1)
                    else -> return@onPreviewKeyEvent false
                }
            }
        }
        true
    }.focusRequester(rootFocus).focusable()) {
        // Swipe up for the next episode, down for the previous one.
        VerticalPager(pager, Modifier.fillMaxSize(), userScrollEnabled = !tv) { index ->
            Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { controls = !controls } },
                contentAlignment = Alignment.Center) {
                if (index == loaded) AndroidView(
                    factory = { PlayerView(it).apply {
                        useController = false
                        keepScreenOn = true
                        isFocusable = false
                        descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
                    } },
                    update = { it.player = player },
                    onRelease = { it.player = null },
                    modifier = Modifier.fillMaxSize(),
                ) else Text(t("Episode ${index + 1}", "第 ${index + 1} 集"), color = Color.Gray)
            }
        }
        if (buffering && error == null) CircularProgressIndicator(Modifier.align(Alignment.Center))
        error?.let { Box(Modifier.align(Alignment.Center)) { Message(it) { attempt++ } } }

        if (controls) {
            Row(Modifier.align(Alignment.TopStart).fillMaxWidth().background(Color(0x99000000))
                .statusBarsPadding().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (!tv) Pill("←", onClick = onClose)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(show.title, color = Color.White, style = MaterialTheme.typography.titleMedium)
                    Text(t("Episode ${page + 1} of ${episodes.size}", "第 ${page + 1} / ${episodes.size} 集"), color = Color.LightGray)
                }
                val followed = Store.followed.any { it.id == show.id }
                Pill(if (followed) t("★ Followed", "★ 已追") else t("☆ Follow", "☆ 追剧")) { Store.toggleFollow(show) }
            }
            Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Color(0x99000000))
                .navigationBarsPadding().padding(12.dp)) {
                Text("${clock(position)} / ${clock(duration)}", color = Color.White)
                if (tv) LinearProgressIndicator(
                    progress = { if (duration > 0) position / duration.toFloat() else 0f },
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                ) else {
                    var drag by remember { mutableStateOf<Float?>(null) }
                    Slider(
                        value = drag ?: if (duration > 0) (position / duration.toFloat()).coerceIn(0f, 1f) else 0f,
                        onValueChange = { drag = it; touched++ },
                        onValueChangeFinished = { drag?.let { player.seekTo((it * duration).toLong()) }; drag = null },
                        enabled = duration > 0,
                    )
                }
                @kotlin.OptIn(ExperimentalLayoutApi::class)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill(if (playing) t("Pause", "暂停") else t("Play", "播放"), Modifier.focusRequester(playFocus)) { toggle() }
                    if (tv) {
                        Pill(t("Previous", "上一集")) { go(page - 1) }
                        Pill(t("Next", "下一集")) { go(page + 1) }
                    }
                    Pill("${Store.speed}×") {
                        Store.speed = Store.speeds[(Store.speeds.indexOf(Store.speed) + 1) % Store.speeds.size]
                        player.setPlaybackSpeed(Store.speed)
                        touched++
                    }
                    Pill(t("Episodes", "选集")) { sheet = Sheet.EPISODES }
                    if (!tv) {
                        Pill(t("Comments", "评论")) { sheet = Sheet.COMMENTS }
                        Pill(t("Send to TV", "投到电视")) { save(); sheet = Sheet.SEND }
                    }
                }
            }
        }
    }

    sheet?.let { open ->
        Dialog(onDismissRequest = { sheet = null }) {
            Surface(shape = MaterialTheme.shapes.large, color = Panel, modifier = Modifier.heightIn(max = 520.dp)) {
                when (open) {
                    Sheet.EPISODES -> LazyVerticalGrid(GridCells.Adaptive(64.dp), Modifier.padding(12.dp),
                        state = androidx.compose.foundation.lazy.grid.rememberLazyGridState(page),
                        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(episodes.indices.toList()) { index ->
                            val focus = remember { FocusRequester() }
                            Pill("${index + 1}", Modifier.focusRequester(focus), selected = index == page) {
                                sheet = null
                                scope.launch { pager.scrollToPage(index) }
                            }
                            if (tv && index == page) LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
                        }
                    }
                    Sheet.COMMENTS -> CommentList(show.id, episodes[page].id)
                    Sheet.SEND -> SendList(Watch(show, page, player.currentPosition)) { sent ->
                        if (sent) player.pause()
                    }
                }
            }
        }
    }
}

@Composable
private fun CommentList(showId: String, episodeId: String) {
    var comments by remember(episodeId) { mutableStateOf<List<Comment>>(emptyList()) }
    var cursor by remember(episodeId) { mutableStateOf<String?>(null) }
    var request by remember(episodeId) { mutableIntStateOf(0) }
    var loading by remember(episodeId) { mutableStateOf(true) }
    var failed by remember(episodeId) { mutableStateOf(false) }
    LaunchedEffect(episodeId, request) {
        loading = true
        failed = false
        try {
            val page = Comments.page(showId, episodeId, cursor)
            comments = (comments + page.comments).distinctBy { it.id }
            cursor = page.cursor
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { failed = true }
        loading = false
    }
    LazyColumn(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Text(t("Comments", "评论"), style = MaterialTheme.typography.titleLarge) }
        items(comments, key = { it.id }) { comment ->
            Column {
                Text("${comment.author}  ♥ ${comment.likes}", color = Color.Gray, style = MaterialTheme.typography.bodySmall)
                Text(comment.text)
            }
        }
        item {
            when {
                loading -> CircularProgressIndicator()
                failed -> Message(t("Comments unavailable", "评论暂不可用")) { request++ }
                cursor != null -> Pill(t("More", "更多")) { request++ }
                comments.isEmpty() -> Text(t("No comments yet", "暂无评论"))
            }
        }
    }
}

@Composable
private fun SendList(watch: Watch, onSent: (Boolean) -> Unit) {
    val context = LocalContext.current
    var devices by remember { mutableStateOf(listOf<android.net.nsd.NsdServiceInfo>()) }
    var status by remember { mutableStateOf("") }
    val finder = remember { TvFinder(context) { devices = it } }
    val snapshot = remember { watch }
    DisposableEffect(finder) { finder.start(); onDispose { finder.stop() } }
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(t("Send to TV", "投到电视"), style = MaterialTheme.typography.titleLarge)
        if (devices.isEmpty()) Text(t("Open XiaoGuo on the TV. Both devices need the same Wi-Fi.",
            "请在电视上打开小果，并连接同一个 Wi-Fi。"))
        devices.forEach { tv ->
            Pill(tv.serviceName, Modifier.fillMaxWidth()) {
                status = t("Sending…", "发送中…")
                finder.send(tv, snapshot) { ok ->
                    status = if (ok) t("Playing on the TV", "已在电视播放") else t("Could not reach the TV", "无法连接电视")
                    onSent(ok)
                }
            }
        }
        if (status.isNotEmpty()) Text(status, color = Tangerine)
    }
}

private fun clock(ms: Long): String = "%d:%02d".format(ms / 60000, ms / 1000 % 60)
