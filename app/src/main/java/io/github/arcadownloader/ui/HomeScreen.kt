package io.github.arcadownloader.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** 하단 탭: 작업실(받기·번역) / 독서실(보관함) / 설정 */
@Composable
fun HomeScreen(
    vm: MainViewModel,
    archiveVm: ArchiveViewModel,
    onOpenAccounts: () -> Unit,
    onTeraBoxLogin: () -> Unit,
    onArcaLogin: () -> Unit,
    onOpenReview: (Long) -> Unit,
    onOpenArchive: (Long) -> Unit,
    onReadArchive: (Long) -> Unit,
    onPlayArchive: (Long) -> Unit,
    onOpenSite: (String) -> Unit,
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    /** 작업실에서 펼친 작업 */
    var job by rememberSaveable { mutableStateOf<Job?>(null) }
    /** 독서실에서 고른 책 번역하기 → 작업실에서 어떻게 번역할지 고르기 */
    var toTranslate by remember { mutableStateOf<List<Long>?>(null) }
    fun translate(ids: List<Long>?) { if (ids != null) toTranslate = ids; if (job?.translating != true || ids == null) job = Job.AUTO; tab = 0 }
    // 글 정보 화면의 [번역하기] → 이 화면으로 돌아와 작업실
    val fromDetail by ArchiveViewModel.translateRequest.collectAsStateWithLifecycle()
    LaunchedEffect(fromDetail) {
        fromDetail?.let { translate(it); ArchiveViewModel.translateRequest.value = null }
    }
    val shelf by archiveVm.shelf.collectAsStateWithLifecycle()
    // 서재 모드는 강제 전체화면: 아래 탭도 숨김 (뒤로 가기 / [← 작업실] 로 나감)
    val roomMode = tab == 1 && shelf
    // 펼친 작업·설정의 색 띠가 상태 막대 뒤까지 이어지게
    val dark = isSystemInDarkTheme()
    val studio = if (dark) Studio.dark else Studio.light
    var settingTone by remember { mutableStateOf<Tone?>(null) }
    val top by animateColorAsState((if (tab == 2) settingTone else job?.tone)?.tile(dark) ?: studio.background, label = "바탕")
    /** 작업 칸들을 펼쳐 둔 채로 다른 탭·책을 보고 와도 그대로 */
    val tray = rememberSaveable(saver = TrayState.Saver) { TrayState() }
    Scaffold(
        containerColor = if (tab == 1) MaterialTheme.colorScheme.background else top,
        contentColor = if (tab == 1) MaterialTheme.colorScheme.onBackground else studio.onBackground,
        bottomBar = {
            if (!roomMode) AppStudioTheme {
                Box(Modifier.background(MaterialTheme.colorScheme.background).navigationBarsPadding()) {
                    StudioTabs(listOf("작업실" to StudioIcons.Pencil, "독서실" to StudioIcons.Book, "설정" to StudioIcons.Gear), tab, { if (it == tab && it == 0) job = null; tab = it })
                }
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding).consumeWindowInsets(padding)) {
            when (tab) {
                0 -> AppStudioTheme {
                    WorkshopScreen(
                        vm, archiveVm, tray, job, onJob = { job = it }, onOpenReview = onOpenReview, onOpenSite = onOpenSite, onRead = onReadArchive,
                        onOpenBook = onOpenArchive, onShelf = { tab = 1 }, request = toTranslate, onRequestTaken = { toTranslate = null },
                    )
                }
                2 -> AppStudioTheme {
                    SettingsScreen(vm, onOpenAccounts = onOpenAccounts, onTeraBoxLogin = onTeraBoxLogin, onArcaLogin = onArcaLogin, onTone = { settingTone = it })
                }
                // 독서실은 예전 보관함 그대로
                else -> ArchiveScreen(
                    archiveVm, onOpen = onOpenArchive, onRead = onReadArchive, onPlay = onPlayArchive, onExit = { tab = 0 },
                    onTranslate = { ids -> translate(ids) },
                    onShowTranslate = { translate(null) },
                )
            }
        }
    }
}
