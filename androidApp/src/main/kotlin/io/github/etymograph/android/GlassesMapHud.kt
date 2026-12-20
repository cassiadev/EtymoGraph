package io.github.etymograph.android

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateOffsetAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.xr.glimmer.Text
import androidx.xr.glimmer.onIndirectPointerGesture
import io.github.etymograph.explorer.ExplorerState
import io.github.etymograph.explorer.hiddenNeighborCount
import io.github.etymograph.explorer.visibleRelations
import io.github.etymograph.glasses.GlassesMapFocus
import io.github.etymograph.glasses.GlassesMapNav
import io.github.etymograph.glasses.GlassesMapViewMode
import io.github.etymograph.graph.GraphLayout
import io.github.etymograph.model.Language
import io.github.etymograph.model.LanguageFamily
import io.github.etymograph.model.Lexicon
import io.github.etymograph.model.RelationEdge
import io.github.etymograph.model.RelationType
import io.github.etymograph.ui.Curve
import io.github.etymograph.ui.curveBetween
import io.github.etymograph.ui.displayTextOf
import io.github.etymograph.ui.etymoHeadwordFontFamily
import kotlin.math.roundToInt

internal data class GlassesKeyHandler(
    val onLeft: () -> Unit,
    val onRight: () -> Unit,
    val onActivate: () -> Unit,
)

/**
 * Display Glasses(450×394, 광학 시스루) 전용 투명 어원 지도 HUD.
 * - 바탕은 순수 검정(#000000 = 투과형 렌즈에서 100% 투명)으로 두어 현실 시야를 가리지 않는다.
 * - 터치패드 앞/뒤 스와이프로 지도 위 단어와 상단 모드 칩을 순회하고, 탭으로 확장(+n)·모드 전환·상세 카드 열기를 수행한다.
 */
@Composable
internal fun GlassesMapHud(
    lexicon: Lexicon,
    state: ExplorerState,
    learned: Set<String>,
    viewMode: GlassesMapViewMode,
    confirmExitPending: Boolean,
    onSelect: (String) -> Unit,
    onExpand: (String) -> Unit,
    onToggleViewMode: () -> Unit,
    onClearExitWarning: () -> Unit,
    onOpenDetail: () -> Unit,
    onRegisterKeyHandler: (GlassesKeyHandler) -> Unit,
) {
    val headwordFont = etymoHeadwordFontFamily()
    val orderedIds = remember(state.positions) { GlassesMapNav.orderedNodeIds(state) }
    val selectedId = state.selectedId ?: orderedIds.firstOrNull()
    var focusOnModeChip by remember(state.mapNumber) { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }
    LaunchedEffect(state.selectedId) {
        // 폰에서 다른 단어를 선택하면 안경 포커스도 바로 그 단어로 맞춘다.
        focusOnModeChip = false
    }

    val currentFocus: GlassesMapFocus? =
        if (focusOnModeChip) GlassesMapFocus.ModeToggle else selectedId?.let { GlassesMapFocus.Word(it) }

    fun step(delta: Int) {
        onClearExitWarning()
        when (val next = GlassesMapNav.stepFocus(state, currentFocus, delta)) {
            GlassesMapFocus.ModeToggle -> focusOnModeChip = true
            is GlassesMapFocus.Word -> {
                focusOnModeChip = false
                onSelect(next.id)
            }

            null -> Unit
        }
    }

    fun activateFocused() {
        onClearExitWarning()
        if (focusOnModeChip) {
            onToggleViewMode()
            return
        }
        val id = selectedId ?: return
        if (state.hiddenNeighborCount(lexicon, id) > 0) {
            onExpand(id)
        } else {
            onOpenDetail()
        }
    }

    // 루트 onPreviewKeyEvent와 Activity.onKeyDown 폴백이 D-pad 키를 전달할 수 있도록 최신 콜백을 등록한다.
    SideEffect {
        onRegisterKeyHandler(
            GlassesKeyHandler(
                onLeft = { step(-1) },
                onRight = { step(+1) },
                onActivate = ::activateFocused,
            )
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(focusRequester)
            .focusTarget()
            .onIndirectPointerGesture(
                enabled = true,
                onSwipeForward = { step(+1) },
                onSwipeBackward = { step(-1) },
                onClick = ::activateFocused,
            ),
    ) {
        // 상단 전용 바: 조감도 ↔ 포커스 칩을 지도 영역 밖에 두어 맨 위 조어 노드와 겹치지 않게 한다.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 10.dp, end = 10.dp, top = 6.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            BasicText(
                text = "EtymoGraph · ${orderedIds.size}단어",
                style = TextStyle(color = GlassesPalette.EraLabel, fontSize = 11.sp, fontWeight = FontWeight.Medium),
            )
            GlassesModeChip(
                viewMode = viewMode,
                focused = focusOnModeChip,
            )
        }

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clipToBounds(),
        ) {
            val density = LocalDensity.current
            val viewWidthPx = with(density) { maxWidth.toPx() }
            val viewHeightPx = with(density) { maxHeight.toPx() }
            val dpPx = density.density

            // 카메라 목표 위치 계산: 포커스 모드는 소규모 전체/대규모 이웃 중심, 조감도 모드는 항상 전체 맞춤.
            val framingIds = remember(lexicon, state, viewMode) {
                GlassesMapNav.framingTargetIds(lexicon, state, viewMode)
            }
            val targetCamera = remember(state.positions, framingIds, selectedId, viewMode, viewWidthPx, viewHeightPx, dpPx) {
                computeGlassesCamera(
                    state = state,
                    framingIds = framingIds,
                    selectedId = selectedId,
                    viewMode = viewMode,
                    viewSize = Size(viewWidthPx, viewHeightPx),
                    dpPx = dpPx,
                )
            }
            val animScale by animateFloatAsState(targetCamera.scale, animationSpec = tween(220), label = "glassesScale")
            val animPan by animateOffsetAsState(targetCamera.pan, animationSpec = tween(220), label = "glassesPan")

            val minNodeW = if (viewMode == GlassesMapViewMode.OVERVIEW) 56f else 92f
            val minNodeH = if (viewMode == GlassesMapViewMode.OVERVIEW) 24f else 34f
            val nodeW = (134f * animScale).coerceIn(minNodeW, 134f) * dpPx
            val nodeH = (46f * animScale).coerceIn(minNodeH, 46f) * dpPx
            val center = Offset(viewWidthPx / 2f, viewHeightPx / 2f)

            fun worldToScreen(wx: Float, wy: Float): Offset =
                Offset(center.x + animPan.x + wx * dpPx * animScale, center.y + animPan.y + wy * dpPx * animScale)

            val rects = remember(state.positions, animPan, animScale, nodeW, nodeH, viewWidthPx, viewHeightPx) {
                state.positions.mapValues { (_, p) ->
                    val c = worldToScreen(p.x, p.y)
                    Rect(c.x - nodeW / 2f, c.y - nodeH / 2f, c.x + nodeW / 2f, c.y + nodeH / 2f)
                }
            }

            val visibleEdges = remember(state.positions) { state.visibleRelations(lexicon) }
            val ancestryEdges = remember(selectedId) {
                selectedId?.let { lexicon.ancestryOf(it).toSet() }.orEmpty()
            }
            val cognateIds = remember(selectedId, visibleEdges) {
                if (selectedId == null) emptySet()
                else visibleEdges
                    .filter { it.type == RelationType.COGNATE_OF && (it.fromId == selectedId || it.toId == selectedId) }
                    .map { it.otherEnd(selectedId) }
                    .toSet()
            }

            // 시대 층 구분선과 어원 연결선(Canvas)
            Canvas(Modifier.fillMaxSize()) {
                drawEraBandGuides(center.y, animPan.y, animScale, dpPx)
                // 일반 연결선을 먼저 그리고, 선택 단어의 계보선·동계어선을 위에 덧그린다.
                val (highlighted, normal) = visibleEdges.partition {
                    it in ancestryEdges || (it.type == RelationType.COGNATE_OF && selectedId != null && (it.fromId == selectedId || it.toId == selectedId))
                }
                normal.forEach { edge ->
                    drawGlassesEdge(edge, rects, isAncestry = false, isSelectedCognate = false, scale = animScale)
                }
                highlighted.forEach { edge ->
                    drawGlassesEdge(
                        edge = edge,
                        rects = rects,
                        isAncestry = edge in ancestryEdges,
                        isSelectedCognate = edge.type == RelationType.COGNATE_OF,
                        scale = animScale,
                    )
                }
            }

            // 왼쪽 가장자리에 현재 화면에 보이는 시대 층의 짧은 이름만 은은하게 표시한다.
            val presentEras = remember(state.positions) {
                state.positions.keys.map { lexicon.word(it).language.era }.toSet()
            }
            presentEras.forEach { era ->
                val bandY = worldToScreen(0f, GraphLayout.BAND_EDGES[era.ordinal] + 18f).y
                if (bandY in 4f..(viewHeightPx - 20f)) {
                    BasicText(
                        text = era.shortKo,
                        style = TextStyle(color = GlassesPalette.EraLabel, fontSize = 10.sp, fontWeight = FontWeight.Medium),
                        modifier = Modifier.offset { IntOffset(8.dp.roundToPx(), bandY.roundToInt()) },
                    )
                }
            }

            // 단어 노드 캡슐
            val nodeWidthDp = with(density) { nodeW.toDp() }
            val nodeHeightDp = with(density) { nodeH.toDp() }
            state.positions.keys.forEach { id ->
                val rect = rects[id] ?: return@forEach
                val word = lexicon.word(id)
                val isSelected = id == selectedId
                val isCognate = id in cognateIds
                val isLearned = id in learned
                val hiddenCount = state.hiddenNeighborCount(lexicon, id)

                GlassesNodeChip(
                    wordText = word.word,
                    language = word.language,
                    headwordFont = headwordFont,
                    isSelected = isSelected,
                    isFocused = isSelected && !focusOnModeChip,
                    isCognate = isCognate,
                    isLearned = isLearned,
                    hiddenCount = hiddenCount,
                    compact = viewMode == GlassesMapViewMode.OVERVIEW && animScale < 0.6f,
                    modifier = Modifier
                        .offset { IntOffset(rect.left.roundToInt(), rect.top.roundToInt()) }
                        .size(nodeWidthDp, nodeHeightDp),
                )
            }
        }

        // 하단 1줄 요약 + 터치패드 조작 힌트 바
        if (selectedId != null) {
            val selectedWord = lexicon.word(selectedId)
            val index = orderedIds.indexOf(selectedId).coerceAtLeast(0)
            val hidden = state.hiddenNeighborCount(lexicon, selectedId)
            GlassesBottomBar(
                word = selectedWord.word,
                language = selectedWord.language,
                meaningKo = selectedWord.meaningKo,
                headwordFont = headwordFont,
                isLearned = selectedId in learned,
                viewMode = viewMode,
                focusOnModeChip = focusOnModeChip,
                confirmExitPending = confirmExitPending,
                hiddenNeighbors = hidden,
                positionIndex = index,
                totalNodes = orderedIds.size,
            )
        }
    }
}

private data class GlassesCamera(val pan: Offset, val scale: Float)

private fun computeGlassesCamera(
    state: ExplorerState,
    framingIds: Set<String>,
    selectedId: String?,
    viewMode: GlassesMapViewMode,
    viewSize: Size,
    dpPx: Float,
): GlassesCamera {
    if (framingIds.isEmpty() || viewSize.width <= 1f || viewSize.height <= 1f) {
        return GlassesCamera(Offset.Zero, 0.85f)
    }
    val halfNodeW = 72f * dpPx
    val halfNodeH = 30f * dpPx
    var minX = Float.POSITIVE_INFINITY
    var maxX = Float.NEGATIVE_INFINITY
    var minY = Float.POSITIVE_INFINITY
    var maxY = Float.NEGATIVE_INFINITY
    for (id in framingIds) {
        val p = state.positions[id] ?: continue
        val px = p.x * dpPx
        val py = p.y * dpPx
        minX = minOf(minX, px - halfNodeW)
        maxX = maxOf(maxX, px + halfNodeW)
        minY = minOf(minY, py - halfNodeH)
        maxY = maxOf(maxY, py + halfNodeH)
    }
    val groupW = (maxX - minX).coerceAtLeast(halfNodeW * 2f)
    val groupH = (maxY - minY).coerceAtLeast(halfNodeH * 2f)
    val marginX = (if (viewMode == GlassesMapViewMode.OVERVIEW) 12f else 20f) * dpPx
    val marginY = (if (viewMode == GlassesMapViewMode.OVERVIEW) 12f else 18f) * dpPx
    val availW = (viewSize.width - 2f * marginX).coerceAtLeast(80f)
    val availH = (viewSize.height - 2f * marginY).coerceAtLeast(80f)

    // 조감도 모드는 전체 지도가 다 들어오도록 0.36배까지 축소를 허용하고, 포커스 모드는 가독성 하한(0.62배)을 유지한다.
    val minScale = if (viewMode == GlassesMapViewMode.OVERVIEW) 0.36f else 0.62f
    val scale = minOf(availW / groupW, availH / groupH).coerceIn(minScale, 1.02f)
    val groupCenter = Offset((minX + maxX) / 2f, (minY + maxY) / 2f)
    var pan = Offset(-groupCenter.x * scale, -groupCenter.y * scale)

    // 최소 배율 제한 때문에 선택 노드가 화면 가장자리 밖으로 밀리면 선택 노드 기준으로 보정한다.
    val selPoint = selectedId?.let { state.positions[it] }
    if (selPoint != null) {
        val sx = pan.x + selPoint.x * dpPx * scale
        val sy = pan.y + selPoint.y * dpPx * scale
        val limX = (viewSize.width / 2f - halfNodeW * scale - marginX * 0.5f).coerceAtLeast(0f)
        val limY = (viewSize.height / 2f - halfNodeH * scale - marginY * 0.5f).coerceAtLeast(0f)
        val dx = when {
            sx < -limX -> -limX - sx
            sx > limX -> limX - sx
            else -> 0f
        }
        val dy = when {
            sy < -limY -> -limY - sy
            sy > limY -> limY - sy
            else -> 0f
        }
        pan = Offset(pan.x + dx, pan.y + dy)
    }
    return GlassesCamera(pan = pan, scale = scale)
}

private fun DrawScope.drawEraBandGuides(centerY: Float, panY: Float, scale: Float, dpPx: Float) {
    val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 6.dp.toPx()))
    for (i in 1 until GraphLayout.BAND_EDGES.lastIndex) {
        val y = centerY + panY + GraphLayout.BAND_EDGES[i] * dpPx * scale
        if (y in 0f..size.height) {
            drawLine(
                color = GlassesPalette.BandRule,
                start = Offset(0f, y),
                end = Offset(size.width, y),
                strokeWidth = 1.dp.toPx(),
                pathEffect = dash,
            )
        }
    }
}

private fun DrawScope.drawGlassesEdge(
    edge: RelationEdge,
    rects: Map<String, Rect>,
    isAncestry: Boolean,
    isSelectedCognate: Boolean,
    scale: Float,
) {
    val fromId = if (edge.type.directed) edge.toId else edge.fromId
    val toId = if (edge.type.directed) edge.fromId else edge.toId
    val fromRect = rects[fromId] ?: return
    val toRect = rects[toId] ?: return
    val curve = curveBetween(fromRect, toRect)

    val color = when {
        isAncestry -> GlassesPalette.Ancestry
        isSelectedCognate || edge.type == RelationType.COGNATE_OF -> GlassesPalette.Cognate
        edge.type == RelationType.SIMILAR_FORM -> GlassesPalette.Similar
        else -> GlassesPalette.EdgeDefault
    }
    val alpha = when {
        edge.uncertain -> if (isAncestry) 0.65f else 0.35f
        isAncestry || isSelectedCognate -> 1f
        else -> 0.6f
    }
    val widthPx = (if (isAncestry) 2.6.dp else 1.6.dp).toPx()
    val dash = when (edge.type) {
        RelationType.INHERITED_FROM -> null
        RelationType.BORROWED_FROM -> floatArrayOf(7.dp.toPx(), 4.dp.toPx())
        RelationType.DERIVED_FROM -> floatArrayOf(2.dp.toPx(), 4.dp.toPx())
        RelationType.COGNATE_OF -> floatArrayOf(2.dp.toPx(), 4.dp.toPx())
        RelationType.SIMILAR_FORM -> floatArrayOf(8.dp.toPx(), 3.dp.toPx(), 2.dp.toPx(), 3.dp.toPx())
        RelationType.TRANSLATION_EQUIVALENT -> floatArrayOf(9.dp.toPx(), 5.dp.toPx())
    }
    val effect = dash?.let { PathEffect.dashPathEffect(it) }
    val tint = color.copy(alpha = color.alpha * alpha)

    val path = Path().apply {
        moveTo(curve.start.x, curve.start.y)
        cubicTo(curve.c1.x, curve.c1.y, curve.c2.x, curve.c2.y, curve.end.x, curve.end.y)
    }
    drawPath(path, tint, style = Stroke(width = widthPx, pathEffect = effect, cap = StrokeCap.Round))

    if (edge.type.directed) {
        drawArrowHead(curve, tint, widthPx, scale)
    }
}

private fun DrawScope.drawArrowHead(curve: Curve, color: Color, strokeWidthPx: Float, scale: Float) {
    val dir = curve.endDirection()
    val perp = Offset(-dir.y, dir.x)
    val len = (7.dp.toPx() * scale.coerceIn(0.75f, 1.1f))
    val halfW = len * 0.55f
    val tip = curve.end
    val base = tip - dir * len
    val head = Path().apply {
        moveTo(base.x + perp.x * halfW, base.y + perp.y * halfW)
        lineTo(tip.x, tip.y)
        lineTo(base.x - perp.x * halfW, base.y - perp.y * halfW)
    }
    drawPath(head, color, style = Stroke(width = strokeWidthPx, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

@Composable
private fun GlassesModeChip(
    viewMode: GlassesMapViewMode,
    focused: Boolean,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(14.dp)
    val nextMode = if (viewMode == GlassesMapViewMode.FOCUS) GlassesMapViewMode.OVERVIEW else GlassesMapViewMode.FOCUS
    val label = if (focused) "${nextMode.labelKo}로 전환" else viewMode.labelKo
    Box(
        modifier = modifier
            .clip(shape)
            .background(if (focused) GlassesPalette.NodeSelectedBg else GlassesPalette.BarBg)
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = if (focused) Color.White else GlassesPalette.BarBorder,
                shape = shape,
            )
            .padding(horizontal = 10.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            text = label,
            maxLines = 1,
            style = TextStyle(
                color = if (focused) Color.White else GlassesPalette.Hint,
                fontSize = 12.sp,
                fontWeight = if (focused) FontWeight.Bold else FontWeight.Medium,
            ),
        )
    }
}

@Composable
private fun GlassesNodeChip(
    wordText: String,
    language: Language,
    headwordFont: FontFamily,
    isSelected: Boolean,
    isFocused: Boolean,
    isCognate: Boolean,
    isLearned: Boolean,
    hiddenCount: Int,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(if (compact) 7.dp else 10.dp)
    val langAccent = glassesLanguageColor(language)
    val borderColor = when {
        isFocused -> Color.White
        isSelected -> GlassesPalette.Ancestry
        isCognate -> GlassesPalette.Cognate
        else -> langAccent.copy(alpha = 0.65f)
    }
    val borderWidth = if (isFocused) 2.dp else if (isSelected) 1.5.dp else 1.dp
    val bgColor = if (isSelected) GlassesPalette.NodeSelectedBg else GlassesPalette.NodeBg
    // 450×394 저해상도에서는 일반 라틴 문자는 산세리프가 또렷하고, 옛 문자(ḗ, ḱ, ₂, æ 등)만 Noto Serif를 쓴다.
    val fontFamily = if (wordText.any { it.code > 127 }) headwordFont else FontFamily.SansSerif
    // 짧은 단어와 긴 단어의 크기 편차를 줄이도록 상한을 낮추고(웹 지도 17~21sp 비율과 유사), 칩 안쪽 가로 여백을 줄여 긴 단어 가독성을 확보한다.
    val minFont = if (compact) 9.5.sp else 11.5.sp
    val maxFont = if (compact) 11.5.sp else 14.5.sp

    Box(modifier) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(shape)
                .background(bgColor)
                .border(borderWidth, borderColor, shape)
                .padding(horizontal = if (compact) 3.dp else 5.dp, vertical = if (compact) 2.dp else 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Box(
                    Modifier
                        .size(if (compact) 4.dp else 5.dp)
                        .clip(CircleShape)
                        .background(langAccent),
                )
                Spacer(Modifier.width(if (compact) 2.5.dp else 4.dp))
                BasicText(
                    text = displayTextOf(wordText),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    autoSize = TextAutoSize.StepBased(minFontSize = minFont, maxFontSize = maxFont, stepSize = 0.5.sp),
                    style = TextStyle(
                        color = if (isSelected) Color.White else GlassesPalette.TextPrimary,
                        fontFamily = fontFamily,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        textAlign = TextAlign.Center,
                    ),
                )
            }
        }

        // 확장 가능한 연결 개수(+n) 배지
        if (hiddenCount > 0) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 4.dp, y = (-5).dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (isSelected) GlassesPalette.Ancestry else GlassesPalette.BadgeBg)
                    .border(1.dp, Color.Black, RoundedCornerShape(8.dp))
                    .padding(horizontal = 5.dp, vertical = 1.dp),
            ) {
                BasicText(
                    text = "+$hiddenCount",
                    style = TextStyle(color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold),
                )
            }
        }

        // 학습 완료 표시 점
        if (isLearned) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .offset(x = (-3).dp, y = (-3).dp)
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(GlassesPalette.Learned)
                    .border(1.dp, Color.Black, CircleShape),
            )
        }
    }
}

@Composable
private fun GlassesBottomBar(
    word: String,
    language: Language,
    meaningKo: String,
    headwordFont: FontFamily,
    isLearned: Boolean,
    viewMode: GlassesMapViewMode,
    focusOnModeChip: Boolean,
    confirmExitPending: Boolean,
    hiddenNeighbors: Int,
    positionIndex: Int,
    totalNodes: Int,
) {
    val shape = RoundedCornerShape(14.dp)
    val fontFamily = if (word.any { it.code > 127 }) headwordFont else FontFamily.SansSerif
    val nextMode = if (viewMode == GlassesMapViewMode.FOCUS) GlassesMapViewMode.OVERVIEW else GlassesMapViewMode.FOCUS
    val actionHint = when {
        confirmExitPending -> "한 번 더 아래로 스와이프하면 닫기"
        focusOnModeChip -> "탭: ${nextMode.labelKo} 보기로 전환 · 스와이프: 단어 이동"
        hiddenNeighbors > 0 -> "탭: +$hiddenNeighbors 펼치기 · 이동 (${positionIndex + 1}/$totalNodes)"
        else -> "탭: 상세·학습 카드 · 이동 (${positionIndex + 1}/$totalNodes)"
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 8.dp)
            .clip(shape)
            .background(GlassesPalette.BarBg)
            .border(1.dp, if (confirmExitPending) GlassesPalette.ExitWarn else GlassesPalette.BarBorder, shape)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (focusOnModeChip) {
                BasicText(
                    text = "지도 보기 모드",
                    maxLines = 1,
                    style = TextStyle(
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                )
                Text(
                    text = "현재: ${viewMode.labelKo}",
                    color = GlassesPalette.Cognate,
                    fontSize = 16.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            } else {
                Box(
                    Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(glassesLanguageColor(language)),
                )
                BasicText(
                    text = displayTextOf(word),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = TextStyle(
                        color = Color.White,
                        fontFamily = fontFamily,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                )
                Text(
                    text = "${language.nameKo} · $meaningKo",
                    color = GlassesPalette.TextPrimary,
                    fontSize = 16.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (isLearned) {
                    BasicText(
                        text = "✓",
                        style = TextStyle(color = GlassesPalette.Learned, fontSize = 16.sp, fontWeight = FontWeight.Bold),
                    )
                }
            }
        }
        BasicText(
            text = actionHint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = TextStyle(
                color = if (confirmExitPending) GlassesPalette.ExitWarn else GlassesPalette.Hint,
                fontSize = 13.sp,
                fontWeight = if (confirmExitPending) FontWeight.Bold else FontWeight.Medium,
            ),
        )
    }
}

private object GlassesPalette {
    val NodeBg = Color(0xFF10151C)
    val NodeSelectedBg = Color(0xFF1C2632)
    val BarBg = Color(0xFF12171F)
    val BarBorder = Color(0x55FFFFFF)
    val ExitWarn = Color(0xFFFFB74D)
    val BadgeBg = Color(0xFF2B3B4E)
    val TextPrimary = Color(0xFFEAF2FA)
    val Hint = Color(0xFFA2B8CC)
    val EraLabel = Color(0x889AB2C8)
    val BandRule = Color(0x28FFFFFF)
    val EdgeDefault = Color(0xFFC8D5E2)
    val Ancestry = Color(0xFFFF7A5C)
    val Cognate = Color(0xFF6ECBFF)
    val Similar = Color(0xFFD09CFF)
    val Learned = Color(0xFF5CE07E)
}

/** 광학 시스루 렌즈에서도 잘 보이는 고명도 어파 색상(게르만=청록·하늘, 이탈리아=호박·코랄, 조어=은회색). */
private fun glassesLanguageColor(language: Language): Color = when (language.family) {
    LanguageFamily.GERMANIC -> if (language.historical) Color(0xFF7EC0FF) else Color(0xFF4CA6FF)
    LanguageFamily.ITALIC -> if (language.historical) Color(0xFFFFB87A) else Color(0xFFFF8F5A)
    null -> Color(0xFFC2CDD8)
}
