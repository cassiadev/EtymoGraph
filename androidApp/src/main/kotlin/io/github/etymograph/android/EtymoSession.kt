package io.github.etymograph.android

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import io.github.etymograph.data.SampleLexicon
import io.github.etymograph.explorer.ExplorerState
import io.github.etymograph.explorer.withExpanded
import io.github.etymograph.explorer.withNewRoot
import io.github.etymograph.explorer.withPreviousMap
import io.github.etymograph.explorer.withRevealed
import io.github.etymograph.explorer.withSelection
import io.github.etymograph.glasses.GlassesDeck
import io.github.etymograph.glasses.GlassesMapViewMode

/**
 * 같은 프로세스 안에서 동작하는 스마트폰([MainActivity])과 안경([ProjectedEtymoActivity])이
 * 현재 펼쳐 둔 어원 지도와 학습 완료 목록을 실시간으로 공유한다.
 */
internal object EtymoSession {
    private const val PREFS_NAME = "etymograph_prefs"
    private const val KEY_LEARNED = "learned"

    private var loaded = false

    var explorer by mutableStateOf(ExplorerState())
        private set

    var learned by mutableStateOf<Set<String>>(emptySet())
        private set

    var mapViewMode by mutableStateOf(GlassesMapViewMode.FOCUS)
        private set

    fun toggleMapViewMode() {
        mapViewMode = when (mapViewMode) {
            GlassesMapViewMode.FOCUS -> GlassesMapViewMode.OVERVIEW
            GlassesMapViewMode.OVERVIEW -> GlassesMapViewMode.FOCUS
        }
    }

    fun ensureLoaded(context: Context) {
        if (loaded) return
        loaded = true
        val raw = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_LEARNED, null)
        learned = raw?.split(',')?.filter { it.isNotBlank() }?.toSet().orEmpty()
    }

    fun updateExplorer(next: ExplorerState) {
        explorer = next
    }

    fun ensureMapStarted() {
        if (explorer.positions.isNotEmpty()) return
        val starter = GlassesDeck.reviewCandidates(SampleLexicon, learned).firstOrNull()?.id ?: return
        explorer = explorer.withNewRoot(SampleLexicon, starter)
    }

    fun selectWord(id: String) {
        explorer = explorer.withSelection(id)
    }

    fun expandWord(id: String) {
        explorer = explorer.withExpanded(SampleLexicon, id).withSelection(id)
    }

    fun openWord(id: String) {
        explorer = explorer.withNewRoot(SampleLexicon, id)
    }

    fun previousMap() {
        explorer = explorer.withPreviousMap()
    }

    /**
     * 이미 펼쳐 둔 지도에 있는 단어면 선택만 옮기고, 연결된 이웃이면 펼친 뒤 선택하며,
     * 현재 지도와 연결되지 않은 단어면 새 출발점으로 연다.
     */
    fun selectOrOpenWord(id: String) {
        explorer = when {
            id in explorer.positions -> explorer.withSelection(id)
            else -> {
                val revealed = explorer.withRevealed(SampleLexicon, id)
                if (revealed.selectedId == id) revealed else explorer.withNewRoot(SampleLexicon, id)
            }
        }
    }

    fun updateLearned(context: Context, next: Set<String>) {
        learned = next
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit {
                putString(KEY_LEARNED, next.joinToString(","))
            }
    }

    fun toggleLearned(context: Context, id: String) {
        val next = if (id in learned) learned - id else learned + id
        updateLearned(context, next)
    }
}
