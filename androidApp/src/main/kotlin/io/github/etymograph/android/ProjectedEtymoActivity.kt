package io.github.etymograph.android

import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.xr.glimmer.ActionCard
import androidx.xr.glimmer.Button
import androidx.xr.glimmer.GlimmerTheme
import androidx.xr.glimmer.Text
import androidx.xr.glimmer.TitleChip
import androidx.xr.glimmer.TitleChipDefaults
import androidx.xr.glimmer.stack.StackState
import androidx.xr.glimmer.stack.VerticalStack
import androidx.xr.glimmer.stack.rememberStackState
import androidx.xr.projected.ProjectedDeviceController
import androidx.xr.projected.ProjectedDeviceController.Capability.Companion.CAPABILITY_VISUAL_UI
import androidx.xr.projected.ProjectedDisplayController
import androidx.xr.projected.experimental.ExperimentalProjectedApi
import io.github.etymograph.data.SampleLexicon
import io.github.etymograph.glasses.GlassesCard
import io.github.etymograph.glasses.GlassesDeck
import io.github.etymograph.ui.displayTextOf
import io.github.etymograph.ui.etymoHeadwordFontFamily
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

private enum class GlassesScreen {
    MAP,
    DETAIL_CARDS,
}

@OptIn(ExperimentalProjectedApi::class)
class ProjectedEtymoActivity : ComponentActivity() {
    private var isVisualUiSupported by mutableStateOf(true)
    private var areVisualsOn by mutableStateOf(true)
    private var screen by mutableStateOf(GlassesScreen.MAP)
    private var confirmExitPending by mutableStateOf(false)
    private var activeKeyHandler: GlassesKeyHandler? = null

    /**
     * 안경 에뮬레이터(projection-dpad)에서 오는 D-pad 키를 처리한다.
     * 루트 Compose의 [onPreviewKeyEvent]에서 먼저 가로채고, 포커스가 잠시 빠져 있을 때는
     * 표준 공개 콜백인 [onKeyDown]·[onKeyUp]이 폴백으로 받아 누락 없이 동작한다.
     */
    private fun handleGlassesKeyEvent(event: KeyEvent): Boolean {
        val handler = activeKeyHandler ?: return false
        if (!areVisualsOn || !isVisualUiSupported) return false
        val isHandledKey = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_TAB,
            // Display Glasses 에뮬레이터 가상 D-pad(projection-dpad)는 Space/Enter를 전달하지 않아 ↑를 키보드 선택 폴백으로 유지한다.
            KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_SPACE -> true

            else -> false
        }
        if (!isHandledKey) return false
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> handler.onLeft()
                KeyEvent.KEYCODE_DPAD_RIGHT -> handler.onRight()
                KeyEvent.KEYCODE_TAB -> if (event.isShiftPressed) handler.onLeft() else handler.onRight()
                else -> handler.onActivate()
            }
        }
        return true
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean =
        if (event != null && handleGlassesKeyEvent(event)) true else super.onKeyDown(keyCode, event)

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean =
        if (event != null && handleGlassesKeyEvent(event)) true else super.onKeyUp(keyCode, event)

    override fun onDestroy() {
        activeKeyHandler = null
        super.onDestroy()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        EtymoSession.ensureLoaded(this)
        EtymoSession.ensureMapStarted()

        initializeProjectedControllers()

        setContent {
            GlimmerTheme {
                // 화면 절전(VISUALS_ON 해제) 후 복귀해도 모드 칩 포커스와 카드 스택 위치를 유지한다.
                var focusOnModeChip by remember(EtymoSession.explorer.mapNumber) { mutableStateOf(false) }
                val detailStackState = rememberStackState()
                var lastDetailWordId by remember { mutableStateOf<String?>(null) }

                LaunchedEffect(screen) {
                    if (screen == GlassesScreen.MAP) {
                        lastDetailWordId = null
                    }
                }
                LaunchedEffect(EtymoSession.explorer.selectedId) {
                    // 폰에서 다른 단어를 선택하면 안경 포커스도 바로 그 단어로 맞춘다.
                    focusOnModeChip = false
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black)
                        .onPreviewKeyEvent { handleGlassesKeyEvent(it.nativeKeyEvent) },
                ) {
                    if (areVisualsOn && isVisualUiSupported) {
                        LaunchedEffect(confirmExitPending) {
                            if (confirmExitPending) {
                                delay(2_500)
                                confirmExitPending = false
                            }
                        }
                        // 상세 카드에서 아래 스와이프 → 지도로 복귀.
                        BackHandler(enabled = screen == GlassesScreen.DETAIL_CARDS) {
                            screen = GlassesScreen.MAP
                        }
                        // 지도에서 아래 스와이프 → 이전 지도가 있으면 복원, 없으면 실수 종료 방지를 위해 2.5초 안에 한 번 더 밀 때만 닫기.
                        val hasHistory = EtymoSession.explorer.history.isNotEmpty()
                        BackHandler(enabled = screen == GlassesScreen.MAP && (hasHistory || !confirmExitPending)) {
                            if (hasHistory) {
                                confirmExitPending = false
                                EtymoSession.previousMap()
                            } else {
                                confirmExitPending = true
                            }
                        }
                        // 뒤로 가기 전환 시 단일 정적 프레임이 투사 디스플레이(GC_GlCompositor)에 플러시되지 않는 문제를 막기 위해 Crossfade를 유지한다.
                        Crossfade(
                            targetState = screen,
                            animationSpec = tween(durationMillis = 160),
                            label = "glassesScreen",
                        ) { targetScreen ->
                            val isActive = targetScreen == screen
                            when (targetScreen) {
                                GlassesScreen.MAP -> GlassesMapHud(
                                    lexicon = SampleLexicon,
                                    state = EtymoSession.explorer,
                                    learned = EtymoSession.learned,
                                    viewMode = EtymoSession.mapViewMode,
                                    isActive = isActive,
                                    focusOnModeChip = focusOnModeChip,
                                    onFocusOnModeChipChange = { focusOnModeChip = it },
                                    confirmExitPending = confirmExitPending,
                                    onSelect = { EtymoSession.selectWord(it) },
                                    onExpand = { EtymoSession.expandWord(it) },
                                    onToggleViewMode = { EtymoSession.toggleMapViewMode() },
                                    onClearExitWarning = { confirmExitPending = false },
                                    onOpenDetail = { screen = GlassesScreen.DETAIL_CARDS },
                                    onRegisterKeyHandler = { activeKeyHandler = it },
                                    onUnregisterKeyHandler = { if (activeKeyHandler === it) activeKeyHandler = null },
                                )

                                GlassesScreen.DETAIL_CARDS -> GlassesEtymologyCards(
                                    isActive = isActive,
                                    stackState = detailStackState,
                                    lastDetailWordId = lastDetailWordId,
                                    onDetailWordShown = { lastDetailWordId = it },
                                    onBackToMap = { screen = GlassesScreen.MAP },
                                    onRegisterKeyHandler = { activeKeyHandler = it },
                                    onUnregisterKeyHandler = { if (activeKeyHandler === it) activeKeyHandler = null },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    private fun initializeProjectedControllers() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
        lifecycleScope.launch {
            val visualSupported = try {
                ProjectedDeviceController.create(this@ProjectedEtymoActivity).use { deviceController ->
                    deviceController.capabilities.contains(CAPABILITY_VISUAL_UI)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                true
            }
            isVisualUiSupported = visualSupported
            if (!visualSupported) return@launch

            val controller = try {
                ProjectedDisplayController.create(this@ProjectedEtymoActivity)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                return@launch
            }

            try {
                runCatching {
                    controller.addLayoutParamsFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
                repeatOnLifecycle(Lifecycle.State.STARTED) {
                    val listener: (ProjectedDisplayController.PresentationModeFlags) -> Unit = { flags ->
                        areVisualsOn = flags.hasPresentationMode(
                            ProjectedDisplayController.PresentationMode.VISUALS_ON
                        )
                    }
                    val registered = runCatching {
                        controller.addPresentationModeChangedListener(listener)
                    }.isSuccess
                    if (registered) {
                        try {
                            awaitCancellation()
                        } finally {
                            runCatching { controller.removePresentationModeChangedListener(listener) }
                        }
                    }
                }
            } finally {
                runCatching {
                    controller.removeLayoutParamsFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
                runCatching { controller.close() }
            }
        }
    }

    @Composable
    private fun GlassesEtymologyCards(
        isActive: Boolean,
        stackState: StackState,
        lastDetailWordId: String?,
        onDetailWordShown: (String?) -> Unit,
        onBackToMap: () -> Unit,
        onRegisterKeyHandler: (GlassesKeyHandler) -> Unit,
        onUnregisterKeyHandler: (GlassesKeyHandler) -> Unit,
    ) {
        val selectedId = EtymoSession.explorer.selectedId
        val learned = EtymoSession.learned
        val headwordFont = etymoHeadwordFontFamily()
        val cards = remember(selectedId, learned) {
            GlassesDeck.build(SampleLexicon, selectedId, learned)
        }
        val activeWordId = (cards.firstOrNull() as? GlassesCard.Headword)?.word?.id
        val scope = rememberCoroutineScope()
        val density = LocalDensity.current
        val stackFocusRequester = remember { FocusRequester() }
        var stackViewportHeightPx by remember { mutableIntStateOf(0) }
        var scrollJob by remember { mutableStateOf<Job?>(null) }
        var pendingTargetIndex by remember { mutableStateOf<Int?>(null) }

        LaunchedEffect(isActive, activeWordId) {
            if (!isActive) {
                pendingTargetIndex = null
                scrollJob?.cancelAndJoin()
                scrollJob = null
                return@LaunchedEffect
            }
            if (activeWordId != lastDetailWordId) {
                pendingTargetIndex = null
                scrollJob?.cancelAndJoin()
                scrollJob = null
                if (cards.isNotEmpty()) {
                    stackState.scrollToItem(0)
                }
                onDetailWordShown(activeWordId)
            }
            runCatching { stackFocusRequester.requestFocus() }
        }

        val currentCard = cards.getOrNull(stackState.topItem) ?: cards.firstOrNull()

        fun scrollBy(delta: Int) {
            if (!isActive || cards.isEmpty()) return
            val baseIndex = pendingTargetIndex ?: stackState.topItem
            val target = (baseIndex + delta).coerceIn(0, cards.lastIndex)
            if (target == stackState.topItem && pendingTargetIndex == null && abs(stackState.topItemOffsetFraction) < 0.001f) return
            pendingTargetIndex = target
            scrollJob?.cancel()
            scrollJob = scope.launch {
                try {
                    // glimmer alpha24의 VerticalStack 내부 RevealAreaSize(18.dp)를 제외한 페이지 높이로 직접 보간한다.
                    // MutatePriority.PreventUserInput을 써야 내부 notifyAutoFocus → BringIntoView(Default)에 의해
                    // 애니메이션이 MutationInterruptedException으로 중단되지 않는다.
                    val revealPx = with(density) { 18.dp.roundToPx() }
                    val pageSizePx = (stackViewportHeightPx - revealPx).toFloat()
                    if (pageSizePx > 0f) {
                        stackState.scroll(MutatePriority.PreventUserInput) {
                            val currentPos = stackState.topItem + stackState.topItemOffsetFraction
                            val totalDistance = (target - currentPos) * pageSizePx
                            var prev = 0f
                            animate(
                                initialValue = 0f,
                                targetValue = totalDistance,
                                animationSpec = tween(durationMillis = 500, easing = FastOutSlowInEasing),
                            ) { value, _ ->
                                scrollBy(value - prev)
                                prev = value
                            }
                        }
                    }
                    stackState.scrollToItem(target)
                } finally {
                    if (pendingTargetIndex == target) {
                        pendingTargetIndex = null
                    }
                }
            }
        }

        fun triggerTopCardAction() {
            val index = pendingTargetIndex ?: stackState.topItem
            when (val card = cards.getOrNull(index)) {
                is GlassesCard.Headword -> EtymoSession.toggleLearned(this@ProjectedEtymoActivity, card.word.id)
                is GlassesCard.AncestryStep -> {
                    EtymoSession.selectOrOpenWord(card.ancestor.id)
                    onBackToMap()
                }

                is GlassesCard.RelatedWord -> {
                    EtymoSession.selectOrOpenWord(card.other.id)
                    onBackToMap()
                }

                is GlassesCard.NextWord -> {
                    EtymoSession.openWord(card.word.id)
                    onBackToMap()
                }

                null -> Unit
            }
        }

        // 로컬 함수 참조(::triggerTopCardAction)는 equals()가 캡처 상태를 무시하므로 람다로 감싼다.
        val currentOnLeft by rememberUpdatedState { scrollBy(-1) }
        val currentOnRight by rememberUpdatedState { scrollBy(+1) }
        val currentOnActivate by rememberUpdatedState { triggerTopCardAction() }
        DisposableEffect(isActive) {
            if (!isActive) return@DisposableEffect onDispose {}
            val handler = GlassesKeyHandler(
                onLeft = { currentOnLeft() },
                onRight = { currentOnRight() },
                onActivate = { currentOnActivate() },
            )
            onRegisterKeyHandler(handler)
            onDispose { onUnregisterKeyHandler(handler) }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (currentCard != null) {
                TitleChip {
                    Text(currentCard.chipLabel)
                }
                Spacer(Modifier.height(TitleChipDefaults.associatedContentSpacing))
            }
            VerticalStack(
                state = stackState,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .onSizeChanged { stackViewportHeightPx = it.height }
                    .focusRequester(stackFocusRequester),
            ) {
                items(
                    count = cards.size,
                    key = { index -> cards[index].key },
                ) { index ->
                    val card = cards[index]
                    val cardModifier = Modifier.itemDecoration(GlimmerTheme.shapes.medium)
                    when (card) {
                        is GlassesCard.Headword -> HeadwordCard(
                            card = card,
                            headwordFont = headwordFont,
                            modifier = cardModifier,
                            onToggleLearned = { EtymoSession.toggleLearned(this@ProjectedEtymoActivity, card.word.id) },
                        )

                        is GlassesCard.AncestryStep -> AncestryStepCard(
                            card = card,
                            headwordFont = headwordFont,
                            modifier = cardModifier,
                            onInspect = {
                                EtymoSession.selectOrOpenWord(card.ancestor.id)
                                onBackToMap()
                            },
                        )

                        is GlassesCard.RelatedWord -> RelatedWordCard(
                            card = card,
                            headwordFont = headwordFont,
                            modifier = cardModifier,
                            onOpen = {
                                EtymoSession.selectOrOpenWord(card.other.id)
                                onBackToMap()
                            },
                        )

                        is GlassesCard.NextWord -> NextWordCard(
                            card = card,
                            headwordFont = headwordFont,
                            modifier = cardModifier,
                            onOpenNext = {
                                EtymoSession.openWord(card.word.id)
                                onBackToMap()
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HeadwordCard(
    card: GlassesCard.Headword,
    headwordFont: FontFamily,
    modifier: Modifier = Modifier,
    onToggleLearned: () -> Unit,
) {
    val fontFamily = glassesWordFontFamily(card.word.word, headwordFont)
    val subtitle = listOfNotNull(
        card.word.language.nameKo,
        card.word.partOfSpeech,
    ).joinToString(" · ")
    val counts = buildList {
        if (card.ancestrySteps > 0) add("계보 ${card.ancestrySteps}")
        if (card.relatedCount > 0) add("연결 ${card.relatedCount}")
    }.joinToString(" · ")
    val footer = if (counts.isNotEmpty()) "$counts · 아래로 스와이프: 지도" else "아래로 스와이프: 지도로 돌아가기"
    ActionCard(
        modifier = modifier,
        title = {
            Text(
                text = displayTextOf(card.word.word),
                fontFamily = fontFamily,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        subtitle = {
            Text(
                text = subtitle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        action = {
            Button(onClick = onToggleLearned) {
                Text(if (card.isLearned) "학습 완료 ✓" else "학습 완료로 표시")
            }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = card.word.meaningKo,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = footer,
                style = GlimmerTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun AncestryStepCard(
    card: GlassesCard.AncestryStep,
    headwordFont: FontFamily,
    modifier: Modifier = Modifier,
    onInspect: () -> Unit,
) {
    val fontFamily = glassesWordFontFamily(card.ancestor.word, headwordFont)
    val arrow = if (card.edge.uncertain) "←?" else "←"
    val relationLine = "${card.child.word} $arrow ${card.ancestor.word}"
    // 화살표(←)는 비-ASCII이므로 두 표제어 텍스트만 검사해 순수 영문 줄은 산세리프를 유지한다.
    val relationFontFamily = glassesWordFontFamily("${card.child.word}${card.ancestor.word}", headwordFont)
    val uncertainSuffix = if (card.edge.uncertain) " (불확실)" else ""
    ActionCard(
        modifier = modifier,
        title = {
            Text(
                text = displayTextOf(card.ancestor.word),
                fontFamily = fontFamily,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        subtitle = {
            Text(
                text = "${card.ancestor.language.nameKo} · ${card.edge.type.labelKo}$uncertainSuffix",
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        action = {
            Button(onClick = onInspect) {
                Text("지도에서 보기")
            }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = displayTextOf(relationLine),
                fontFamily = relationFontFamily,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = displayTextOf("${card.ancestor.meaningKo} — ${card.edge.description}"),
                style = GlimmerTheme.typography.bodySmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun RelatedWordCard(
    card: GlassesCard.RelatedWord,
    headwordFont: FontFamily,
    modifier: Modifier = Modifier,
    onOpen: () -> Unit,
) {
    val fontFamily = glassesWordFontFamily(card.other.word, headwordFont)
    val uncertainSuffix = if (card.edge.uncertain) " (불확실)" else ""
    ActionCard(
        modifier = modifier,
        title = {
            Text(
                text = displayTextOf(card.other.word),
                fontFamily = fontFamily,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        subtitle = {
            Text(
                text = "${card.other.language.nameKo} · ${card.roleLabelKo}$uncertainSuffix",
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        action = {
            Button(onClick = onOpen) {
                Text("지도에서 이동")
            }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = card.other.meaningKo,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = displayTextOf(card.edge.description),
                style = GlimmerTheme.typography.bodySmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun NextWordCard(
    card: GlassesCard.NextWord,
    headwordFont: FontFamily,
    modifier: Modifier = Modifier,
    onOpenNext: () -> Unit,
) {
    val fontFamily = glassesWordFontFamily(card.word.word, headwordFont)
    val detail = if (card.unlearnedCount > 0) {
        "미학습 표본 단어 ${card.unlearnedCount}개 남음"
    } else {
        "표본 단어 탐색을 이어서 진행합니다."
    }
    ActionCard(
        modifier = modifier,
        title = {
            Text(
                text = displayTextOf(card.word.word),
                fontFamily = fontFamily,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        subtitle = {
            Text(
                text = "${card.word.language.nameKo} · ${card.word.meaningKo}",
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        action = {
            Button(onClick = onOpenNext) {
                Text("새 지도로 열기")
            }
        },
    ) {
        Text(
            text = detail,
            style = GlimmerTheme.typography.bodySmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
