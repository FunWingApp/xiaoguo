// SPDX-License-Identifier: GPL-3.0-only
package com.xiaoguo.lite

import androidx.compose.ui.graphics.Brush

import android.app.Activity
import android.content.pm.ActivityInfo
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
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
        try {
            episodes = Catalog.episodes(start.show.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = t("Could not load episodes. Check the connection.", "剧集加载失败，请检查网络。")
        }
    }
    Box(Modifier
        .fillMaxSize()
        .background(Color.Black), contentAlignment = Alignment.Center) {
        when {
            episodes.isNotEmpty() -> Playing(start, episodes, tv, onClose)
            error != null -> Message(error!!) { attempt++ }
            else -> CircularProgressIndicator()
        }
    }
}

/** Addresses are signed, so they are kept out of the log. */
internal fun logFailure(what: String, e: Throwable) {
    Log.w(
        "XGPlay",
        "$what: ${e.javaClass.simpleName}: ${
            e.message?.replace(
                Regex("https?://\\S+"),
                "<address>"
            )
        }\n" + Log.getStackTraceString(e).replace(Regex("https?://\\S+"), "<address>")
    )
}

private enum class Sheet { EPISODES, QUALITY, SEND }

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
        // Start after half a second is buffered; keep the usual amount buffered while playing.
        val loadControl = DefaultLoadControl.Builder().setBufferDurationsMs(
            DefaultLoadControl.DEFAULT_MIN_BUFFER_MS,
            DefaultLoadControl.DEFAULT_MAX_BUFFER_MS,
            500,
            1500,
        ).build()
        ExoPlayer.Builder(context).setLoadControl(loadControl).setHandleAudioBecomingNoisy(true)
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true,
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
    val upcoming = remember { NextEpisode(scope) }
    val left = remember { LeftEpisodes() }
    var requestedAt by remember { mutableLongStateOf(0) }
    var fullscreen by remember { mutableStateOf(false) }
    val rootFocus = remember { FocusRequester() }
    val playFocus = remember { FocusRequester() }

    fun save() {
        // A finished episode restarts from the beginning next time.
        val at =
            if (player.playbackState == Player.STATE_ENDED) 0L else player.currentPosition.coerceAtLeast(
                0
            )
        if (loaded >= 0) Store.record(Watch(show, loaded, at))
    }

    fun go(target: Int) {
        if (target in episodes.indices) scope.launch { pager.animateScrollToPage(target) }
    }

    // Reopens the episode at the same place; anything already opened has the old quality.
    fun useQuality(quality: String) {
        if (quality == Store.quality) return
        if (loaded == page) resumeAt = page to player.currentPosition
        Store.quality = quality
        upcoming.close()
        left.close()
        attempt++
    }

    fun toggle() {
        if (player.isPlaying) player.pause() else player.play()
    }

    // A short "+5 s" note, so a seek is visible even with the controls hidden.
    var seekNote by remember { mutableStateOf("") }
    var seeks by remember { mutableIntStateOf(0) }
    fun seekBy(ms: Long) {
        player.seekTo((player.currentPosition + ms).coerceAtLeast(0))
        seekNote = if (ms < 0) "−5 s" else "+5 s"
        seeks++
    }
    LaunchedEffect(seeks) { delay(700); seekNote = "" }

    val currentPage by rememberUpdatedState(page)
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                buffering = state == Player.STATE_BUFFERING || state == Player.STATE_IDLE
                if (state == Player.STATE_ENDED && loaded == currentPage) go(currentPage + 1)
            }

            override fun onRenderedFirstFrame() {
                Log.i("XGPlay", "first picture: ${SystemClock.elapsedRealtime() - requestedAt} ms")
            }

            override fun onPlayWhenReadyChanged(ready: Boolean, reason: Int) {
                playing = ready
            }

            override fun onPlayerError(e: PlaybackException) {
                resumeAt = currentPage to player.currentPosition
                logFailure("playback failed", e)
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
        requestedAt = SystemClock.elapsedRealtime()
        var video: PreparedVideo? = null
        var handle: VideoSourceHandle? = null
        try {
            // Taken only once, so a retry after a failure asks for a fresh address.
            val kept = left.take(page)
            if (kept != null) upcoming.close()
            val ready = kept ?: upcoming.take(page)
            Log.i(
                "XGPlay", "episode ${page + 1}: " + when {
                    kept != null -> "still open from before"
                    ready != null -> "preloaded, waited ${SystemClock.elapsedRealtime() - requestedAt} ms"
                    else -> "loading"
                }
            )
            video = ready ?: Catalog.prepare(episodes[page], show.id)
            handle = videoSourceHandleFor(video)
            player.setMediaSource(handle.mediaSource)
            if (resumeAt.first == page) player.seekTo(resumeAt.second)
            resumeAt = -1 to 0L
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
            logFailure("episode ${page + 1} failed", e)
            error = t("This episode is not available right now", "本集暂时无法播放")
        } finally {
            // A slow, cancelled load must not clear the episode that replaced it.
            var reusable = false
            if (handle != null) {
                // Only an episode that worked and is being left; a retry must ask for a fresh address.
                reusable = pager.settledPage != page && !handle.failed && player.playerError == null
                handle.cancelActiveReads()
                player.clearMediaItems()
            }
            video?.let { if (reusable) left.keep(page, it) else release(it) }
        }
    }

    // Once this episode is running, open the next one so that it can start without the wait.
    DisposableEffect(upcoming) { onDispose { upcoming.close(); left.close() } }
    LaunchedEffect(loaded) {
        val next = loaded + 1
        if (loaded < 0 || next !in episodes.indices) return@LaunchedEffect
        // Wait until this episode has some margin, so the next one does not slow it down.
        while (!(player.playbackState == Player.STATE_READY &&
                    enoughBuffered(
                        player.totalBufferedDuration,
                        player.duration - player.currentPosition
                    ))
        ) delay(500)
        upcoming.start(next) { left.take(next) ?: Catalog.prepare(episodes[next], show.id) }
    }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                save(); player.pause()
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(controls, touched, playing, sheet) {
        if (controls && playing && sheet == null) {
            delay(5000); controls = false
        }
    }
    LaunchedEffect(controls, sheet) {
        if (tv && sheet == null) {
            delay(50)
            runCatching { (if (controls) playFocus else rootFocus).requestFocus() }
        }
    }
    BackHandler(enabled = tv && controls) { controls = false }
    // Phone only: landscape without system bars. Leaving the player always restores portrait.
    val view = LocalView.current
    if (!tv) DisposableEffect(fullscreen) {
        val activity = context as? Activity
        val bars = activity?.let { WindowCompat.getInsetsController(it.window, view) }
        // Copy the value: onDispose runs after `fullscreen` has already changed.
        val entered = fullscreen
        if (entered) {
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            bars?.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars?.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            if (entered) {
                activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                bars?.show(WindowInsetsCompat.Type.systemBars())
                view.requestApplyInsets()
            }
        }
    }
    BackHandler(enabled = fullscreen) { fullscreen = false }

    val marginX = if (tv) TvMarginX else PhoneMargin
    val marginY = if (tv) TvMarginY else 16.dp
    Box(Modifier
        .fillMaxSize()
        .onPreviewKeyEvent { event ->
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
                        KeyEvent.KEYCODE_DPAD_LEFT -> seekBy(-5_000)
                        KeyEvent.KEYCODE_DPAD_RIGHT -> seekBy(5_000)
                        KeyEvent.KEYCODE_DPAD_UP -> go(page - 1)
                        KeyEvent.KEYCODE_DPAD_DOWN -> go(page + 1)
                        else -> return@onPreviewKeyEvent false
                    }
                }
            }
            true
        }
        .focusRequester(rootFocus)
        .focusable()) {
        // Swipe up for the next episode, down for the previous one.
        VerticalPager(pager, Modifier.fillMaxSize(), userScrollEnabled = !tv) { index ->
            Box(
                Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) { detectTapGestures(
                            // Double tap: left third back, right third forward, middle pause.
                            onDoubleTap = {
                                when {
                                    it.x < size.width / 3 -> seekBy(-5_000)
                                    it.x > size.width * 2 / 3 -> seekBy(5_000)
                                    else -> toggle()
                                }
                            },
                            onTap = { controls = !controls })
                    },
                contentAlignment = Alignment.Center
            ) {
                if (index == loaded) AndroidView(
                    factory = {
                        PlayerView(it).apply {
                            useController = false
                            keepScreenOn = true
                            isFocusable = false
                            descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
                        }
                    },
                    update = { it.player = player },
                    onRelease = { it.player = null },
                    modifier = Modifier.fillMaxSize(),
                ) else Text(t("Episode ${index + 1}", "第 ${index + 1} 集"), color = Color.Gray)
            }
        }
        if (Store.danmaku && loaded >= 0 && loaded == page) {
            DanmakuLayer(player, show.id, episodes[loaded].id, Modifier.fillMaxSize())
        }
        if (buffering && error == null) CircularProgressIndicator(Modifier.align(Alignment.Center))
        if (seekNote.isNotEmpty()) Text(
            seekNote,
            Modifier.align(Alignment.Center).background(Color(0xB3000000), MaterialTheme.shapes.large)
                .padding(20.dp, 12.dp),
            color = Color.White, style = MaterialTheme.typography.titleLarge
        )
        error?.let { Box(Modifier.align(Alignment.Center)) { Message(it) { attempt++ } } }

        if (controls) {
            // A portrait phone is too narrow for the title between the buttons, so it gets its own line.
            val wide = tv || fullscreen
            val edges = if (wide) WindowInsets.safeDrawing else steadyInsets()
            val heading: @Composable (Modifier) -> Unit = { modifier ->
                Column(modifier) {
                    Text(
                        show.title,
                        color = Color.White,
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        t(
                            "Episode ${page + 1} of ${episodes.size}",
                            "第 ${page + 1} / ${episodes.size} 集"
                        ), color = Color.LightGray,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
            Column(
                Modifier
                    .align(Alignment.TopStart)
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color(0xD9000000), Color.Transparent)))
                    .windowInsetsPadding(edges.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                    .padding(marginX, marginY)
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (!tv) IconPill(R.drawable.ic_back, t("Back", "返回")) {
                        if (fullscreen) fullscreen = false else onClose()
                    }
                    if (wide) heading(Modifier
                        .weight(1f)
                        .padding(horizontal = 12.dp))
                    else Spacer(Modifier.weight(1f))
                    val followed = Store.followed.any { it.id == show.id }
                    IconPill(
                        if (followed) R.drawable.ic_library else R.drawable.ic_star_outline,
                        if (followed) t("Unfollow", "取消追剧") else t("Follow", "追剧"),
                        tint = if (followed) Tangerine else Color.White
                    ) {
                        Store.toggleFollow(show)
                        Toast.makeText(
                            context,
                            if (followed) t("Unfollowed", "已取消追剧") else t(
                                "Followed",
                                "已追剧"
                            ),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    if (!tv) IconPill(
                        R.drawable.ic_cast,
                        t("Send to TV", "投到电视"),
                        Modifier.padding(start = 8.dp)
                    ) {
                        player.pause()
                        save()
                        sheet = Sheet.SEND
                    }
                }
                if (!wide) heading(Modifier.padding(top = 8.dp))
            }
            Column(
                Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xE6000000))))
                    .windowInsetsPadding(edges.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                    .padding(marginX, marginY)
            ) {
                Text(
                    "${clock(position)} / ${clock(duration)}",
                    color = Color.White,
                    style = MaterialTheme.typography.bodyMedium
                )
                if (tv) LinearProgressIndicator(
                    progress = { if (duration > 0) position / duration.toFloat() else 0f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                ) else {
                    var drag by remember { mutableStateOf<Float?>(null) }
                    Slider(
                        value = drag ?: if (duration > 0) (position / duration.toFloat()).coerceIn(
                            0f,
                            1f
                        ) else 0f,
                        onValueChange = { drag = it; touched++ },
                        onValueChangeFinished = {
                            drag?.let { player.seekTo((it * duration).toLong()) }; drag = null
                        },
                        enabled = duration > 0,
                    )
                }
                Row(
                    Modifier.align(Alignment.CenterHorizontally),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IconPill(
                        R.drawable.ic_previous, t("Previous episode", "上一集"),
                        tint = if (page > 0) Color.White else Color.Gray
                    ) { go(page - 1) }
                    IconPill(
                        R.drawable.ic_replay_5,
                        t("Back 5 seconds", "后退 5 秒")
                    ) { seekBy(-5_000); touched++ }
                    IconPill(
                        if (playing) R.drawable.ic_pause else R.drawable.ic_play,
                        if (playing) t("Pause", "暂停") else t("Play", "播放"),
                        Modifier.focusRequester(playFocus)
                    ) { toggle() }
                    IconPill(R.drawable.ic_forward_5, t("Forward 5 seconds", "前进 5 秒")) {
                        seekBy(
                            5_000
                        ); touched++
                    }
                    IconPill(
                        R.drawable.ic_next, t("Next episode", "下一集"),
                        tint = if (page < episodes.lastIndex) Color.White else Color.Gray
                    ) { go(page + 1) }
                }
                Row(
                    Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = if (tv) Arrangement.Center else Arrangement.Start,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Pill(
                        (if (tv) t("Episodes", "选集") else t("Ep", "选集")) + " ${page + 1}/${episodes.size}",
                        (if (tv) Modifier else Modifier.weight(1f)).padding(end = 8.dp)
                    ) { sheet = Sheet.EPISODES }
                    Pill(qualityLabel(Store.quality), Modifier.padding(end = 8.dp)) {
                        sheet = Sheet.QUALITY
                    }
                    // On TV this saves a trip out of the player to Settings.
                    if (tv) Pill(
                        if (Store.danmaku) t(
                            "Comments: On",
                            "滚动评论：开"
                        ) else t("Comments: Off", "滚动评论：关")
                    ) {
                        Store.danmaku = !Store.danmaku
                    }
                    if (!tv) Pill(
                        t("Comments", "评论"), Modifier.padding(end = 8.dp), selected = Store.danmaku
                    ) { Store.danmaku = !Store.danmaku }
                    if (!tv) IconPill(
                        if (fullscreen) R.drawable.ic_fullscreen_exit else R.drawable.ic_fullscreen,
                        if (fullscreen) t(
                            "Exit full screen",
                            "退出全屏"
                        ) else t("Rotate to full screen", "横屏全屏")
                    ) {
                        fullscreen = !fullscreen
                    }
                }
            }
        }
    }

    val episodeGrid: @Composable () -> Unit = {
        Column {
            Text(
                t("Episodes", "选集"),
                Modifier.padding(start = 16.dp, top = 12.dp),
                style = MaterialTheme.typography.titleLarge
            )
            LazyVerticalGrid(
                        GridCells.Adaptive(64.dp),
                        Modifier.padding(12.dp),
                        state = androidx.compose.foundation.lazy.grid.rememberLazyGridState(page),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(episodes.indices.toList()) { index ->
                            val focus = remember { FocusRequester() }
                            Pill(
                                "${index + 1}",
                                Modifier.focusRequester(focus),
                                selected = index == page
                            ) {
                                sheet = null
                                scope.launch { pager.scrollToPage(index) }
                            }
                            if (tv && index == page) LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
                        }
                    }
        }
    }
    if (!tv && sheet == Sheet.EPISODES) PhoneSheet({ sheet = null }, episodeGrid)
    else sheet?.let { open ->
        Dialog(onDismissRequest = { sheet = null }) {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = Panel,
                modifier = Modifier.heightIn(max = 520.dp)
            ) {
                when (open) {
                    Sheet.EPISODES -> episodeGrid()

                    Sheet.QUALITY -> Column(
                        Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            t("Video quality", "画质"),
                            style = MaterialTheme.typography.titleLarge
                        )
                        Qualities.forEach { quality ->
                            val focus = remember { FocusRequester() }
                            Pill(
                                qualityLabel(quality),
                                Modifier
                                    .fillMaxWidth()
                                    .focusRequester(focus),
                                selected = quality == Store.quality
                            ) {
                                sheet = null
                                useQuality(quality)
                            }
                            if (tv && quality == Store.quality) LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
                        }
                    }

                    Sheet.SEND -> SendList(Watch(show, page, player.currentPosition)) {
                        sheet = null
                    }
                }
            }
        }
    }
}

/** Slides up from the bottom, where the thumb already is. */
@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PhoneSheet(onDismiss: () -> Unit, content: @Composable () -> Unit) =
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Panel) { content() }

@Composable
private fun SendList(watch: Watch, onDone: () -> Unit) {
    val context = LocalContext.current
    var devices by remember { mutableStateOf(listOf<android.net.nsd.NsdServiceInfo>()) }
    var status by remember { mutableStateOf("") }
    var sent by remember { mutableStateOf(false) }
    // The TV has confirmed: show that briefly, then close.
    LaunchedEffect(sent) {
        if (sent) {
            delay(1200); onDone()
        }
    }
    val finder = remember { TvFinder(context) { devices = it } }
    val snapshot = remember { watch }
    DisposableEffect(finder) { finder.start(); onDispose { finder.stop() } }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(t("Send to TV", "投到电视"), style = MaterialTheme.typography.titleLarge)
        if (devices.isEmpty()) Text(
            t(
                "Open XiaoGuo on the TV.\nBoth devices need the same Wi-Fi.",
                "请在电视上打开小果，\n并连接同一个 Wi-Fi。"
            )
        )
        devices.forEach { tv ->
            Pill(tv.serviceName, Modifier.fillMaxWidth()) {
                status = t("Sending…", "发送中…")
                finder.send(tv, snapshot) { ok ->
                    status = if (ok) t("Sent to the TV", "已发送到电视") else t(
                        "Could not reach the TV",
                        "无法连接电视"
                    )
                    sent = ok
                }
            }
        }
        if (status.isNotEmpty()) Text(status, color = Tangerine)
    }
}

private fun clock(ms: Long): String = "%d:%02d".format(ms / 60000, ms / 1000 % 60)
