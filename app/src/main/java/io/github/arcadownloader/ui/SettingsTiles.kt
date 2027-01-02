package io.github.arcadownloader.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize

/** 설정 한 줄: [what] = 무슨 기능인지, [now] = 지금 값, [alert] = 손봐야 할 것 */
internal data class SettingTile(val key: String, val title: String, val what: String, val glyph: Glyph, val tone: Tone, val now: String, val alert: Boolean = false)

/** 묶음 이름 + 아이콘 · 이름 · 하는 일 · 지금 값 */
@Composable
internal fun TileGroup(title: String, tiles: List<SettingTile>, /** 아이콘 칸마다 화면에서의 자리 (누른 칸이 커지게) */ spots: MutableMap<String, Rect>? = null, onPick: (String) -> Unit) {
    if (tiles.isEmpty()) return
    Column {
        Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 24.dp, bottom = 4.dp))
        for (t in tiles) Row(
            Modifier.padding(horizontal = 12.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).clickable(role = Role.Button) { onPick(t.key) }.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GlyphTile(t.glyph, t.tone, 50.dp, Modifier.onGloballyPositioned { spots?.put(t.key, Rect(it.positionInRoot(), it.size.toSize())) })
            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                Text(t.title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground)
                Text(t.what, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(
                t.now, style = MaterialTheme.typography.labelLarge, color = if (t.alert) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End, modifier = Modifier.widthIn(max = 104.dp),
            )
        }
    }
}

/** 아래 탭. 고른 탭 뒤로 옅은 판이 미끄러져 감 */
@Composable
internal fun StudioTabs(tabs: List<Pair<String, ImageVector>>, selected: Int, onPick: (Int) -> Unit, modifier: Modifier = Modifier) {
    val at by animateFloatAsState(selected.toFloat(), spring(dampingRatio = 0.8f, stiffness = 380f), label = "탭")
    val line = MaterialTheme.colorScheme.outlineVariant; val pill = MaterialTheme.colorScheme.primaryContainer
    Row(
        modifier.fillMaxWidth().height(64.dp).drawBehind {
            drawRect(line, size = Size(size.width, 1.dp.toPx()))
            val w = 56.dp.toPx(); val h = 30.dp.toPx(); val cell = size.width / tabs.size
            drawRoundRect(pill, Offset(cell * (at + 0.5f) - w / 2, 7.dp.toPx()), Size(w, h), CornerRadius(h / 2))
        },
    ) {
        tabs.forEachIndexed { i, (name, icon) ->
            val on = i == selected
            val tint by animateColorAsState(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant, label = "그림")
            Column(
                Modifier.weight(1f).fillMaxHeight().semantics { this.selected = on }.clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Tab) { onPick(i) },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.padding(top = 10.dp).size(24.dp))
                Text(name, color = tint, style = MaterialTheme.typography.labelMedium, fontSize = cardText(12f), maxLines = 1, modifier = Modifier.padding(top = 6.dp))
            }
        }
    }
}
