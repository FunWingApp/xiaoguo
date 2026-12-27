// SPDX-License-Identifier: GPL-3.0-only
package com.xiaoguo.lite

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage

val Ink = Color(0xFF0E1513)
val Panel = Color(0xFF1A2421)
val Tangerine = Color(0xFFFF9F1C)

/** One height for every button, and one distance from the screen edges per device. */
val ControlSize = 48.dp
val PhoneMargin = 20.dp
val TvMarginX = 48.dp
val TvMarginY = 32.dp

/**
 * Screen edges to keep clear outside full screen. The system bars are counted even while Android
 * still reports them as hidden, as can happen right after leaving full screen.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun steadyInsets(): WindowInsets =
    WindowInsets.safeDrawing.union(WindowInsets.systemBarsIgnoringVisibility)

@Composable
fun LiteTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = darkColorScheme(
        primary = Tangerine, onPrimary = Ink, secondaryContainer = Color(0xFF4A3614),
        background = Ink, surface = Panel, surfaceContainer = Panel, surfaceContainerHigh = Panel
    ),
) { Surface(Modifier.fillMaxSize(), color = Ink, content = content) }

/** Visible focus ring for remote control navigation; also works for touch. */
@Composable
fun Modifier.focusClick(onClick: () -> Unit): Modifier {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(10.dp)
    return onFocusChanged { focused = it.isFocused }
        .border(3.dp, if (focused) Color.White else Color.Transparent, shape)
        .clip(shape)
        .clickable(onClick = onClick)
}

@Composable
fun Pill(
    label: String,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    onClick: () -> Unit
) {
    Box(
        modifier
            .heightIn(min = ControlSize)
            .focusClick(onClick)
            .background(if (selected) Tangerine else Color(0xCC24332F))
            .padding(14.dp, 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = if (selected) Ink else Color.White,
            style = MaterialTheme.typography.labelLarge
        )
    }
}

@Composable
fun IconPill(
    icon: Int,
    label: String,
    modifier: Modifier = Modifier,
    tint: Color = Color.White,
    onClick: () -> Unit
) {
    Box(
        modifier
            .size(ControlSize)
            .focusClick(onClick)
            .background(Color(0xCC24332F)),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            painterResource(icon),
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(24.dp)
        )
    }
}

/** A setting with a flip switch. The whole row is one target: tap it, or press OK on a remote. */
@Composable
fun SwitchRow(label: String, checked: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .focusClick(onToggle)
            .background(Color(0xCC24332F))
            .semantics { role = Role.Switch; toggleableState = ToggleableState(checked) }
            .heightIn(min = ControlSize)
            .padding(14.dp, 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(
            label,
            Modifier.weight(1f),
            color = Color.White,
            style = MaterialTheme.typography.labelLarge
        )
        Switch(checked = checked, onCheckedChange = null)
    }
}

/** Phone row. The title wraps as far as it needs to and is never cut. */
@Composable
fun ShowRow(show: Show, note: String = "", onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .focusClick(onClick)
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Cover(show, Modifier.width(72.dp))
        Column(Modifier
            .weight(1f)
            .padding(start = 12.dp)) {
            Text(show.title, style = MaterialTheme.typography.titleMedium)
            val sub = note.ifEmpty {
                if (show.count > 0) t(
                    "${show.count} episodes",
                    "全 ${show.count} 集"
                ) else ""
            }
            if (sub.isNotEmpty()) Text(
                sub,
                color = Color.Gray,
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }
}

/** TV card: poster with the whole title underneath. */
@Composable
fun ShowCard(show: Show, note: String = "", modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(modifier
        .width(150.dp)
        .focusClick(onClick)
        .padding(6.dp)) {
        Cover(show, Modifier.fillMaxWidth())
        Text(show.title, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.titleMedium)
        if (note.isNotEmpty()) Text(
            note,
            color = Color.Gray,
            style = MaterialTheme.typography.bodyMedium
        )
    }
}

@Composable
private fun Cover(show: Show, modifier: Modifier) = AsyncImage(
    model = show.cover, contentDescription = null, contentScale = ContentScale.Crop,
    modifier = modifier
        .aspectRatio(0.72f)
        .clip(RoundedCornerShape(8.dp))
        .background(Panel),
)

@Composable
fun Message(text: String, retry: (() -> Unit)? = null) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(text, color = Color.LightGray)
        if (retry != null) Pill(t("Retry", "重试"), Modifier.padding(top = 12.dp), onClick = retry)
    }
}

fun episodeNote(watch: Watch) =
    t("Continue episode ${watch.episode + 1}", "续看第 ${watch.episode + 1} 集")
