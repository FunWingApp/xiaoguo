// SPDX-License-Identifier: GPL-3.0-only
package com.xiaoguo.lite

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton

import androidx.compose.foundation.layout.width

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** A paged list that survives switching tabs and opening the player. */
class Feed(private val load: suspend (Int) -> Listing, private val firstPage: Int) {
    var shows by mutableStateOf<List<Show>>(emptyList())
    var next by mutableStateOf<Int?>(firstPage)
    var loading by mutableStateOf(false)
    var failed by mutableStateOf(false)

    /** False until the first page has arrived. */
    val started get() = next != firstPage

    suspend fun more() {
        val page = next ?: return
        if (loading) return
        loading = true
        failed = false
        try {
            val result = load(page)
            shows = (shows + result.shows).distinctBy { it.id }
            next = result.next
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failed = true
        } finally {
            loading = false
        }
    }
}

class Browser {
    /** The TV card that opened the player, so the remote can come back to it. */
    var focusKey: String? = null
    var category by mutableStateOf(Category.ALL)
    private val popular =
        Category.entries.associateWith { category -> Feed({ Catalog.popular(category, it) }, 1) }
    val feed: Feed get() = popular.getValue(category)
    var query by mutableStateOf("")
    var results by mutableStateOf<Feed?>(null)

    fun search() {
        val words = query.trim()
        results = if (words.isEmpty()) null else Feed({ Catalog.search(words, it) }, 0)
    }
}

@Composable
private fun FeedFooter(feed: Feed, empty: String) {
    val scope = rememberCoroutineScope()
    // Scrolling to the end loads the next page; no button to press.
    LaunchedEffect(feed, feed.next) { if (feed.started && !feed.failed) feed.more() }
    when {
        feed.loading || (!feed.started && !feed.failed) -> Box(
            Modifier
                .fillMaxWidth()
                .padding(20.dp),
            Alignment.Center
        ) { CircularProgressIndicator() }

        feed.failed -> Message(
            t(
                "Could not load. Check the connection.",
                "加载失败，请检查网络。"
            )
        ) { scope.launch { feed.more() } }

        feed.shows.isEmpty() -> Message(empty)
    }
}

@Composable
private fun Categories(browser: Browser, inset: Dp) {
    LazyRow(
        Modifier.padding(vertical = 8.dp), contentPadding = PaddingValues(horizontal = inset),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(Category.entries) { category ->
            Pill(
                t(category.en, category.zh),
                selected = browser.category == category
            ) { browser.category = category }
        }
    }
}

@Composable
private fun LoadFirst(feed: Feed) = LaunchedEffect(feed) { if (feed.shows.isEmpty()) feed.more() }

/** Shows the first batch as soon as it arrives, then tops up a short list once. */
@Composable
private fun LoadSearch(feed: Feed) = LaunchedEffect(feed) {
    if (feed.shows.isEmpty()) feed.more()
    if (feed.shows.size < 10 && !feed.failed) feed.more()
}

@Composable
fun PhoneApp(browser: Browser, play: (Watch) -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val tabs = listOf(
        R.drawable.ic_popular to t("Popular", "热播"),
        R.drawable.ic_search to t("Search", "搜索"),
        R.drawable.ic_library to t("Library", "追剧"),
        R.drawable.ic_settings to t("Settings", "设置")
    )
    BackHandler(enabled = tab != 0) { tab = 0 }
    Scaffold(bottomBar = {
        NavigationBar {
            tabs.forEachIndexed { index, (icon, label) ->
                NavigationBarItem(
                    selected = tab == index,
                    onClick = { tab = index },
                    icon = {
                        Icon(
                            painterResource(icon),
                            contentDescription = null,
                            modifier = Modifier.size(24.dp)
                        )
                    },
                    label = { Text(label) })
            }
        }
    }) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (tab) {
                0 -> Column {
                    Categories(browser, PhoneMargin)
                    val feed = browser.feed
                    LoadFirst(feed)
                    key(browser.category) {
                        PosterGrid {
                            if (Store.history.isNotEmpty()) wide {
                                Column {
                                    Heading(t("Continue watching", "继续观看"))
                                    LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        items(Store.history.take(10), key = { it.show.id }) {
                                            ShowCard(it.show, episodeNote(it), Modifier.width(120.dp)) { play(it) }
                                        }
                                    }
                                    Heading(t("Popular", "热播"))
                                }
                            }
                            posters(feed.shows, play)
                            wide { FeedFooter(feed, t("Nothing here yet", "暂无内容")) }
                        }
                    }
                }

                1 -> Search(browser, play)
                2 -> PosterGrid {
                    wide { Heading(t("Followed", "我的追剧")) }
                    if (Store.followed.isEmpty()) wide {
                        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                            Message(t("Tap the star in the player to keep a show here", "在播放页点星标即可收藏"))
                            Pill(t("Browse popular", "看看热播"), selected = true) { tab = 0 }
                        }
                    }
                    posters(Store.followed, play)
                    if (Store.history.isNotEmpty()) wide { Heading(t("Recently watched", "最近观看")) }
                    items(Store.history.take(30), key = { "h" + it.show.id }) {
                        ShowCard(it.show, episodeNote(it), Modifier.fillMaxWidth()) { play(it) }
                    }
                }

                else -> Settings(Modifier.padding(horizontal = PhoneMargin, vertical = 8.dp))
            }
        }
    }
}

@Composable
private fun PosterGrid(content: LazyGridScope.() -> Unit) = LazyVerticalGrid(
    GridCells.Adaptive(104.dp), Modifier.fillMaxSize(),
    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp), content = content
)

private fun LazyGridScope.posters(shows: List<Show>, play: (Watch) -> Unit) =
    items(shows, key = { it.id }) { show ->
        ShowCard(show, modifier = Modifier.fillMaxWidth()) { play(Store.resume(show)) }
    }

@Composable
private fun Search(browser: Browser, play: (Watch) -> Unit) {
    val focus = LocalFocusManager.current
    val field = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (browser.results == null) runCatching { field.requestFocus() } }
    LaunchedEffect(Unit) { Catalog.warmUp() }
    Column {
        OutlinedTextField(
            value = browser.query,
            onValueChange = { browser.query = it },
            singleLine = true,
            label = { Text(t("Show name", "剧名")) },
            leadingIcon = { Icon(painterResource(R.drawable.ic_search), null) },
            trailingIcon = if (browser.query.isEmpty()) null else {
                { IconButton(onClick = { browser.query = ""; browser.results = null }) { Text("✕") } }
            },
            shape = RoundedCornerShape(28.dp),
            modifier = Modifier
                .focusRequester(field)
                .fillMaxWidth()
                .padding(horizontal = PhoneMargin, vertical = 12.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { browser.search(); focus.clearFocus() }),
        )
        browser.results?.let { feed ->
            LoadSearch(feed)
            PosterGrid {
                posters(feed.shows, play)
                wide { FeedFooter(feed, t("No results", "没有找到")) }
            }
        }
    }
}

/** TV tabs: Watch (continue + popular), Search, Library (followed) and Settings. */
@Composable
fun TvApp(browser: Browser, play: (Watch) -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val menu = remember { FocusRequester() }
    LaunchedEffect(tab) {
        // Coming back from the player: give the card a moment to claim focus first.
        if (browser.focusKey != null) {
            delay(400)
            if (browser.focusKey == null) return@LaunchedEffect
            browser.focusKey = null
        }
        runCatching { menu.requestFocus() }
    }
    BackHandler(enabled = tab != 0) { tab = 0 }
    Column(Modifier
        .fillMaxSize()
        .padding(horizontal = TvMarginX, vertical = TvMarginY)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            listOf(
                t("Watch", "观看"),
                t("Search", "搜索"),
                t("Library", "追剧"),
                t("Settings", "设置")
            ).forEachIndexed { index, label ->
                Pill(
                    label,
                    if (index == tab) Modifier.focusRequester(menu) else Modifier,
                    selected = tab == index
                ) { tab = index }
            }
        }
        when (tab) {
            0 -> {
                val feed = browser.feed
                LoadFirst(feed)
                TvGrid {
                    if (Store.history.isNotEmpty()) {
                        wide { Heading(t("Continue watching", "继续观看")) }
                        wide {
                            LazyRow {
                                items(
                                    Store.history.take(10),
                                    key = { it.show.id }) {
                                    TvCard(browser, "h" + it.show.id, it.show, episodeNote(it)) { play(it) }
                                }
                            }
                        }
                    }
                    wide { Column { Heading(t("Popular", "热播")); Categories(browser, 8.dp) } }
                    items(feed.shows, key = { it.id }) { show ->
                        TvCard(browser, show.id, show) { play(Store.resume(show)) }
                    }
                    wide { FeedFooter(feed, t("Nothing here yet", "暂无内容")) }
                }
            }

            1 -> TvSearch(browser, play)
            2 -> TvGrid {
                wide { Heading(t("Followed", "我的追剧")) }
                if (Store.followed.isEmpty()) wide {
                    Message(
                        t(
                            "Follow a show from the player",
                            "在播放页点“追剧”即可收藏"
                        )
                    )
                }
                items(Store.followed, key = { it.id }) { show ->
                    TvCard(browser, show.id, show) { play(Store.resume(show)) }
                }
            }

            else -> Settings(Modifier.padding(vertical = 8.dp))
        }
    }
}

@Composable
private fun TvCard(
    browser: Browser, key: String, show: Show, note: String = "", onClick: () -> Unit
) {
    val focus = remember { FocusRequester() }
    ShowCard(show, note, Modifier.focusRequester(focus)) { browser.focusKey = key; onClick() }
    if (browser.focusKey == key) LaunchedEffect(Unit) {
        delay(50)
        if (runCatching { focus.requestFocus() }.isSuccess) browser.focusKey = null
    }
}

@Composable
private fun TvSearch(browser: Browser, play: (Watch) -> Unit) {
    var typing by remember { mutableStateOf(false) }
    val feed = browser.results
    LaunchedEffect(Unit) { Catalog.warmUp() }
    if (feed != null) LoadSearch(feed)
    TvGrid {
        wide {
            val words = browser.query.ifBlank { t("Search for a show", "搜索剧集") }
            Pill("🔍  $words", Modifier
                .fillMaxWidth()
                .padding(12.dp)) { typing = true }
        }
        if (feed != null) {
            items(
                feed.shows,
                key = { it.id }) { show -> TvCard(browser, show.id, show) { play(Store.resume(show)) } }
            wide { FeedFooter(feed, t("No results", "没有找到")) }
        }
    }
    if (typing) SearchDialog(browser) { typing = false }
}

/** Typing happens in a dialog, so the on-screen keyboard only opens when asked for. */
@Composable
private fun SearchDialog(browser: Browser, onDone: () -> Unit) {
    val field = remember { FocusRequester() }
    fun submit() {
        browser.search(); onDone()
    }
    Dialog(onDismissRequest = onDone) {
        Surface(shape = MaterialTheme.shapes.large, color = Panel) {
            val focus = LocalFocusManager.current
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = browser.query,
                    onValueChange = { browser.query = it },
                    singleLine = true,
                    label = { Text(t("Show name", "剧名")) },
                    // A text field keeps the D-pad to itself; let "down" reach the button.
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(field)
                        .onPreviewKeyEvent {
                            val key = it.nativeKeyEvent
                            key.action == KeyEvent.ACTION_DOWN && key.keyCode == KeyEvent.KEYCODE_DPAD_DOWN &&
                                    focus.moveFocus(FocusDirection.Down)
                        },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { submit() }),
                )
                Pill(t("Search", "搜索"), Modifier.fillMaxWidth()) { submit() }
                LaunchedEffect(Unit) { runCatching { field.requestFocus() } }
            }
        }
    }
}

@Composable
private fun TvGrid(content: LazyGridScope.() -> Unit) =
    LazyVerticalGrid(
        GridCells.Adaptive(150.dp), Modifier.fillMaxSize(),
        contentPadding = PaddingValues(8.dp), content = content
    )

private fun LazyGridScope.wide(content: @Composable () -> Unit) =
    item(span = { GridItemSpan(maxLineSpan) }) { content() }

@Composable
private fun Heading(text: String) =
    Text(text, Modifier.padding(8.dp, 12.dp), style = MaterialTheme.typography.titleLarge)

@Composable
private fun Settings(modifier: Modifier) {
    Column(modifier.widthIn(max = 520.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Heading(t("Settings", "设置"))
        SwitchRow(t("Scrolling comments", "滚动评论"), Store.danmaku) {
            Store.danmaku = !Store.danmaku
        }
        Text(
            t("Video quality (lower loads faster)", "画质（越低加载越快）"),
            Modifier.padding(horizontal = 8.dp)
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Qualities.forEach { quality ->
                Pill(qualityLabel(quality), selected = Store.quality == quality) {
                    Store.quality = quality
                }
            }
        }
    }
}
