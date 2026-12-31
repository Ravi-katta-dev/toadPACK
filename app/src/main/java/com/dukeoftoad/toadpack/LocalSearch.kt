package com.dukeoftoad.toadpack

import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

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
    setOf("bleeding", "bleed", "hemorrhage", "blood"),
    setOf("burn", "burns", "scald", "scalds"),
    setOf("choke", "choking", "airway", "heimlich"),
    setOf("cpr", "resuscitation", "aed", "chest"),
    setOf("fracture", "fractures", "broken", "sprain", "strain", "splint"),
    setOf("hypothermia", "cold", "freezing", "shivering"),
    setOf("frostbite", "frostbitten", "frozen"),
    setOf("heatstroke", "heat", "overheating", "exhaustion", "sunstroke"),
    setOf("shock", "clammy", "faint", "fainting"),
    setOf("water", "boil", "purify", "sanitize", "dehydrate", "drink"),
    setOf("fire", "flame", "smoke", "extinguisher"),
    setOf("shelter", "tent", "carbon", "monoxide"),
    setOf("flood", "flooding", "floodwater", "drowning"),
    setOf("earthquake", "quake", "aftershock", "shaking"),
    setOf("electric", "electrical", "electrocution", "shock", "power"),
    setOf("tourniquet", "arterial", "wound")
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

internal fun stemSearchToken(token: String): String {
    if (token.length <= 4) return token
    return when {
        token.endsWith("ing") && token.length >= 6 -> token.removeSuffix("ing")
        token.endsWith("tion") && token.length >= 7 -> token.removeSuffix("tion")
        token.endsWith("ies") && token.length >= 5 -> token.removeSuffix("ies") + "y"
        token.endsWith("ed") && token.length >= 5 -> token.removeSuffix("ed")
        token.endsWith("es") && token.length >= 5 -> token.removeSuffix("es")
        token.endsWith("s") && token.length >= 4 && !token.endsWith("ss") -> token.removeSuffix("s")
        else -> token
    }
}

private fun isWithinEditDistanceOne(a: String, b: String): Boolean {
    if (a == b) return true
    if (abs(a.length - b.length) > 1) return false
    var i = 0
    var j = 0
    var edits = 0
    while (i < a.length && j < b.length) {
        if (a[i] == b[j]) {
            i++; j++
        } else {
            if (++edits > 1) return false
            when {
                a.length > b.length -> i++
                b.length > a.length -> j++
                else -> { i++; j++ }
            }
        }
    }
    if (i < a.length || j < b.length) edits++
    return edits <= 1
}

private fun termMatchesWord(queryTerm: String, docWord: String): Int {
    if (docWord == queryTerm) return 3 // exact match
    val qs = stemSearchToken(queryTerm)
    val ds = stemSearchToken(docWord)
    if (qs.length >= 3 && (ds == qs || docWord.startsWith(queryTerm))) return 2 // stem / prefix match
    if (queryTerm.length >= 5 && docWord.length >= 5 && isWithinEditDistanceOne(queryTerm, docWord)) return 1 // typo tolerance
    return 0
}

private fun bestConceptMatchScore(words: List<String>, concept: Set<String>): Pair<Int, String?> {
    var bestScore = 0
    var bestWord: String? = null
    for (term in concept) {
        for (word in words) {
            val s = termMatchesWord(term, word)
            if (s > bestScore) {
                bestScore = s
                bestWord = word
                if (bestScore == 3) return bestScore to bestWord
            }
        }
    }
    return bestScore to bestWord
}

internal fun searchQueryConcepts(query: String): List<Set<String>> =
    normalizeSearchText(query).split(' ')
        .filter { it.isNotBlank() && it !in searchStopWords }
        .distinct()
        .map { term ->
            val group = emergencySynonymGroups.filter { term in it || stemSearchToken(term) in it }
            if (group.isEmpty()) setOf(term) else group.flatten().toSet()
        }

internal fun matchingQueryConceptCount(text: String, concepts: List<Set<String>>): Int {
    val words = normalizeSearchText(text).split(' ').filter(String::isNotBlank)
    return concepts.count { concept -> bestConceptMatchScore(words, concept).first > 0 }
}

private fun collectMatchedSurfaceTerms(text: String, concepts: List<Set<String>>): Set<String> {
    val words = normalizeSearchText(text).split(' ').filter(String::isNotBlank)
    return buildSet {
        concepts.forEach { concept ->
            addAll(concept)
            words.forEach { word ->
                if (concept.any { termMatchesWord(it, word) > 0 }) add(word)
            }
        }
    }
}

internal fun searchGuides(
    guides: List<Guide>,
    query: String,
    scope: GuideSearchScope = GuideSearchScope.ALL,
    category: String? = null
): List<GuideSearchHit> {
    val normalizedQuery = normalizeSearchText(query)
    val concepts = searchQueryConcepts(query)
    val activeCategory = category?.takeIf { it.isNotBlank() && !it.equals("All", ignoreCase = true) }

    val filteredIndices = guides.indices.filter { idx ->
        activeCategory == null || guides[idx].category.equals(activeCategory, ignoreCase = true)
    }

    if (normalizedQuery.isEmpty()) {
        return filteredIndices.map { GuideSearchHit(it, 0, null, GuideSearchScope.ALL, "", emptySet()) }
    }
    if (concepts.isEmpty()) return emptyList()

    return filteredIndices.mapNotNull { index ->
        val guide = guides[index]
        val title = normalizeSearchText(guide.title)
        val titleWords = title.split(' ').filter(String::isNotBlank)
        val steps = guide.steps.map(::normalizeSearchText)
        val stepWordsList = steps.map { it.split(' ').filter(String::isNotBlank) }
        val source = normalizeSearchText(guide.source)
        val sourceWords = source.split(' ').filter(String::isNotBlank)

        val titleScore = concepts.sumOf { bestConceptMatchScore(titleWords, it).first }
        val stepScore = concepts.sumOf { concept -> stepWordsList.maxOfOrNull { bestConceptMatchScore(it, concept).first } ?: 0 }
        val sourceScore = concepts.sumOf { bestConceptMatchScore(sourceWords, it).first }

        val matchedEveryTerm = concepts.all { concept ->
            when (scope) {
                GuideSearchScope.ALL ->
                    bestConceptMatchScore(titleWords, concept).first > 0 ||
                        stepWordsList.any { bestConceptMatchScore(it, concept).first > 0 } ||
                        bestConceptMatchScore(sourceWords, concept).first > 0
                GuideSearchScope.TITLE -> bestConceptMatchScore(titleWords, concept).first > 0
                GuideSearchScope.STEPS -> stepWordsList.any { bestConceptMatchScore(it, concept).first > 0 }
                GuideSearchScope.SOURCE -> bestConceptMatchScore(sourceWords, concept).first > 0
            }
        }
        if (!matchedEveryTerm) return@mapNotNull null

        val matchingStepIndex = if (scope == GuideSearchScope.ALL || scope == GuideSearchScope.STEPS) {
            stepWordsList.indices
                .map { stepIdx -> stepIdx to concepts.sumOf { bestConceptMatchScore(stepWordsList[stepIdx], it).first } }
                .filter { it.second > 0 }
                .maxByOrNull { it.second }
                ?.first
        } else null

        val matchedField = when {
            matchingStepIndex != null -> GuideSearchScope.STEPS
            scope == GuideSearchScope.TITLE -> GuideSearchScope.TITLE
            scope == GuideSearchScope.SOURCE -> GuideSearchScope.SOURCE
            sourceScore > 0 -> GuideSearchScope.SOURCE
            else -> GuideSearchScope.TITLE
        }
        val snippet = when (matchedField) {
            GuideSearchScope.STEPS -> guide.steps[matchingStepIndex!!]
            GuideSearchScope.SOURCE -> guide.source
            else -> guide.title
        }
        val score = titleScore * 20 + stepScore * 12 + sourceScore * 6 +
            if (normalizedQuery.isNotEmpty() && title.contains(normalizedQuery)) 1000 else 0
        val highlightTerms = collectMatchedSurfaceTerms("${guide.title} $snippet", concepts)

        GuideSearchHit(index, score, matchingStepIndex, matchedField, snippet, highlightTerms)
    }.sortedWith(compareByDescending<GuideSearchHit> { it.score }.thenBy { it.guideIndex })
}
