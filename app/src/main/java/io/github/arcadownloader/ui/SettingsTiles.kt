package io.github.arcadownloader.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 설정 타일 한 장: [what] = 무슨 기능인지 한 줄, [now] = 지금 값, [alert] = 손봐야 할 것 */
internal data class SettingTile(val key: String, val title: String, val what: String, val icon: ImageVector, val color: Color, val now: String, val alert: Boolean = false)

/** 묶음 이름 + 두 칸씩 놓은 타일 */
@Composable
internal fun TileGroup(title: String, tiles: List<SettingTile>, onPick: (String) -> Unit) {
    if (tiles.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.cardPlate(woodColor(), 10.dp, 3.dp, 2.dp).padding(horizontal = 12.dp, vertical = 4.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = if (MaterialTheme.colorScheme.surface == Game.dark.surface) Color(0xFFFFF3D6) else Game.ink)
        }
        for (pair in tiles.chunked(2)) Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            for (t in pair) Tile(t) { onPick(t.key) }
            if (pair.size == 1) Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
private fun RowScope.Tile(t: SettingTile, onClick: () -> Unit) {
    Column(
        Modifier.weight(1f).fillMaxHeight().heightIn(min = 148.dp).cardPlate(MaterialTheme.colorScheme.surface, 14.dp, 4.dp).clickable(role = Role.Button, onClick = onClick).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        IconBadge(t.icon, t.color)
        Text(t.title, style = MaterialTheme.typography.titleMedium, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
        Text(t.what, style = MaterialTheme.typography.bodySmall, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        Text(
            t.now, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Game.ink,
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(if (t.alert) Game.red else lerp(t.color, Color.White, 0.55f)).padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

/** 아래 탭: 나무 선반 위의 표 석 장. 고른 표는 위로 올라옴 */
@Composable
internal fun GameTabs(tabs: List<Triple<String, ImageVector, Color>>, selected: Int, onPick: (Int) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(horizontal = 14.dp).padding(top = 10.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        tabs.forEachIndexed { i, (name, icon, color) ->
            val on = i == selected
            val up by animateFloatAsState(if (on) 1f else 0f, spring(dampingRatio = 0.55f, stiffness = 500f), label = "탭")
            Row(
                Modifier.weight(1f).height(48.dp).semantics { this.selected = on }.graphicsLayer { translationY = -4.dp.toPx() * up }
                    .cardPlate(if (on) color else lerp(color, MaterialTheme.colorScheme.surface, 0.78f), 13.dp, if (on) 5.dp else 2.dp)
                    .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Tab) { onPick(i) },
                horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
            ) {
                val tint = if (on) Game.ink else MaterialTheme.colorScheme.onSurface
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
                Text(name, color = tint, style = MaterialTheme.typography.titleSmall, fontSize = cardText(16f), maxLines = 1, modifier = Modifier.padding(start = 6.dp))
            }
        }
    }
}
