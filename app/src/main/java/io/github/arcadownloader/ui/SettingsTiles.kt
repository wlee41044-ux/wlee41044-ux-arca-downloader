package io.github.arcadownloader.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize

/** 설정 한 줄: [what] = 무슨 기능인지, [icon] = 그림 이름, [ink] = 뒤에 깔린 색종이, [now] = 지금 값, [alert] = 손봐야 할 것 */
internal data class SettingTile(val key: String, val title: String, val what: String, val icon: String, val ink: Color, val now: String, val alert: Boolean = false)

/** 설정 맨 위: 작업실과 같은 파란 잉크 판에 제목과 큰 톱니 */
@Composable
internal fun SettingsHead(title: String, top: Dp) {
    val c = press; val shelf = LocalArt.current; val gear = shelf.picture("ink_gear"); val grain = shelf.picture("press_grain")
    Box(
        Modifier.fillMaxWidth().height(top + 92.dp).drawBehind {
            val o = 8.dp.toPx()
            val path = Path().apply { moveTo(-o, -o); lineTo(size.width + o, -o); lineTo(size.width + o, size.height - 9.dp.toPx()); lineTo(-o, size.height); close() }
            clipPath(path) {
                drawRect(c.sheet)
                grain(grain)
                if (gear != null) { val w = 152.dp.toPx(); picture(gear, Offset(size.width - w * 0.84f, size.height - w * 0.80f), w) }
            }
            pen(path, c.line, 2.8.dp.toPx())
        },
    ) { Text(title, style = printedTitle(), modifier = Modifier.align(Alignment.BottomStart).padding(start = 20.dp, bottom = 24.dp).semantics { heading() }) }
}

/** 묶음 이름 + 그림 · 이름 · 하는 일 · 지금 값 */
@Composable
internal fun TileGroup(title: String, tiles: List<SettingTile>, /** 그림마다 화면에서의 자리 (누른 그림이 커지게) */ spots: MutableMap<String, Rect>? = null, onPick: (String) -> Unit) {
    if (tiles.isEmpty()) return
    val shelf = LocalArt.current; val c = press
    Column {
        Text(title, style = MaterialTheme.typography.titleLarge, fontSize = 19.sp, color = MaterialTheme.colorScheme.onBackground, modifier = Modifier.padding(start = 20.dp, bottom = 5.dp).semantics { heading() })
        for (t in tiles) {
            val art = shelf.picture(t.icon); val touch = remember { MutableInteractionSource() }; val slip = slipOf(touch); val seed = t.key.hashCode() % 97
            Row(
                Modifier.fillMaxWidth().clickable(touch, indication = null, role = Role.Button) { onPick(t.key) }.padding(start = 18.dp, end = 20.dp, top = 5.dp, bottom = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // 색종이 한 조각 위에 그림. 누르면 색종이가 어긋남
                Canvas(Modifier.size(58.dp).onGloballyPositioned { spots?.put(t.key, Rect(it.positionInRoot(), it.size.toSize())) }) {
                    val s = slip() * 5.dp.toPx(); val scrap = Size(size.width * 0.84f, size.height * 0.76f); val q = corners(scrap, seed, 7.dp.toPx())
                    val path = Path().apply { quad(FloatArray(8) { q[it] + if (it % 2 == 0) size.width * 0.07f - s else size.height * 0.14f + s * 0.7f }, seed, 1.5.dp.toPx()) }
                    drawPath(path, t.ink.copy(alpha = c.scrap)); if (art != null) picture(art, Offset.Zero, size.width)
                }
                Column(Modifier.weight(1f).padding(start = 13.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(t.title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground, modifier = Modifier.padding(end = 12.dp))
                        Text(
                            t.now, style = MaterialTheme.typography.labelLarge, color = if (t.alert) c.alert else MaterialTheme.colorScheme.primary,
                            maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End, modifier = Modifier.weight(1f),
                        )
                    }
                    Text(t.what, style = MaterialTheme.typography.bodySmall, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** 아래 탭. 안 고른 것은 선만, 고르면 색 판이 밀려 들어와 찍힘 */
@Composable
internal fun PressTabs(tabs: List<Pair<String, String>>, selected: Int, onPick: (Int) -> Unit, modifier: Modifier = Modifier) {
    val line = if (nightLook) MaterialTheme.colorScheme.outline else press.line; val shelf = LocalArt.current; val night = nightLook
    Row(modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).drawBehind { drawLine(line, Offset(0f, 1.2.dp.toPx()), Offset(size.width, 0.6.dp.toPx()), 2.4.dp.toPx()) }.height(68.dp)) {
        tabs.forEachIndexed { i, (name, art) ->
            val on = i == selected; val t by animateFloatAsState(if (on) 1f else 0f, if (on) spring(0.52f, 420f) else tween(140), label = "색")
            val ink = MaterialTheme.colorScheme.onBackground; val quiet = MaterialTheme.colorScheme.onSurfaceVariant; val color = shelf.picture("tab_${art}_color"); val lines = shelf.picture("tab_${art}_line")
            Column(
                Modifier.weight(1f).fillMaxHeight().semantics { this.selected = on }.clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Tab) { onPick(i) },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Canvas(Modifier.padding(top = 9.dp).size(33.dp)) {
                    if (color != null && t > 0.01f) picture(color, Offset((t - 1) * 9.dp.toPx(), (1 - t) * 5.dp.toPx()), size.width, alpha = t.coerceIn(0f, 1f))
                    if (lines != null) picture(lines, Offset.Zero, size.width, ColorFilter.tint(if (!on) quiet else if (night) Color(0xFFF3EFFF) else ink))
                }
                Text(name, color = if (on) ink else quiet, style = if (on) MaterialTheme.typography.labelLarge else MaterialTheme.typography.labelMedium, fontSize = cardText(12f), lineHeight = cardText(15f), maxLines = 1, modifier = Modifier.padding(top = 3.dp))
            }
        }
    }
}
