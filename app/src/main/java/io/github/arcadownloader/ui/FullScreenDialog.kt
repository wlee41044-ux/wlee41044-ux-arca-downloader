package io.github.arcadownloader.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider

/**
 * 화면 전체를 덮는 창. 가로 모드에서 카메라 구멍·옆 내비게이션 막대 때문에 화면 밖으로 밀리던 것을 막으려고
 * 창은 끝까지 펴고, 내용은 상태 표시줄·내비게이션 막대·카메라 구멍을 피해서 그림.
 */
@Composable
fun FullScreenDialog(
    onDismiss: () -> Unit,
    background: Color = Color.Transparent,
    /** false 면 내용을 화면 끝까지 (사진 크게 보기·책장처럼 배경까지 덮는 것) */
    padInsets: Boolean = true,
    dismissOnClickOutside: Boolean = true,
    content: @Composable () -> Unit,
) {
    // 앱 화면(액티비티)이 받은 가장자리 값: 전체 화면 창 안에서는 0 으로 올 때가 있어서(재요청: 버튼이 너무 낮아 못 누름) 둘 중 큰 쪽을 씀
    val hostView = LocalView.current
    val density = androidx.compose.ui.platform.LocalDensity.current
    val host = androidx.core.view.ViewCompat.getRootWindowInsets(hostView)
        ?.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars() or androidx.core.view.WindowInsetsCompat.Type.displayCutout())
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false, dismissOnClickOutside = dismissOnClickOutside),
    ) {
        val view = LocalView.current
        SideEffect {
            (view.parent as? DialogWindowProvider)?.window?.let { w ->
                w.setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT)
                if (android.os.Build.VERSION.SDK_INT >= 28) w.attributes = w.attributes.apply {
                    layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
        }
        Box(Modifier.fillMaxSize().background(background).then(if (padInsets) edgePadding(host, density) else Modifier)) { content() }
    }
}

/** 창 안 가장자리 값과 앱 화면 가장자리 값 중 큰 쪽만큼 안쪽으로 (아래는 최소 8dp 더) */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun edgePadding(host: androidx.core.graphics.Insets?, density: androidx.compose.ui.unit.Density): Modifier {
    val own = WindowInsets.safeDrawing
    val dir = androidx.compose.ui.platform.LocalLayoutDirection.current
    with(density) {
        val l = maxOf(own.getLeft(this, dir).toDp(), (host?.left ?: 0).toDp())
        val t = maxOf(own.getTop(this).toDp(), (host?.top ?: 0).toDp())
        val r = maxOf(own.getRight(this, dir).toDp(), (host?.right ?: 0).toDp())
        val b = maxOf(own.getBottom(this).toDp(), (host?.bottom ?: 0).toDp()) + 8.dp
        return Modifier.consumeWindowInsets(own).padding(start = l, top = t, end = r, bottom = b)
    }
}
