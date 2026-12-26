package com.dukeoftoad.toadpack

import java.text.Normalizer
import java.util.Locale

internal enum class GuideSearchScope {
    ALL,
    TITLE,
    STEPS,
    SOURCE
}

internal data class GuideSearchHit(
    val guideIndex: Int,
    val score: Int,
    val matchingStepIndex: Int?,
    val matchedField: GuideSearchScope,
    val snippet: String,
    val highlightTerms: Set<String>
)

private val emergencySynonymGroups = listOf(
    setOf("bleeding", "hemorrhage"),
    setOf("burn", "burns", "scald", "scalds"),
    setOf("choke", "choking"),
    setOf("cpr", "resuscitation")
)
private val searchStopWords = setOf(
    "a", "an", "and", "are", "can", "could", "do", "does", "for", "from", "how", "i", "in",
    "is", "it", "me", "my", "of", "on", "or", "please", "should", "the", "to", "was", "what",
    "when", "where", "which", "who", "why", "with", "would", "stop"
)

internal fun normalizeSearchText(text: String): String = Normalizer
    .normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
    .replace(Regex("\\p{M}+"), "")
    .split(Regex("[^\\p{L}\\p{N}]+"))
    .filter(String::isNotBlank)
    .joinToString(" ")

internal fun searchQueryConcepts(query: String): List<Set<String>> =
    normalizeSearchText(query).split(' ').filter { it.isNotBlank() && it !in searchStopWords }.distinct().map { term ->
        emergencySynonymGroups.firstOrNull { term in it } ?: setOf(term)
    }

internal fun matchingQueryConceptCount(text: String, concepts: List<Set<String>>): Int {
    val words = normalizeSearchText(text).split(' ').toSet()
    return concepts.count { concept -> concept.any { it in words } }
}

internal fun searchGuides(
    guides: List<Guide>,
    query: String,
    scope: GuideSearchScope = GuideSearchScope.ALL
): List<GuideSearchHit> {
    val normalizedQuery = normalizeSearchText(query)
    val concepts = searchQueryConcepts(query)
    if (normalizedQuery.isEmpty()) {
        return guides.indices.map { GuideSearchHit(it, 0, null, GuideSearchScope.ALL, "", emptySet()) }
    }
    if (concepts.isEmpty()) return emptyList()

    return guides.mapIndexedNotNull { index, guide ->
        val title = normalizeSearchText(guide.title)
        val steps = guide.steps.map(::normalizeSearchText)
        val source = normalizeSearchText(guide.source)
        val titleHits = matchingQueryConceptCount(title, concepts)
        val stepHits = concepts.count { concept -> steps.any { matchingQueryConceptCount(it, listOf(concept)) > 0 } }
        val sourceHits = matchingQueryConceptCount(source, concepts)

        val matchedEveryTerm = concepts.all { concept ->
            when (scope) {
                GuideSearchScope.ALL -> matchingQueryConceptCount(title, listOf(concept)) > 0 ||
                    steps.any { matchingQueryConceptCount(it, listOf(concept)) > 0 } ||
                    matchingQueryConceptCount(source, listOf(concept)) > 0
                GuideSearchScope.TITLE -> matchingQueryConceptCount(title, listOf(concept)) > 0
                GuideSearchScope.STEPS -> steps.any { matchingQueryConceptCount(it, listOf(concept)) > 0 }
                GuideSearchScope.SOURCE -> matchingQueryConceptCount(source, listOf(concept)) > 0
            }
        }
        if (!matchedEveryTerm) return@mapIndexedNotNull null

        val matchingStepIndex = if (scope == GuideSearchScope.ALL || scope == GuideSearchScope.STEPS) {
            steps.indices
                .filter { stepIndex -> matchingQueryConceptCount(steps[stepIndex], concepts) > 0 }
                .maxByOrNull { stepIndex -> matchingQueryConceptCount(steps[stepIndex], concepts) }
        } else null
        val matchedField = when {
            matchingStepIndex != null -> GuideSearchScope.STEPS
            scope == GuideSearchScope.TITLE -> GuideSearchScope.TITLE
            scope == GuideSearchScope.SOURCE -> GuideSearchScope.SOURCE
            sourceHits > 0 -> GuideSearchScope.SOURCE
            else -> GuideSearchScope.TITLE
        }
        val snippet = when (matchedField) {
            GuideSearchScope.STEPS -> guide.steps[matchingStepIndex!!]
            GuideSearchScope.SOURCE -> guide.source
            else -> guide.title
        }
        val score = titleHits * 30 + stepHits * 20 + sourceHits * 10 +
            if (normalizedQuery.isNotEmpty() && title.contains(normalizedQuery)) 1000 else 0
        val highlightTerms = concepts.flatten().toSet()

        GuideSearchHit(index, score, matchingStepIndex, matchedField, snippet, highlightTerms)
    }.sortedWith(compareByDescending<GuideSearchHit> { it.score }.thenBy { it.guideIndex })
}