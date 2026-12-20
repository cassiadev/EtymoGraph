package io.github.etymograph.glasses

import io.github.etymograph.model.Language
import io.github.etymograph.model.Lexicon
import io.github.etymograph.model.RelationEdge
import io.github.etymograph.model.RelationType
import io.github.etymograph.model.WordNode

/**
 * Display Glasses의 세로 카드 스택(VerticalStack)에 한 장씩 보여 줄 어원 HUD 카드.
 * Compose/Android에 의존하지 않는 순수 Kotlin 모델로, 단위 테스트로 카드 구성과 순서를 검증한다.
 */
sealed interface GlassesCard {
    val key: String
    val chipLabel: String

    /** 현재 선택한 단어의 핵심 요약 카드(표제어 · 언어 · 품사 · 뜻 · 학습 토글). */
    data class Headword(
        val word: WordNode,
        val isLearned: Boolean,
        val ancestrySteps: Int,
        val relatedCount: Int,
    ) : GlassesCard {
        override val key: String get() = "headword:${word.id}"
        override val chipLabel: String get() = if (isLearned) "표제어 · 학습 완료" else "표제어"
    }

    /** [Lexicon.ancestryOf]를 따라 조상으로 한 단계씩 거슬러 올라가는 계보 카드. */
    data class AncestryStep(
        val stepIndex: Int,
        val totalSteps: Int,
        val child: WordNode,
        val ancestor: WordNode,
        val edge: RelationEdge,
    ) : GlassesCard {
        override val key: String get() = "ancestry:${child.id}->${ancestor.id}"
        override val chipLabel: String get() = "어원 계보 $stepIndex/$totalSteps"
    }

    /** 계보 사슬에 직접 속하지 않는 동계어 · 차용 · 파생 · 유사 철자 연결 카드. */
    data class RelatedWord(
        val index: Int,
        val total: Int,
        val other: WordNode,
        val edge: RelationEdge,
    ) : GlassesCard {
        /** 선택 단어 관점에서 본 관계 역할 라벨(방향 있는 관계는 조상/후대·출처/차용어 구분). */
        val roleLabelKo: String
            get() {
                val otherIsSource = edge.toId == other.id
                return when (edge.type) {
                    RelationType.INHERITED_FROM -> if (otherIsSource) "계승 · 조상" else "계승 · 후대"
                    RelationType.BORROWED_FROM -> if (otherIsSource) "차용 · 출처" else "차용 · 받아들인 말"
                    RelationType.DERIVED_FROM -> if (otherIsSource) "파생 · 바탕" else "파생 · 파생어"
                    else -> edge.type.labelKo
                }
            }

        override val key: String get() = "related:${edge.type.name}:${other.id}"
        override val chipLabel: String get() = "$roleLabelKo $index/$total"
    }

    /** 폰을 꺼내지 않고 안경에서 다음 미학습(또는 표본) 단어로 이어서 복습하는 카드. */
    data class NextReview(
        val word: WordNode,
        val unlearnedCount: Int,
    ) : GlassesCard {
        override val key: String get() = "next:${word.id}"
        override val chipLabel: String get() = if (unlearnedCount > 0) "다음 미학습 단어" else "다음 단어"
    }
}

/**
 * 선택한 단어([selectedId])에 대한 안경 HUD 카드 덱을 만든다.
 * [selectedId]가 없으면 첫 복습 후보 단어를 기준으로 시작해 빈 화면을 피한다.
 */
object GlassesDeck {
    private fun reviewPool(lexicon: Lexicon): List<WordNode> {
        val modernEnglish = lexicon.words.filter { it.language == Language.ENGLISH }
        return modernEnglish.ifEmpty { lexicon.words }
    }

    fun reviewCandidates(lexicon: Lexicon, learned: Set<String>): List<WordNode> {
        val (unlearned, done) = reviewPool(lexicon).partition { it.id !in learned }
        return unlearned + done
    }

    fun nextReviewWord(lexicon: Lexicon, currentId: String?, learned: Set<String>): WordNode? {
        val pool = reviewPool(lexicon)
        if (pool.isEmpty()) return null
        val currentIndex = pool.indexOfFirst { it.id == currentId }
        val orderedOthers = if (currentIndex >= 0) {
            if (pool.size == 1) return null
            (1 until pool.size).map { offset -> pool[(currentIndex + offset) % pool.size] }
        } else {
            pool
        }
        return orderedOthers.firstOrNull { it.id !in learned } ?: orderedOthers.first()
    }

    fun build(lexicon: Lexicon, selectedId: String?, learned: Set<String>): List<GlassesCard> {
        val targetId = selectedId ?: reviewCandidates(lexicon, learned).firstOrNull()?.id ?: return emptyList()
        val word = lexicon.word(targetId)
        val ancestry = lexicon.ancestryOf(targetId)
        val ancestryNodeIds = buildSet {
            add(targetId)
            ancestry.forEach { add(it.toId) }
        }

        // 동계어(COGNATE_OF)를 먼저 보여 주고, 나머지 연결 단어는 관계 우선순위로 정렬한 뒤 대상별로 하나씩 남긴다.
        val relatedEdges = lexicon.relationsOf(targetId)
            .filter { it.otherEnd(targetId) !in ancestryNodeIds }
            .sortedBy { relationPriority(it.type) }
            .distinctBy { it.otherEnd(targetId) }

        val cards = mutableListOf<GlassesCard>()
        cards += GlassesCard.Headword(
            word = word,
            isLearned = targetId in learned,
            ancestrySteps = ancestry.size,
            relatedCount = relatedEdges.size,
        )

        ancestry.forEachIndexed { index, edge ->
            cards += GlassesCard.AncestryStep(
                stepIndex = index + 1,
                totalSteps = ancestry.size,
                child = lexicon.word(edge.fromId),
                ancestor = lexicon.word(edge.toId),
                edge = edge,
            )
        }

        relatedEdges.forEachIndexed { index, edge ->
            cards += GlassesCard.RelatedWord(
                index = index + 1,
                total = relatedEdges.size,
                other = lexicon.word(edge.otherEnd(targetId)),
                edge = edge,
            )
        }

        val unlearnedCount = reviewCandidates(lexicon, learned).count { it.id !in learned && it.id != targetId }
        nextReviewWord(lexicon, targetId, learned)?.let { next ->
            cards += GlassesCard.NextReview(word = next, unlearnedCount = unlearnedCount)
        }
        return cards
    }

    private fun relationPriority(type: RelationType): Int = when (type) {
        RelationType.COGNATE_OF -> 0
        RelationType.INHERITED_FROM -> 1
        RelationType.BORROWED_FROM -> 2
        RelationType.DERIVED_FROM -> 3
        RelationType.SIMILAR_FORM -> 4
        RelationType.TRANSLATION_EQUIVALENT -> 5
    }
}
