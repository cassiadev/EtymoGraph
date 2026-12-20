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

/**
 * Display Glasses 투명 어원 지도에서 터치패드 앞/뒤 스와이프로 노드를 이동하고
 * 작은 화면(450×394)에 맞춰 보여 줄 대상 노드를 고르는 순수 Kotlin 로직.
 */
object GlassesMapNav {
    /** 포커스 모드에서 전체 지도를 한 화면에 담는 최대 노드 수. 이를 넘으면 선택 노드 주변으로 좁힌다. */
    const val FULL_MAP_MAX_NODES = 7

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
}
