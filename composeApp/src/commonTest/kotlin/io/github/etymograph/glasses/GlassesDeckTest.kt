package io.github.etymograph.glasses

import io.github.etymograph.data.SampleLexicon
import io.github.etymograph.model.Language
import io.github.etymograph.model.Lexicon
import io.github.etymograph.model.RelationType
import io.github.etymograph.model.WordNode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GlassesDeckTest {
    @Test
    fun fatherDeckContainsHeadwordAncestryCognatesAndNextReview() {
        val cards = GlassesDeck.build(SampleLexicon, "en:father", learned = emptySet())

        val headword = assertIs<GlassesCard.Headword>(cards.first())
        assertEquals("en:father", headword.word.id)
        assertEquals(false, headword.isLearned)
        assertTrue(headword.ancestrySteps >= 3)

        val ancestrySteps = cards.filterIsInstance<GlassesCard.AncestryStep>()
        assertEquals(headword.ancestrySteps, ancestrySteps.size)
        assertEquals("ang:faeder", ancestrySteps.first().ancestor.id)
        assertEquals("ine-pro:ph2ter", ancestrySteps.last().ancestor.id)

        val related = cards.filterIsInstance<GlassesCard.RelatedWord>()
        assertTrue(related.isNotEmpty())
        assertEquals(RelationType.COGNATE_OF, related.first().edge.type)

        val next = assertIs<GlassesCard.NextReview>(cards.last())
        assertNotEquals("en:father", next.word.id)
    }

    @Test
    fun learnedStatusReflectedInHeadwordAndSkippedForNextReview() {
        val firstReview = GlassesDeck.reviewCandidates(SampleLexicon, emptySet()).first()
        val cards = GlassesDeck.build(SampleLexicon, firstReview.id, learned = setOf(firstReview.id))

        val headword = assertIs<GlassesCard.Headword>(cards.first())
        assertEquals(true, headword.isLearned)

        val next = assertIs<GlassesCard.NextReview>(cards.last())
        assertNotEquals(firstReview.id, next.word.id)
    }

    @Test
    fun nullSelectionFallsBackToFirstUnlearnedModernEnglishWord() {
        val cards = GlassesDeck.build(SampleLexicon, selectedId = null, learned = setOf("en:father"))

        val headword = assertIs<GlassesCard.Headword>(cards.first())
        assertNotEquals("en:father", headword.word.id)
        assertEquals("en", headword.word.language.code)
    }

    @Test
    fun cardKeysAreUniqueForVerticalStack() {
        val cards = GlassesDeck.build(SampleLexicon, "en:court", learned = emptySet())
        assertEquals(cards.size, cards.map { it.key }.distinct().size)
    }

    @Test
    fun nextReviewWordAdvancesAcrossUnlearnedWordsWithoutPingPong() {
        val visited = mutableListOf<String>()
        var current = GlassesDeck.reviewCandidates(SampleLexicon, emptySet()).first().id
        visited += current
        repeat(4) {
            val next = GlassesDeck.nextReviewWord(SampleLexicon, current, learned = emptySet())
            assertTrue(next != null)
            visited += next.id
            current = next.id
        }
        assertEquals(visited.size, visited.distinct().size)
    }

    @Test
    fun nextReviewWordReturnsNullForSingleWordLexicon() {
        val onlyWord = WordNode(
            id = "en:solo",
            language = Language.ENGLISH,
            word = "solo",
            partOfSpeech = "명사",
            meaningKo = "단독",
            etymologyNote = "테스트",
            sourceUrls = listOf("https://example.com"),
        )
        val lexicon = Lexicon(listOf(onlyWord), emptyList())
        assertNull(GlassesDeck.nextReviewWord(lexicon, "en:solo", emptySet()))
    }

    @Test
    fun relatedWordRoleLabelDistinguishesDirectionForAncestorsAndDescendants() {
        val cards = GlassesDeck.build(SampleLexicon, "la:pater", learned = emptySet())
        val related = cards.filterIsInstance<GlassesCard.RelatedWord>()
        val french = related.first { it.other.id == "fr:pere" }
        assertEquals("계승 · 후대", french.roleLabelKo)
    }
}
