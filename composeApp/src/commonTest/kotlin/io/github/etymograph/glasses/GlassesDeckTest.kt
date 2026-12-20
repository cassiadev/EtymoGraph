package io.github.etymograph.glasses

import io.github.etymograph.data.SampleLexicon
import io.github.etymograph.model.RelationType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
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
}
