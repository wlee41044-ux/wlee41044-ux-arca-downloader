package io.github.arcadownloader.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 작업실·설정의 그림체: 탁자 위에 놓인 카드처럼 굵은 테두리, 납작한 색, 아래로 떨어진 그림자.
 * 안드로이드 전용 기능을 안 써서 PC 에서 그대로 그려 볼 수 있음. 모양·그림은 모두 직접 그린 것.
 */
internal object Game {
    val ink = Color(0xFF2E2A33)
    val green = Color(0xFF8CC084)
    val yellow = Color(0xFFF2C85B)
    val red = Color(0xFFE58A7B)
    val blue = Color(0xFF86B6DE)
    val purple = Color(0xFFB6A0DC)
    val orange = Color(0xFFEFAA68)
    val teal = Color(0xFF7CC4BC)
    val gray = Color(0xFFBDB8AE)
    val pink = Color(0xFFE8A0BC)

    fun wood(dark: Boolean) = if (dark) Color(0xFF5B4534) else Color(0xFFD9A86C)

    val light = lightColorScheme(
        primary = Color(0xFF3F6B4A), onPrimary = Color.White, primaryContainer = Color(0xFFCFE6C8), onPrimaryContainer = ink,
        secondary = Color(0xFF8A5A2B), onSecondary = Color.White, secondaryContainer = Color(0xFFF7DFA8), onSecondaryContainer = ink,
        tertiary = Color(0xFF4F6FA0), onTertiary = Color.White,
        background = Color(0xFFA9CDA0), onBackground = ink, surface = Color(0xFFFFF9EC), onSurface = ink,
        surfaceVariant = Color(0xFFF3E9D3), onSurfaceVariant = Color(0xFF5D5665), outline = Color(0xFF6E6675), outlineVariant = Color(0xFFD9CDB4),
        surfaceContainerLowest = Color(0xFFFFFCF5), surfaceContainerLow = Color(0xFFFFF9EC), surfaceContainer = Color(0xFFFBF2E0), surfaceContainerHigh = Color(0xFFFFF6E4), surfaceContainerHighest = Color(0xFFF3E9D3),
        error = Color(0xFFB3382C),
    )
    val dark = darkColorScheme(
        primary = Color(0xFFA9D6A2), onPrimary = Color(0xFF17301D), primaryContainer = Color(0xFF3B5A41), onPrimaryContainer = Color(0xFFE6F3E2),
        secondary = Color(0xFFF2C85B), onSecondary = Color(0xFF3A2B08), secondaryContainer = Color(0xFF5C4A22), onSecondaryContainer = Color(0xFFFBE9BD),
        tertiary = Color(0xFFA9C6EE), onTertiary = Color(0xFF14273F),
        background = Color(0xFF2F4434), onBackground = Color(0xFFF1EBDD), surface = Color(0xFF38343F), onSurface = Color(0xFFF1EBDD),
        surfaceVariant = Color(0xFF47424F), onSurfaceVariant = Color(0xFFCFC6BA), outline = Color(0xFFA79FAF), outlineVariant = Color(0xFF57515F),
        surfaceContainerLowest = Color(0xFF2B2831), surfaceContainerLow = Color(0xFF343039), surfaceContainer = Color(0xFF3B3742), surfaceContainerHigh = Color(0xFF423D49), surfaceContainerHighest = Color(0xFF4B4653),
        error = Color(0xFFF2A093),
    )
}

/** [font] = 제목 글꼴 (둥근 글꼴). 본문은 읽기 쉬운 기본 글꼴 */
@Composable
internal fun GameTheme(font: FontFamily, dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val t = MaterialTheme.typography
    val type = remember(font) {
        Typography(
            titleLarge = t.titleLarge.copy(fontFamily = font, fontSize = 23.sp), titleMedium = t.titleMedium.copy(fontFamily = font, fontSize = 18.sp),
            titleSmall = t.titleSmall.copy(fontFamily = font, fontSize = 16.sp), labelLarge = t.labelLarge.copy(fontFamily = font, fontSize = 15.sp),
            headlineSmall = t.headlineSmall.copy(fontFamily = font),
        )
    }
    MaterialTheme(
        colorScheme = if (dark) Game.dark else Game.light, typography = type,
        shapes = Shapes(extraSmall = RoundedCornerShape(8.dp), small = RoundedCornerShape(10.dp), medium = RoundedCornerShape(14.dp), large = RoundedCornerShape(16.dp), extraLarge = RoundedCornerShape(20.dp)),
    ) { CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface, content = content) }
}

/** 크기가 정해진 카드 안의 글자: 폰 글씨를 아주 크게 해도 카드 밖으로 잘리지 않게 조금만 커짐 */
@Composable
internal fun cardText(size: Float) = (size / maxOf(1f, LocalDensity.current.fontScale / 1.08f)).sp

/** 탁자 바닥: 은은한 네모 칸과 얼룩 */
@Composable
internal fun Modifier.tableTop(): Modifier {
    val base = MaterialTheme.colorScheme.background
    val line = lerp(base, Color.Black, 0.07f)
    val spot = lerp(base, Color.White, 0.10f)
    return drawWithCache {
        val cell = 56.dp.toPx(); val w = 1.5.dp.toPx(); val r = 5.dp.toPx()
        onDrawBehind {
            drawRect(base)
            var y = 0f; var j = 0
            while (y < size.height) {
                var x = 0f; var i = 0
                while (x < size.width) {
                    if ((i + j) % 2 == 0) drawRect(spot, Offset(x, y), Size(cell, cell), alpha = 0.35f)
                    // 늘 같은 자리에 흩어진 점
                    val h = (i * 73 + j * 151) % 97 / 97f; val v = (i * 37 + j * 89) % 83 / 83f
                    drawCircle(line, r * (0.35f + h * 0.4f), Offset(x + cell * (0.15f + h * 0.7f), y + cell * (0.15f + v * 0.7f)))
                    x += cell; i++
                }
                drawLine(line, Offset(0f, y), Offset(size.width, y), w, alpha = 0.5f)
                y += cell; j++
            }
        }
    }
}

private val edge @Composable get() = if (MaterialTheme.colorScheme.surface == Game.dark.surface) Color(0xFF17151B) else Game.ink

/** 카드 판: 굵은 테두리 + 아래로 떨어진 그림자 */
@Composable
internal fun Modifier.cardPlate(fill: Color, corner: Dp = 14.dp, drop: Dp = 4.dp, line: Dp = 2.5.dp): Modifier {
    val ink = edge
    return drawBehind { drawRoundRect(ink.copy(alpha = 0.35f), Offset(0f, drop.toPx()), size, CornerRadius(corner.toPx())) }
        .clip(RoundedCornerShape(corner)).background(fill).border(line, ink, RoundedCornerShape(corner))
}

/**
 * 위에 늘어놓는 옵션 카드: 이름 띠 + 가운데 그림 + 아래 상태.
 * 고른 카드는 위로 올라옴. [badge] = 오른쪽 위 숫자·표시, [progress] = 하는 중(0~1, 모르면 음수)
 */
@Composable
internal fun OptionCard(title: String, icon: ImageVector, color: Color, selected: Boolean, onClick: () -> Unit, badge: String? = null, progress: Float? = null, modifier: Modifier = Modifier) {
    val up by animateFloatAsState(if (selected) 1f else 0f, spring(dampingRatio = 0.55f, stiffness = 500f), label = "카드")
    val face = MaterialTheme.colorScheme.surface
    val ink = Game.ink
    Box(
        modifier.width(88.dp).height(122.dp).semantics { this.selected = selected; contentDescription = title + (badge?.let { ", $it" } ?: "") }
            .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Tab, onClick = onClick),
    ) {
        Box(Modifier.padding(top = 10.dp).width(84.dp).height(108.dp).graphicsLayer { translationY = -8.dp.toPx() * up; rotationZ = -2f * up; scaleX = 1f + 0.03f * up; scaleY = 1f + 0.03f * up }) {
            Column(Modifier.width(84.dp).height(108.dp).cardPlate(if (selected) lerp(face, color, 0.28f) else face, 12.dp, if (selected) 7.dp else 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.fillMaxWidth().height(27.dp).background(color), contentAlignment = Alignment.Center) {
                    Text(title, color = ink, style = MaterialTheme.typography.titleSmall, fontSize = cardText(14f), maxLines = 1, overflow = TextOverflow.Clip, textAlign = TextAlign.Center)
                }
                Box(Modifier.fillMaxWidth().height(2.5.dp).background(edge))
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(50.dp).clip(CircleShape).background(lerp(color, Color.White, 0.35f)), contentAlignment = Alignment.Center) {
                        Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(31.dp))
                    }
                }
                if (progress != null) CardProgress(progress, Modifier.padding(bottom = 7.dp).width(66.dp))
            }
            if (badge != null) Box(Modifier.align(Alignment.TopEnd).offset(x = 9.dp, y = (-9).dp).cardPlate(Game.yellow, 11.dp, 0.dp, 2.dp).padding(horizontal = 7.dp, vertical = 2.dp)) {
                Text(badge, color = ink, style = MaterialTheme.typography.labelLarge, fontSize = cardText(12f), maxLines = 1)
            }
        }
    }
}

/** 카드 아래 진행 막대. 음수 = 얼마나 남았는지 모름 */
@Composable
internal fun CardProgress(progress: Float, modifier: Modifier = Modifier) {
    Box(modifier.height(9.dp).clip(CircleShape).background(Game.ink).padding(2.dp)) {
        Box(Modifier.fillMaxWidth(if (progress < 0) 0.35f else progress.coerceIn(0.05f, 1f)).height(5.dp).clip(CircleShape).background(Game.yellow))
    }
}

/** 고른 옵션의 내용이 펼쳐지는 큰 종이 */
@Composable
internal fun GamePanel(title: String, hint: String, icon: ImageVector, color: Color, modifier: Modifier = Modifier, onClose: (() -> Unit)? = null, back: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.cardPlate(MaterialTheme.colorScheme.surface, 18.dp, 5.dp)) {
        androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth().background(color).padding(start = if (back && onClose != null) 2.dp else 14.dp, end = if (!back && onClose != null) 2.dp else 14.dp, top = 9.dp, bottom = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            if (back && onClose != null) IconButton(onClose) { Icon(GameIcons.Back, contentDescription = "뒤로", tint = Game.ink) }
            Icon(icon, contentDescription = null, tint = Game.ink, modifier = Modifier.size(26.dp))
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                Text(title, color = Game.ink, style = MaterialTheme.typography.titleMedium)
                Text(hint, color = Game.ink, style = MaterialTheme.typography.bodySmall)
            }
            if (!back && onClose != null) IconButton(onClose) { Icon(GameIcons.Close, contentDescription = "카드 치우기", tint = Game.ink) }
        }
        Box(Modifier.fillMaxWidth().height(2.5.dp).background(edge))
        content()
    }
}

/** 동그란 색 바탕의 아이콘 (설정 줄 앞) */
@Composable
internal fun IconBadge(icon: ImageVector, color: Color, size: Dp = 42.dp) {
    Box(Modifier.size(size).cardPlate(color, size * 0.3f, 2.dp, 2.dp), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, tint = Game.ink, modifier = Modifier.size(size * 0.6f))
    }
}

/** 기본 아이콘 묶음에 없는 것들 */
internal object GameIcons {
    private fun icon(name: String, path: String): Lazy<ImageVector> = lazy {
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).addPath(addPathNodes(path), fill = SolidColor(Color.Black)).build()
    }
    val Download by icon("download", "M19 9h-4V3H9v6H5l7 7 7-7zM5 18v2h14v-2H5z")
    val Upload by icon("upload", "M9 16h6v-6h4l-7-7-7 7h4zm-4 2h14v2H5z")
    val Cloud by icon("cloud", "M19.35 10.04C18.67 6.59 15.64 4 12 4 9.11 4 6.6 5.64 5.35 8.04 2.34 8.36 0 10.91 0 14c0 3.31 2.69 6 6 6h13c2.76 0 5-2.24 5-5 0-2.64-2.05-4.78-4.65-4.96z")
    val Translate by icon("translate", "M12.87 15.07l-2.54-2.51.03-.03c1.74-1.94 2.98-4.17 3.71-6.53H17V4h-7V2H8v2H1v1.99h11.17C11.5 7.92 10.44 9.75 9 11.35 8.07 10.32 7.3 9.19 6.69 8h-2c.73 1.63 1.73 3.17 2.98 4.56l-5.09 5.02L4 19l5-5 3.11 3.11.76-2.04zM18.5 10h-2L12 22h2l1.12-3h4.75L21 22h2l-4.5-12zm-2.62 7l1.62-4.33L19.12 17h-3.24z")
    val Folder by icon("folder", "M10 4H4c-1.1 0-1.99.9-1.99 2L2 18c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V8c0-1.1-.9-2-2-2h-8l-2-2z")
    val Save by icon("save", "M17 3H5c-1.11 0-2 .9-2 2v14c0 1.1.89 2 2 2h14c1.1 0 2-.9 2-2V7l-4-4zm-5 16c-1.66 0-3-1.34-3-3s1.34-3 3-3 3 1.34 3 3-1.34 3-3 3zm3-10H5V5h10v4z")
    val Plane by icon("plane", "M2.01 21L23 12 2.01 3 2 10l15 2-15 2z")
    val Wifi by icon("wifi", "M1 9l2 2c4.97-4.97 13.03-4.97 18 0l2-2C16.93 2.93 7.08 2.93 1 9zm8 8l3 3 3-3c-1.65-1.66-4.34-1.66-6 0zm-4-4l2 2c2.76-2.76 7.24-2.76 10 0l2-2C15.14 9.14 8.87 9.14 5 13z")
    val Layers by icon("layers", "M11.99 18.54l-7.37-5.73L3 14.07l9 7 9-7-1.63-1.27-7.38 5.74zM12 16l7.36-5.73L21 9l-9-7-9 7 1.63 1.27L12 16z")
    val Book by icon("book", "M18 2H6c-1.1 0-2 .9-2 2v16c0 1.1.9 2 2 2h12c1.1 0 2-.9 2-2V4c0-1.1-.9-2-2-2zM6 4h5v8l-2.5-1.5L6 12V4z")
    val Brush by icon("brush", "M7 14c-1.66 0-3 1.34-3 3 0 1.31-1.16 2-2 2 .92 1.22 2.49 2 4 2 2.21 0 4-1.79 4-4 0-1.66-1.34-3-3-3zm13.71-9.37l-1.34-1.34c-.39-.39-1.02-.39-1.41 0L9 12.25 11.75 15l8.96-8.96c.39-.39.39-1.02 0-1.41z")
    val Spark by icon("spark", "M10 4l2 6 6 2-6 2-2 6-2-6-6-2 6-2zM19 2l.9 2.6 2.6.9-2.6.9L19 9l-.9-2.6-2.6-.9 2.6-.9zM19 15l.9 2.6 2.6.9-2.6.9L19 22l-.9-2.6-2.6-.9 2.6-.9z")
    val Key by icon("key", "M12.65 10C11.83 7.67 9.61 6 7 6c-3.31 0-6 2.69-6 6s2.69 6 6 6c2.61 0 4.83-1.67 5.65-4H17v4h4v-4h2v-4H12.65zM7 14c-1.1 0-2-.9-2-2s.9-2 2-2 2 .9 2 2-.9 2-2 2z")
    val Picture by icon("picture", "M21 19V5c0-1.1-.9-2-2-2H5c-1.1 0-2 .9-2 2v14c0 1.1.9 2 2 2h14c1.1 0 2-.9 2-2zM8.5 13.5l2.5 3.01L14.5 12l4.5 6H5l3.5-4.5z")
    val Back by icon("back", "M20 11H7.83l5.59-5.59L12 4l-8 8 8 8 1.41-1.41L7.83 13H20v-2z")
    val Close by icon("close", "M19 6.41L17.59 5 12 10.59 6.41 5 5 6.41 10.59 12 5 17.59 6.41 19 12 13.41 17.59 19 19 17.59 13.41 12z")
    val Find by icon("find", "M15.5 14h-.79l-.28-.27C15.41 12.59 16 11.11 16 9.5 16 5.91 13.09 3 9.5 3S3 5.91 3 9.5 5.91 16 9.5 16c1.61 0 3.09-.59 4.23-1.57l.27.28v.79l5 4.99L20.49 19l-4.99-5zm-6 0C7.01 14 5 11.99 5 9.5S7.01 5 9.5 5 14 7.01 14 9.5 11.99 14 9.5 14z")
    val Info by icon("info", "M12 2C6.48 2 2 6.48 2 12s4.48 10 10 10 10-4.48 10-10S17.52 2 12 2zm1 15h-2v-6h2v6zm0-8h-2V7h2v2z")
    val Box by icon("box", "M20 2H4c-1 0-2 .9-2 2v3.01c0 .72.43 1.34 1 1.69V20c0 1.1 1.1 2 2 2h14c.9 0 2-.9 2-2V8.7c.57-.35 1-.97 1-1.69V4c0-1.1-1-2-2-2zm-5 12H9v-2h6v2zm5-7H4V4h16v3z")
    val Gear by icon("gear", "M19.14 12.94c.04-.3.06-.61.06-.94 0-.32-.02-.64-.07-.94l2.03-1.58c.18-.14.23-.41.12-.61l-1.92-3.32c-.12-.22-.37-.29-.59-.22l-2.39.96c-.5-.38-1.03-.7-1.62-.94l-.36-2.54c-.04-.24-.24-.41-.48-.41h-3.84c-.24 0-.43.17-.47.41l-.36 2.54c-.59.24-1.13.57-1.62.94l-2.39-.96c-.22-.08-.47 0-.59.22L2.74 8.87c-.12.21-.08.47.12.61l2.03 1.58c-.05.3-.09.63-.09.94s.02.64.07.94l-2.03 1.58c-.18.14-.23.41-.12.61l1.92 3.32c.12.22.37.29.59.22l2.39-.96c.5.38 1.03.7 1.62.94l.36 2.54c.05.24.24.41.48.41h3.84c.24 0 .44-.17.47-.41l.36-2.54c.59-.24 1.13-.56 1.62-.94l2.39.96c.22.08.47 0 .59-.22l1.92-3.32c.12-.22.07-.47-.12-.61l-2.01-1.58zM12 15.6c-1.98 0-3.6-1.62-3.6-3.6s1.62-3.6 3.6-3.6 3.6 1.62 3.6 3.6-1.62 3.6-3.6 3.6z")
    val Cup by icon("cup", "M20 3H4v10c0 2.21 1.79 4 4 4h6c2.21 0 4-1.79 4-4v-3h2c1.11 0 2-.89 2-2V5c0-1.11-.89-2-2-2zm0 5h-2V5h2v3zM2 21h18v-2H2v2z")
    val History by icon("history", "M13 3c-4.97 0-9 4.03-9 9H1l3.89 3.89.07.14L9 12H6c0-3.87 3.13-7 7-7s7 3.13 7 7-3.13 7-7 7c-1.93 0-3.68-.79-4.94-2.06l-1.42 1.42C8.27 19.99 10.51 21 13 21c4.97 0 9-4.03 9-9s-4.03-9-9-9zm-1 5v5l4.28 2.54.72-1.21-3.5-2.08V8H12z")
}
