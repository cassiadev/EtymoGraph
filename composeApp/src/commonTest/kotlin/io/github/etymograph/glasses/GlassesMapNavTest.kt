package io.github.etymograph.glasses

import io.github.etymograph.data.SampleLexicon
import io.github.etymograph.explorer.ExplorerState
import io.github.etymograph.explorer.withExpanded
import io.github.etymograph.explorer.withNewRoot
import io.github.etymograph.explorer.withSelection
import io.github.etymograph.graph.GraphLayout
import kotlin.math.abs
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

    @Test
    fun computeCameraHandlesMissingFramingIdsWithoutNaN() {
        val state = ExplorerState().withNewRoot(SampleLexicon, "en:father")
        val camera = GlassesMapNav.computeCamera(
            state = state,
            framingIds = setOf("nonexistent:id"),
            selectedId = state.selectedId,
            viewMode = GlassesMapViewMode.FOCUS,
            viewWidthPx = 450f,
            viewHeightPx = 300f,
            dpPx = 1f,
        )
        assertTrue(camera.panX.isFinite() && camera.panY.isFinite() && camera.scale.isFinite())
    }

    @Test
    fun computeCameraKeepsSelectedChipInsideBoundsAndAvoidsAdjacentOverlap() {
        var large = ExplorerState().withNewRoot(SampleLexicon, "en:father")
        for (id in listOf("ang:faeder", "gem-pro:fader", "ine-pro:ph2ter", "la:pater", "la:paternalis")) {
            if (id in large.positions) {
                large = large.withExpanded(SampleLexicon, id)
            }
        }
        val selected = large.withSelection("la:pater")
        val overviewCam = GlassesMapNav.computeCamera(
            state = selected,
            framingIds = GlassesMapNav.framingTargetIds(SampleLexicon, selected, GlassesMapViewMode.OVERVIEW),
            selectedId = "la:pater",
            viewMode = GlassesMapViewMode.OVERVIEW,
            viewWidthPx = 450f,
            viewHeightPx = 280f,
            dpPx = 1f,
        )
        assertTrue(overviewCam.scale in GlassesMapNav.OVERVIEW_MIN_SCALE..GlassesMapNav.MAX_SCALE)

        // 조감도·포커스 최소 배율 모두에서 인접 노드 간격(MIN_DX * scale)이 칩 너비 + 배지 여백보다 커야 겹치지 않는다.
        val overviewSpacingDp = GraphLayout.MIN_DX * GlassesMapNav.OVERVIEW_MIN_SCALE
        assertTrue(GlassesMapNav.nodeWidthDp(GlassesMapNav.OVERVIEW_MIN_SCALE) + 5f < overviewSpacingDp)
        val focusSpacingDp = GraphLayout.MIN_DX * GlassesMapNav.FOCUS_MIN_SCALE
        assertEquals(90f, GlassesMapNav.nodeWidthDp(GlassesMapNav.FOCUS_MIN_SCALE))
        assertTrue(GlassesMapNav.nodeWidthDp(GlassesMapNav.FOCUS_MIN_SCALE) + 6f < focusSpacingDp)

        // 조감도 모드에서는 가장자리 단어 카드(배지 포함)까지 모두 화면 경계(450×280) 안에 들어와 잘리지 않아야 한다.
        val overviewHalfW = GlassesMapNav.nodeWidthDp(overviewCam.scale) / 2f + 5f
        val overviewHalfH = GlassesMapNav.nodeHeightDp(overviewCam.scale) / 2f + 5f
        for ((id, pos) in selected.positions) {
            val sx = overviewCam.panX + pos.x * overviewCam.scale
            val sy = overviewCam.panY + pos.y * overviewCam.scale
            assertTrue(abs(sx) + overviewHalfW <= 225f, "overview node $id clipped horizontally: sx=$sx halfW=$overviewHalfW")
            assertTrue(abs(sy) + overviewHalfH <= 140f, "overview node $id clipped vertically: sy=$sy halfH=$overviewHalfH")
        }

        // 포커스 모드에서 선택 노드 중심은 화면 경계 안쪽(칩 절반 너비 이상 여유)에 머물러야 한다.
        val focusCam = GlassesMapNav.computeCamera(
            state = selected,
            framingIds = GlassesMapNav.framingTargetIds(SampleLexicon, selected, GlassesMapViewMode.FOCUS),
            selectedId = "la:pater",
            viewMode = GlassesMapViewMode.FOCUS,
            viewWidthPx = 450f,
            viewHeightPx = 280f,
            dpPx = 1f,
        )
        val selPos = selected.positions.getValue("la:pater")
        val screenOffsetX = focusCam.panX + selPos.x * focusCam.scale
        val screenOffsetY = focusCam.panY + selPos.y * focusCam.scale
        assertTrue(abs(screenOffsetX) + GlassesMapNav.nodeWidthDp(focusCam.scale) / 2f <= 225f)
        assertTrue(abs(screenOffsetY) + GlassesMapNav.nodeHeightDp(focusCam.scale) / 2f <= 140f)
    }

    @Test
    fun computeCameraBinarySearchNeverOvershootsNarrowSpan() {
        // spanX = 312dp (두 노드 간격이 칩 기울기와 비슷한 경우)에서도 오버슈트 없이 availW 안에 정확히 들어맞아야 한다.
        val state = ExplorerState(
            positions = mapOf(
                "a" to io.github.etymograph.graph.Point(-156f, 0f),
                "b" to io.github.etymograph.graph.Point(156f, 0f),
            ),
            selectedId = "a",
        )
        val viewWidth = 386f // marginX = 8dp 양쪽 → availW = 370dp
        val cam = GlassesMapNav.computeCamera(
            state = state,
            framingIds = setOf("a", "b"),
            selectedId = "a",
            viewMode = GlassesMapViewMode.OVERVIEW,
            viewWidthPx = viewWidth,
            viewHeightPx = 280f,
            dpPx = 1f,
        )
        val renderedSpan = 312f * cam.scale + GlassesMapNav.nodeWidthDp(cam.scale) + 10f
        assertTrue(renderedSpan <= 370f + 0.01f, "expected <= 370, got $renderedSpan (scale=${cam.scale})")
        assertTrue(renderedSpan >= 369f, "expected near-tight fit, got $renderedSpan (scale=${cam.scale})")
    }
}
