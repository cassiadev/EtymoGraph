package io.github.etymograph.glasses

import io.github.etymograph.explorer.ExplorerState
import io.github.etymograph.graph.Point
import io.github.etymograph.model.Lexicon

/** Display Glasses 투명 지도의 카메라 모드. */
enum class GlassesMapViewMode(val labelKo: String) {
    /** 노드가 많아지면 선택 단어와 직접 이웃 중심으로 자동 확대해 가독성을 유지한다. */
    FOCUS("포커스"),

    /** 펼쳐진 모든 단어가 한 화면에 다 들어오도록 전체 조감도로 맞춘다. */
    OVERVIEW("조감도"),
}

/** 지도 화면에서 앞/뒤 스와이프(또는 좌/우 방향키)로 순회하는 포커스 대상. */
sealed interface GlassesMapFocus {
    /** 지도 상단의 조감도 ↔ 포커스 전환 칩. */
    data object ModeToggle : GlassesMapFocus

    /** 지도 위 단어 노드. */
    data class Word(val id: String) : GlassesMapFocus
}

/** 안경 지도의 카메라 위치(픽셀 이동량)와 배율. */
data class GlassesCamera(
    val panX: Float,
    val panY: Float,
    val scale: Float,
)

/**
 * Display Glasses 투명 어원 지도에서 터치패드 앞/뒤 스와이프로 노드를 이동하고
 * 작은 화면(450×394)에 맞춰 보여 줄 대상 노드와 카메라를 계산하는 순수 Kotlin 로직.
 */
object GlassesMapNav {
    /** 포커스 모드에서 전체 지도를 한 화면에 담는 최대 노드 수. 이를 넘으면 선택 노드 주변으로 좁힌다. */
    const val FULL_MAP_MAX_NODES = 7

    const val FOCUS_MIN_SCALE = 0.62f
    const val OVERVIEW_MIN_SCALE = 0.24f
    const val MAX_SCALE = 1.02f
    private const val OVERVIEW_REF_SCALE = 0.36f
    private const val DEFAULT_SCALE = 0.85f
    private const val BADGE_OVERHANG_DP = 5f

    /**
     * 배율에 따른 노드 칩 너비(dp).
     * 넓은 조감도(0.24~0.36)에서는 인접 간격(156 * scale)보다 여유 있게 줄여 겹침·가장자리 잘림을 막고,
     * 포커스 최소 배율(0.62 → 90dp)에서는 긴 단어 가독성을 확보하도록 연속 구간 보간한다.
     */
    fun nodeWidthDp(scale: Float): Float = when {
        scale <= OVERVIEW_REF_SCALE -> (134f * scale).coerceAtLeast(32f)
        scale <= FOCUS_MIN_SCALE -> {
            val refW = 134f * OVERVIEW_REF_SCALE
            val t = (scale - OVERVIEW_REF_SCALE) / (FOCUS_MIN_SCALE - OVERVIEW_REF_SCALE)
            refW + (90f - refW) * t
        }
        else -> {
            val t = ((scale - FOCUS_MIN_SCALE) / (1f - FOCUS_MIN_SCALE)).coerceIn(0f, 1f)
            90f + (134f - 90f) * t
        }
    }

    /** 배율에 따른 노드 칩 높이(dp). (0.24 → 20dp, 0.36 → 24dp, 0.62 → 34dp, 1.0 → 46dp) */
    fun nodeHeightDp(scale: Float): Float = when {
        scale <= OVERVIEW_REF_SCALE -> (24f * (scale / OVERVIEW_REF_SCALE)).coerceAtLeast(20f)
        scale <= FOCUS_MIN_SCALE -> {
            val t = (scale - OVERVIEW_REF_SCALE) / (FOCUS_MIN_SCALE - OVERVIEW_REF_SCALE)
            24f + (34f - 24f) * t
        }
        else -> {
            val t = ((scale - FOCUS_MIN_SCALE) / (1f - FOCUS_MIN_SCALE)).coerceIn(0f, 1f)
            34f + (46f - 34f) * t
        }
    }

    /**
     * 현대어(아래) → 조어(위) 방향으로 거슬러 올라가며, 같은 시대 층에서는 항상 왼쪽에서 오른쪽 순서로 정렬한다.
     * 같은 층 안에서는 ← 가 왼쪽, → 가 오른쪽으로 일관되게 움직이고, 한 층이 끝나면 위(조상)로 올라가
     * 마지막에 상단 모드 전환 칩([GlassesMapFocus.ModeToggle])에 닿는다.
     */
    fun orderedNodeIds(state: ExplorerState): List<String> =
        state.positions.entries
            .sortedWith(
                compareByDescending<Map.Entry<String, Point>> { it.value.y }
                    .thenBy { it.value.x }
                    .thenBy { it.key }
            )
            .map { it.key }

    /**
     * 지도 화면의 전체 순회 순서: 아래→위·왼→오 단어들 뒤에 상단 모드 전환 칩을 둔다.
     */
    fun focusOrder(state: ExplorerState): List<GlassesMapFocus> {
        val words = orderedNodeIds(state).map { GlassesMapFocus.Word(it) }
        return if (words.isEmpty()) emptyList() else words + GlassesMapFocus.ModeToggle
    }

    /** 현재 포커스([current])에서 [delta](+1 앞, -1 뒤)만큼 순환 이동한 다음 대상을 돌려준다. */
    fun stepFocus(state: ExplorerState, current: GlassesMapFocus?, delta: Int): GlassesMapFocus? {
        val order = focusOrder(state)
        if (order.isEmpty()) return null
        val fallback = state.selectedId?.let { GlassesMapFocus.Word(it) }
        val currentIndex = order.indexOf(current ?: fallback)
        if (currentIndex < 0) return order.first()
        val nextIndex = (currentIndex + delta).mod(order.size)
        return order[nextIndex]
    }

    /**
     * 안경 지도가 한 화면에 맞출 노드 집합.
     * [viewMode]가 [GlassesMapViewMode.OVERVIEW]이면 항상 펼쳐진 모든 노드를 포함하고,
     * [GlassesMapViewMode.FOCUS]이면 노드가 많아질 때 선택 단어 + 직접 이웃으로 좁힌다.
     */
    fun framingTargetIds(
        lexicon: Lexicon,
        state: ExplorerState,
        viewMode: GlassesMapViewMode = GlassesMapViewMode.FOCUS,
    ): Set<String> {
        val visible = state.positions.keys
        if (viewMode == GlassesMapViewMode.OVERVIEW || visible.size <= FULL_MAP_MAX_NODES) return visible
        val selected = state.selectedId ?: return visible
        if (selected !in visible) return visible
        val neighbors = lexicon.relationsOf(selected)
            .map { it.otherEnd(selected) }
            .filter { it in visible }
        return buildSet {
            add(selected)
            addAll(neighbors)
        }
    }

    /**
     * [framingIds]를 화면 안에 담는 목표 카메라(이동량·배율)를 계산한다.
     * 실제 렌더되는 노드 칩 크기([nodeWidthDp], [nodeHeightDp])와 배지 돌출 여백을 반영해 가장자리 잘림을 방지한다.
     */
    fun computeCamera(
        state: ExplorerState,
        framingIds: Set<String>,
        selectedId: String?,
        viewMode: GlassesMapViewMode,
        viewWidthPx: Float,
        viewHeightPx: Float,
        dpPx: Float,
    ): GlassesCamera {
        if (framingIds.isEmpty() || viewWidthPx <= 1f || viewHeightPx <= 1f || dpPx <= 0f) {
            return GlassesCamera(0f, 0f, DEFAULT_SCALE)
        }
        var minCenterX = Float.POSITIVE_INFINITY
        var maxCenterX = Float.NEGATIVE_INFINITY
        var minCenterY = Float.POSITIVE_INFINITY
        var maxCenterY = Float.NEGATIVE_INFINITY
        for (id in framingIds) {
            val p = state.positions[id] ?: continue
            val px = p.x * dpPx
            val py = p.y * dpPx
            minCenterX = minOf(minCenterX, px)
            maxCenterX = maxOf(maxCenterX, px)
            minCenterY = minOf(minCenterY, py)
            maxCenterY = maxOf(maxCenterY, py)
        }
        if (!minCenterX.isFinite() || !minCenterY.isFinite()) {
            return GlassesCamera(0f, 0f, DEFAULT_SCALE)
        }

        val spanX = maxCenterX - minCenterX
        val spanY = maxCenterY - minCenterY
        val marginX = (if (viewMode == GlassesMapViewMode.OVERVIEW) 8f else 20f) * dpPx
        val marginY = (if (viewMode == GlassesMapViewMode.OVERVIEW) 8f else 18f) * dpPx
        val availW = (viewWidthPx - 2f * marginX).coerceAtLeast(80f)
        val availH = (viewHeightPx - 2f * marginY).coerceAtLeast(80f)

        // span * s + chip(s)는 배율 s에 대해 단조 증가하므로 [minScale, MAX_SCALE] 이분 탐색으로 진동·오버슈트 없이 최대 배율을 구한다.
        val minScale = if (viewMode == GlassesMapViewMode.OVERVIEW) OVERVIEW_MIN_SCALE else FOCUS_MIN_SCALE
        fun fits(s: Float): Boolean {
            val chipW = (nodeWidthDp(s) + 2f * BADGE_OVERHANG_DP) * dpPx
            val chipH = (nodeHeightDp(s) + 2f * BADGE_OVERHANG_DP) * dpPx
            return spanX * s + chipW <= availW && spanY * s + chipH <= availH
        }
        val scale = when {
            fits(MAX_SCALE) -> MAX_SCALE
            !fits(minScale) -> minScale
            else -> {
                var lo = minScale
                var hi = MAX_SCALE
                repeat(16) {
                    val mid = (lo + hi) * 0.5f
                    if (fits(mid)) lo = mid else hi = mid
                }
                lo
            }
        }

        val groupCenterX = (minCenterX + maxCenterX) / 2f
        val groupCenterY = (minCenterY + maxCenterY) / 2f
        var panX = -groupCenterX * scale
        var panY = -groupCenterY * scale

        // 최소 배율 제한이나 칩 하한 크기 때문에 선택 노드가 가장자리 밖으로 밀리면 실제 칩 크기 기준으로 보정한다.
        val selPoint = selectedId?.let { state.positions[it] }
        if (selPoint != null) {
            val sx = panX + selPoint.x * dpPx * scale
            val sy = panY + selPoint.y * dpPx * scale
            val renderedHalfW = (nodeWidthDp(scale) / 2f + BADGE_OVERHANG_DP) * dpPx
            val renderedHalfH = (nodeHeightDp(scale) / 2f + BADGE_OVERHANG_DP) * dpPx
            val limX = (viewWidthPx / 2f - renderedHalfW - marginX * 0.5f).coerceAtLeast(0f)
            val limY = (viewHeightPx / 2f - renderedHalfH - marginY * 0.5f).coerceAtLeast(0f)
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
            panX += dx
            panY += dy
        }
        return GlassesCamera(panX = panX, panY = panY, scale = scale)
    }
}
