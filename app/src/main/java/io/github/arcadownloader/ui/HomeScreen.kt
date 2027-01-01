package io.github.arcadownloader.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier

/** 하단 탭: 다운로드 / 보관함 / 번역 */
@Composable
fun HomeScreen(
    vm: MainViewModel,
    archiveVm: ArchiveViewModel,
    onOpenSettings: () -> Unit,
    onOpenReview: (Long) -> Unit,
    onOpenArchive: (Long) -> Unit,
    onReadArchive: (Long) -> Unit,
    onPlayArchive: (Long) -> Unit,
    onOpenSite: (String) -> Unit,
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    /** 보관함에서 고른 책 번역하기 → [번역] 탭에서 ZIP 만들기 */
    var toTranslate by remember { mutableStateOf<List<Long>?>(null) }
    // 글 정보 화면의 [번역하기] → 이 화면으로 돌아와 [번역] 탭
    val fromDetail by ArchiveViewModel.translateRequest.collectAsStateWithLifecycle()
    androidx.compose.runtime.LaunchedEffect(fromDetail) {
        fromDetail?.let { toTranslate = it; tab = 2; ArchiveViewModel.translateRequest.value = null }
    }
    val shelf by archiveVm.shelf.collectAsStateWithLifecycle()
    // 서재 모드는 강제 전체화면: 아래 탭도 숨김 (뒤로 가기 / [← 다운로드] 로 나감)
    val roomMode = tab == 1 && shelf
    Scaffold(
        bottomBar = {
            if (!roomMode) NavigationBar {
                NavigationBarItem(
                    selected = tab == 0,
                    onClick = { tab = 0 },
                    icon = { Icon(Icons.Default.Home, contentDescription = null) },
                    label = { Text("다운로드") },
                )
                NavigationBarItem(
                    selected = tab == 1,
                    onClick = { tab = 1 },
                    icon = { Icon(Icons.AutoMirrored.Filled.List, contentDescription = null) },
                    label = { Text("보관함") },
                )
                NavigationBarItem(
                    selected = tab == 2,
                    onClick = { tab = 2 },
                    icon = { Text("译", style = androidx.compose.material3.MaterialTheme.typography.titleMedium) },
                    label = { Text("번역") },
                )
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding).consumeWindowInsets(padding)) {
            when (tab) {
                0 -> MainScreen(vm, onOpenSettings = onOpenSettings, onOpenReview = onOpenReview, onOpenSite = onOpenSite)
                2 -> TranslateScreen(archiveVm, onRead = onReadArchive, request = toTranslate, onRequestTaken = { toTranslate = null })
                else -> ArchiveScreen(
                    archiveVm, onOpen = onOpenArchive, onRead = onReadArchive, onPlay = onPlayArchive, onExit = { tab = 0 },
                    onTranslate = { ids -> toTranslate = ids; tab = 2 },
                    onShowTranslate = { tab = 2 },
                )
            }
        }
    }
}
