package io.github.etymograph.android

import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.xr.glimmer.ActionCard
import androidx.xr.glimmer.Button
import androidx.xr.glimmer.GlimmerTheme
import androidx.xr.glimmer.Text
import androidx.xr.glimmer.TitleChip
import androidx.xr.glimmer.TitleChipDefaults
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
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class GlassesScreen {
    MAP,
    DETAIL_CARDS,
}

@OptIn(ExperimentalProjectedApi::class)
class ProjectedEtymoActivity : ComponentActivity() {
    private var displayController: ProjectedDisplayController? = null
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
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_TAB -> handler.onRight()
                else -> handler.onActivate()
            }
        }
        return true
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean =
        if (event != null && handleGlassesKeyEvent(event)) true else super.onKeyDown(keyCode, event)

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean =
        if (event != null && handleGlassesKeyEvent(event)) true else super.onKeyUp(keyCode, event)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        EtymoSession.ensureLoaded(this)
        EtymoSession.ensureMapStarted()

        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                activeKeyHandler = null
                runCatching {
                    displayController?.removeLayoutParamsFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
                displayController?.close()
                displayController = null
            }
        })

        initializeProjectedControllers()

        setContent {
            GlimmerTheme {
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
                        when (screen) {
                            GlassesScreen.MAP -> GlassesMapHud(
                                lexicon = SampleLexicon,
                                state = EtymoSession.explorer,
                                learned = EtymoSession.learned,
                                viewMode = EtymoSession.mapViewMode,
                                confirmExitPending = confirmExitPending,
                                onSelect = { EtymoSession.selectWord(it) },
                                onExpand = { EtymoSession.expandWord(it) },
                                onToggleViewMode = { EtymoSession.toggleMapViewMode() },
                                onClearExitWarning = { confirmExitPending = false },
                                onOpenDetail = { screen = GlassesScreen.DETAIL_CARDS },
                                onRegisterKeyHandler = { activeKeyHandler = it },
                            )

                            GlassesScreen.DETAIL_CARDS -> GlassesEtymologyCards(
                                onBackToMap = { screen = GlassesScreen.MAP },
                                onRegisterKeyHandler = { activeKeyHandler = it },
                            )
                        }
                    }
                }
            }
        }
    }

    private fun initializeProjectedControllers() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
        lifecycleScope.launch {
            runCatching {
                val deviceController = ProjectedDeviceController.create(this@ProjectedEtymoActivity)
                isVisualUiSupported = deviceController.capabilities.contains(CAPABILITY_VISUAL_UI)
            }
            if (!isVisualUiSupported) return@launch
            val controller = runCatching {
                ProjectedDisplayController.create(this@ProjectedEtymoActivity)
            }.getOrNull() ?: return@launch
            displayController = controller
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
        }
    }

    @Composable
    private fun GlassesEtymologyCards(
        onBackToMap: () -> Unit,
        onRegisterKeyHandler: (GlassesKeyHandler) -> Unit,
    ) {
        val selectedId = EtymoSession.explorer.selectedId
        val learned = EtymoSession.learned
        val headwordFont = etymoHeadwordFontFamily()
        val cards = remember(selectedId, learned) {
            GlassesDeck.build(SampleLexicon, selectedId, learned)
        }
        val activeWordId = (cards.firstOrNull() as? GlassesCard.Headword)?.word?.id
        val stackState = rememberStackState()
        val scope = rememberCoroutineScope()
        val stackFocusRequester = remember { FocusRequester() }

        LaunchedEffect(activeWordId) {
            if (cards.isNotEmpty()) {
                stackState.scrollToItem(0)
            }
            runCatching { stackFocusRequester.requestFocus() }
        }

        val currentCard = cards.getOrNull(stackState.topItem) ?: cards.firstOrNull()

        fun triggerTopCardAction() {
            when (val card = cards.getOrNull(stackState.topItem)) {
                is GlassesCard.Headword -> EtymoSession.toggleLearned(this@ProjectedEtymoActivity, card.word.id)
                is GlassesCard.AncestryStep -> {
                    EtymoSession.selectOrOpenWord(card.ancestor.id)
                    onBackToMap()
                }

                is GlassesCard.RelatedWord -> {
                    EtymoSession.selectOrOpenWord(card.other.id)
                    onBackToMap()
                }

                is GlassesCard.NextReview -> {
                    EtymoSession.openWord(card.word.id)
                    onBackToMap()
                }

                null -> Unit
            }
        }

        SideEffect {
            onRegisterKeyHandler(
                GlassesKeyHandler(
                    onLeft = {
                        val prev = (stackState.topItem - 1).coerceAtLeast(0)
                        scope.launch { stackState.animateScrollToItem(prev) }
                    },
                    onRight = {
                        val next = (stackState.topItem + 1).coerceAtMost((cards.size - 1).coerceAtLeast(0))
                        scope.launch { stackState.animateScrollToItem(next) }
                    },
                    onActivate = ::triggerTopCardAction,
                )
            )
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

                        is GlassesCard.NextReview -> NextReviewCard(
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
    val fontFamily = if (card.word.word.any { it.code > 127 }) headwordFont else FontFamily.SansSerif
    val subtitle = listOfNotNull(
        card.word.language.nameKo,
        card.word.partOfSpeech,
    ).joinToString(" · ")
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
                text = "아래로 스와이프: 지도로 돌아가기",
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
    val fontFamily = if (card.ancestor.word.any { it.code > 127 }) headwordFont else FontFamily.SansSerif
    val arrow = if (card.edge.uncertain) "←?" else "←"
    val relationLine = "${card.child.word} $arrow ${card.ancestor.word}"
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
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${card.ancestor.meaningKo} — ${card.edge.description}",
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
    val fontFamily = if (card.other.word.any { it.code > 127 }) headwordFont else FontFamily.SansSerif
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
                text = "${card.other.language.nameKo} · ${card.edge.type.labelKo}$uncertainSuffix",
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
                text = card.edge.description,
                style = GlimmerTheme.typography.bodySmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun NextReviewCard(
    card: GlassesCard.NextReview,
    headwordFont: FontFamily,
    modifier: Modifier = Modifier,
    onOpenNext: () -> Unit,
) {
    val fontFamily = if (card.word.word.any { it.code > 127 }) headwordFont else FontFamily.SansSerif
    val detail = if (card.unlearnedCount > 0) {
        "미학습 표본 단어 ${card.unlearnedCount}개 남음"
    } else {
        "표본 단어 복습을 이어서 진행합니다."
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
