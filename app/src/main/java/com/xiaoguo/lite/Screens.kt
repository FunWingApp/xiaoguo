// SPDX-License-Identifier: GPL-3.0-only
package com.xiaoguo.lite

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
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
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** A paged list that survives switching tabs and opening the player. */
class Feed(private val load: suspend (Int) -> Listing, private val firstPage: Int) {
    var shows by mutableStateOf<List<Show>>(emptyList())
    var next by mutableStateOf<Int?>(firstPage)
    var loading by mutableStateOf(false)
    var failed by mutableStateOf(false)

    suspend fun more() {
        val page = next ?: return
        if (loading) return
        loading = true
        failed = false
        try {
            val result = load(page)
            shows = (shows + result.shows).distinctBy { it.id }
            next = result.next
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { failed = true }
        finally { loading = false }
    }
}

class Browser {
    var category by mutableStateOf(Category.ALL)
    private val popular = Category.entries.associateWith { category -> Feed({ Catalog.popular(category, it) }, 1) }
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
    when {
        feed.loading -> Box(Modifier.fillMaxWidth().padding(20.dp), Alignment.Center) { CircularProgressIndicator() }
        feed.failed -> Message(t("Could not load. Check the connection.", "加载失败，请检查网络。")) { scope.launch { feed.more() } }
        feed.shows.isEmpty() -> Message(empty)
        feed.next != null -> Box(Modifier.fillMaxWidth().padding(12.dp), Alignment.Center) {
            Pill(t("Load more", "加载更多")) { scope.launch { feed.more() } }
        }
    }
}

@Composable
private fun Categories(browser: Browser) {
    LazyRow(Modifier.padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(Category.entries) { category ->
            Pill(t(category.en, category.zh), selected = browser.category == category) { browser.category = category }
        }
    }
}

@Composable
private fun LoadFirst(feed: Feed) = LaunchedEffect(feed) { if (feed.shows.isEmpty()) feed.more() }

@Composable
fun PhoneApp(browser: Browser, play: (Watch) -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val tabs = listOf("🔥" to t("Popular", "热播"), "🔍" to t("Search", "搜索"), "★" to t("Library", "追剧"), "⚙" to t("Settings", "设置"))
    Scaffold(bottomBar = {
        NavigationBar {
            tabs.forEachIndexed { index, (icon, label) ->
                NavigationBarItem(selected = tab == index, onClick = { tab = index }, icon = { Text(icon) }, label = { Text(label) })
            }
        }
    }) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (tab) {
                0 -> Column {
                    Categories(browser)
                    val feed = browser.feed
                    LoadFirst(feed)
                    key(browser.category) {
                        LazyColumn {
                            items(feed.shows, key = { it.id }) { show -> ShowRow(show) { play(Store.resume(show)) } }
                            item { FeedFooter(feed, t("Nothing here yet", "暂无内容")) }
                        }
                    }
                }
                1 -> Search(browser, play)
                2 -> LazyColumn {
                    if (Store.history.isNotEmpty()) item { Heading(t("Continue watching", "继续观看")) }
                    items(Store.history.take(10), key = { "h" + it.show.id }) { ShowRow(it.show, episodeNote(it)) { play(it) } }
                    item { Heading(t("Followed", "我的追剧")) }
                    if (Store.followed.isEmpty()) item { Message(t("Tap Follow in the player to keep a show here", "在播放页点“追剧”即可收藏")) }
                    items(Store.followed, key = { "f" + it.id }) { ShowRow(it) { play(Store.resume(it)) } }
                }
                else -> Settings()
            }
        }
    }
}

@Composable
private fun Search(browser: Browser, play: (Watch) -> Unit) {
    val focus = LocalFocusManager.current
    Column {
        OutlinedTextField(
            value = browser.query, onValueChange = { browser.query = it }, singleLine = true,
            label = { Text(t("Show name", "剧名")) }, modifier = Modifier.fillMaxWidth().padding(12.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { browser.search(); focus.clearFocus() }),
        )
        browser.results?.let { feed ->
            LoadFirst(feed)
            LazyColumn {
                items(feed.shows, key = { it.id }) { show -> ShowRow(show) { play(Store.resume(show)) } }
                item { FeedFooter(feed, t("No results", "没有找到")) }
            }
        }
    }
}

/** TV has no search: Watch (continue + popular), Library (followed) and Settings. */
@Composable
fun TvApp(browser: Browser, play: (Watch) -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val menu = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { menu.requestFocus() } }
    BackHandler(enabled = tab != 0) { tab = 0 }
    Column(Modifier.fillMaxSize().padding(horizontal = 40.dp, vertical = 24.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            listOf(t("Watch", "观看"), t("Library", "追剧"), t("Settings", "设置")).forEachIndexed { index, label ->
                Pill(label, if (index == tab) Modifier.focusRequester(menu) else Modifier, selected = tab == index) { tab = index }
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
                            LazyRow { items(Store.history.take(10), key = { it.show.id }) { ShowCard(it.show, episodeNote(it)) { play(it) } } }
                        }
                    }
                    wide { Column { Heading(t("Popular", "热播")); Categories(browser) } }
                    items(feed.shows, key = { it.id }) { show -> ShowCard(show) { play(Store.resume(show)) } }
                    wide { FeedFooter(feed, t("Nothing here yet", "暂无内容")) }
                }
            }
            1 -> TvGrid {
                wide { Heading(t("Followed", "我的追剧")) }
                if (Store.followed.isEmpty()) wide { Message(t("Follow a show from the player", "在播放页点“追剧”即可收藏")) }
                items(Store.followed, key = { it.id }) { show -> ShowCard(show) { play(Store.resume(show)) } }
            }
            else -> Settings()
        }
    }
}

@Composable
private fun TvGrid(content: LazyGridScope.() -> Unit) =
    LazyVerticalGrid(GridCells.Adaptive(150.dp), Modifier.fillMaxSize(), content = content)

private fun LazyGridScope.wide(content: @Composable () -> Unit) =
    item(span = { GridItemSpan(maxLineSpan) }) { content() }

@Composable
private fun Heading(text: String) = Text(text, Modifier.padding(12.dp), style = MaterialTheme.typography.titleLarge)

@Composable
private fun Settings() {
    Column(Modifier.padding(16.dp).widthIn(max = 520.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Heading(t("Settings", "设置"))
        Pill(t("Auto-play next episode: ", "自动连播：") + if (Store.autoNext) t("On", "开") else t("Off", "关"),
            Modifier.fillMaxWidth()) { Store.autoNext = !Store.autoNext }
        Pill(t("Playback speed: ", "播放倍速：") + "${Store.speed}×", Modifier.fillMaxWidth()) {
            Store.speed = Store.speeds[(Store.speeds.indexOf(Store.speed) + 1) % Store.speeds.size]
        }
        var cleared by remember { mutableStateOf(false) }
        Pill(if (cleared) t("Watch history cleared", "观看记录已清除") else t("Clear watch history", "清除观看记录"),
            Modifier.fillMaxWidth()) { Store.clearHistory(); cleared = true }
        Text("XiaoGuo Lite ${BuildConfig.VERSION_NAME} · GPL-3.0", Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall)
    }
}
