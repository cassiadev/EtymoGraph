package io.github.etymograph.glasses

import io.github.etymograph.data.SampleLexicon
import io.github.etymograph.explorer.ExplorerState
import io.github.etymograph.explorer.withExpanded
import io.github.etymograph.explorer.withNewRoot
import io.github.etymograph.explorer.withSelection
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GlassesMapNavTest {
    @Test
    fun orderedNodeIdsClimbsBottomToTopAndLeftToRightWithoutZigzag() {
        val state = ExplorerState()
            .withNewRoot(SampleLexicon, "en:father")
            .withExpanded(SampleLexicon, "ang:faeder")
        val ordered = GlassesMapNav.orderedNodeIds(state)

        // 같은 현대어 층에서는 왼쪽(Vater) → 오른쪽(father) 순이고, 이어서 고대어(fæder) → 조어(*fadēr)로 올라간다.
        assertEquals("de:vater", ordered[0])
        assertEquals("en:father", ordered[1])
        assertTrue(ordered.indexOf("en:father") < ordered.indexOf("ang:faeder"))
        assertTrue(ordered.indexOf("ang:faeder") < ordered.indexOf("gem-pro:fader"))

        // father에서 ← 는 왼쪽 Vater, → 는 위층 fæder로 이동한다.
        val father = GlassesMapFocus.Word("en:father")
        assertEquals(GlassesMapFocus.Word("de:vater"), GlassesMapNav.stepFocus(state, father, delta = -1))
        assertEquals(GlassesMapFocus.Word("ang:faeder"), GlassesMapNav.stepFocus(state, father, delta = +1))
    }

    @Test
    fun scienceMapForwardStepsThroughScientiaBeforeModeToggle() {
        val state = ExplorerState().withNewRoot(SampleLexicon, "en:science")
        val start = GlassesMapFocus.Word("en:science")

        // science에서 → 한 번은 scientia, 한 번 더 → 누르면 상단 모드 전환 칩으로 이동한다.
        val firstStep = GlassesMapNav.stepFocus(state, start, delta = +1)
        assertEquals(GlassesMapFocus.Word("la:scientia"), firstStep)
        val secondStep = GlassesMapNav.stepFocus(state, firstStep, delta = +1)
        assertEquals(GlassesMapFocus.ModeToggle, secondStep)
    }

    @Test
    fun stepFocusWrapsAroundAcrossWordsAndModeToggle() {
        val state = ExplorerState().withNewRoot(SampleLexicon, "en:father")
        val ordered = GlassesMapNav.orderedNodeIds(state)
        val firstWord = GlassesMapFocus.Word(ordered.first())
        val lastWord = GlassesMapFocus.Word(ordered.last())

        // 첫 단어에서 뒤로(←) 한 번, 마지막 단어에서 앞으로(→) 한 번이면 모드 전환 칩에 닿는다.
        assertEquals(GlassesMapFocus.ModeToggle, GlassesMapNav.stepFocus(state, firstWord, delta = -1))
        assertEquals(GlassesMapFocus.ModeToggle, GlassesMapNav.stepFocus(state, lastWord, delta = +1))
        assertEquals(firstWord, GlassesMapNav.stepFocus(state, GlassesMapFocus.ModeToggle, delta = +1))
        assertEquals(lastWord, GlassesMapNav.stepFocus(state, GlassesMapFocus.ModeToggle, delta = -1))
    }

    @Test
    fun framingTargetIdsKeepsAllNodesForSmallMapsAndNarrowsForLargeMaps() {
        val small = ExplorerState().withNewRoot(SampleLexicon, "en:father")
        assertEquals(small.positions.keys, GlassesMapNav.framingTargetIds(SampleLexicon, small))

        // father 지도를 여러 단계 펼쳐 8개 이상으로 늘리면 선택 단어와 직접 이웃 중심으로 좁힌다.
        var large = small
        for (id in listOf("ang:faeder", "gem-pro:fader", "ine-pro:ph2ter", "la:pater", "la:paternalis")) {
            if (id in large.positions) {
                large = large.withExpanded(SampleLexicon, id)
            }
        }
        assertTrue(large.positions.size > GlassesMapNav.FULL_MAP_MAX_NODES)
        val selected = large.withSelection("la:pater")
        val framed = GlassesMapNav.framingTargetIds(SampleLexicon, selected, GlassesMapViewMode.FOCUS)
        assertTrue("la:pater" in framed)
        assertTrue("ine-pro:ph2ter" in framed)
        assertTrue(framed.size < large.positions.size)

        // 조감도 모드에서는 노드가 많아도 펼쳐진 전체 노드를 모두 포함한다.
        val overview = GlassesMapNav.framingTargetIds(SampleLexicon, selected, GlassesMapViewMode.OVERVIEW)
        assertEquals(large.positions.keys, overview)
    }
}
