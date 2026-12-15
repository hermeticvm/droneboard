// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.keyboard.emoji

import java.text.Normalizer
import java.util.Locale

/**
 * Droneboard: search document for one emoji: every searchable field, normalized (see [normalize]).
 *
 * The display form ([emoji], e.g. `❤️`) stays separate from the search fields; documents may
 * contain several entries with different display forms for the same base emoji, which the
 * engine deduplicates. [category] is searched like a keyword field.
 */
data class EmojiSearchDocument(
    val emoji: String,
    val names: List<String> = emptyList(),
    val aliases: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val keywords: List<String> = emptyList(),
    val category: String? = null,
) {
    internal class SearchField(val text: String, val words: List<String>)

    /** Searchable fields in preference order: names and aliases first, then tags, keywords and category. */
    internal val searchFields: List<SearchField> by lazy {
        (names + aliases + tags + keywords + listOfNotNull(category)).map { raw ->
            val text = EmojiSearchEngine.normalize(raw)
            SearchField(text, if (text.isEmpty()) emptyList() else text.split(' '))
        }
    }

    internal val baseEmoji: String by lazy { EmojiSearchEngine.baseEmoji(emoji) }
}

/**
 * Droneboard: pure emoji search engine: takes documents, returns emoji strings. Free of Android, Context
 * and dictionary APIs.
 *
 * Matching: every query token must match at least one field of a document; tokens may come
 * from different fields (names, aliases, tags, ...) and word order does not matter. Per
 * token, the best match wins, ranked:
 *
 * 1. exact full field (`heart` == "heart")
 * 2. exact token (word)
 * 3. token prefix (`roc` matches `rocket`; `laughing` matches `laugh`, but not a short code)
 * 4. word-start substring
 * 5. mid-word substring
 * 6. typo, edit distance <= 1, only when nothing better matched that token
 *
 * [recentEmojis] (display forms; compared as base emojis so skin-tone/variation variants
 * match the same entry) only tie-break equal results; it never adds non-matching emojis.
 *
 * Ties prefer earlier fields (names/aliases over tags/keywords) and shorter matching
 * fields. Results are deterministic, deduplicated by base emoji (ignoring variation
 * selectors and skin-tone modifiers), and limited (default 40).
 */
class EmojiSearchEngine(private val defaultLimit: Int = 40) {

    private class FieldMatch(val score: Double, val rank: Int, val fieldLength: Int, val fieldCount: Int, val isNameOrAlias: Boolean)

    private class ScoredResult(val emoji: String, val baseEmoji: String, val score: Double, val rank: Int, val otherFieldMatches: Int, val minLength: Int, val minFieldCount: Int, val isRecent: Boolean)

    fun search(documents: List<EmojiSearchDocument>, query: String, limit: Int = defaultLimit,
               recentEmojis: List<String> = emptyList()): List<String> {
        val normalizedQuery = normalize(query)
        if (normalizedQuery.isEmpty() || limit <= 0) return emptyList()
        val terms = normalizedQuery.split(' ')
        val recentBases = HashSet<String>(recentEmojis.size).apply { recentEmojis.forEach { add(baseEmoji(it)) } }
        val results = ArrayList<ScoredResult>(documents.size)
        for (document in documents) {
            var totalScore = 0.0
            var worstRank = 0
            var otherFieldMatches = 0
            var minLength = Int.MAX_VALUE
            var minFieldCount = Int.MAX_VALUE
            var matches = true
            for (term in terms) {
                val match = bestMatch(term, document) ?: run { matches = false; break }
                totalScore += match.score
                if (match.rank > worstRank) worstRank = match.rank
                if (!match.isNameOrAlias) otherFieldMatches++
                if (match.fieldLength < minLength) minLength = match.fieldLength
                if (match.fieldCount < minFieldCount) minFieldCount = match.fieldCount
            }
            if (matches) {
                val baseEmoji = document.baseEmoji
                results += ScoredResult(document.emoji, baseEmoji, totalScore, worstRank, otherFieldMatches, minLength,
                    minFieldCount, baseEmoji in recentBases)
            }
        }
        // stable sort: documents with equal keys keep input order; recency is the last
        // tie-breaker, so match quality (score, rank, field length/count) always wins first
        val seen = HashSet<String>()
        val output = ArrayList<String>(minOf(limit, results.size))
        for (r in results.sortedWith(
            compareByDescending<ScoredResult> { it.score }
                .thenBy { it.rank }
                .thenBy { it.otherFieldMatches }
                .thenBy { it.minLength }
                .thenBy { it.minFieldCount }
                .thenBy { !it.isRecent }
        )) {
            if (output.size >= limit) break
            if (seen.add(r.baseEmoji)) output += r.emoji
        }
        return output
    }

    companion object {
        // lower rank is better; typo (6) is below every non-typo match
        private const val RANK_EXACT_FIELD = 1
        private const val RANK_EXACT_TOKEN = 2
        private const val RANK_PREFIX = 3
        private const val RANK_WORD_START = 4
        private const val RANK_SUBSTRING = 5
        private const val RANK_TYPO = 6

        private const val SCORE_EXACT_FIELD = 10.0
        private const val SCORE_EXACT_TOKEN = 6.0
        private const val SCORE_PREFIX = 5.0
        private const val SCORE_WORD_START = 4.0
        private const val SCORE_SUBSTRING = 3.0
        private const val SCORE_TYPO = 1.0

        /** Typo matching only for tokens at least this long. */
        private const val MIN_TYPO_LENGTH = 4

        /** A dictionary word must be long enough to act as a stem of a longer query. */
        private const val MIN_STEM_LENGTH = 3

        private val SKIN_TONE_OR_VS = Regex("[🏻-🏿️]")

        /** Base emoji, ignoring variation selectors and skin-tone modifiers. */
        internal fun baseEmoji(emoji: String): String = SKIN_TONE_OR_VS.replace(emoji, "")

        /** lowercase, strip diacritics, `_`/`-`/`:`/whitespace become spaces, collapse and trim spaces. */
        internal fun normalize(text: String): String =
            COMBINING_MARKS.replace(Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD), "")
                .replace(SEPARATORS, " ").trim()

        private val SEPARATORS = Regex("[\\s_\\-:]+")

        private val COMBINING_MARKS = Regex("\\p{Mn}+")

        /**
         * Best match of [term] in the document: highest score; ties prefer earlier fields
         * (names/aliases first) and shorter matching fields. Null if the term matches nothing.
         */
        private fun bestMatch(term: String, document: EmojiSearchDocument): FieldMatch? {
            val fields = document.searchFields
            if (fields.isEmpty()) return null
            val nameAndAliasCount = document.names.size + document.aliases.size
            var best: FieldMatch? = null
            for (index in fields.indices) {
                val field = fields[index]
                val text = field.text
                if (text.isEmpty()) continue
                val isNameOrAlias = index < nameAndAliasCount
                val words = field.words
                val fieldCount = words.size
                var score = Double.NEGATIVE_INFINITY
                var rank = 0
                var length = 0
                if (text == term) {
                    score = SCORE_EXACT_FIELD
                    rank = RANK_EXACT_FIELD
                    length = text.length
                } else {
                    for (word in words) {
                        if (word == term) {
                            score = SCORE_EXACT_TOKEN
                            rank = RANK_EXACT_TOKEN
                            length = text.length
                            break
                        }
                        if (word.startsWith(term) || (word.length >= MIN_STEM_LENGTH && term.startsWith(word))) {
                            if (SCORE_PREFIX > score || (SCORE_PREFIX == score && word.length < length)) {
                                score = SCORE_PREFIX
                                rank = RANK_PREFIX
                                length = word.length
                            }
                        }
                    }
                    if (score == Double.NEGATIVE_INFINITY) {
                        // word-start and mid-word substring
                        for (word in words) {
                            val pos = word.indexOf(term)
                            if (pos < 0) continue
                            val candidateScore = if (pos == 0) SCORE_WORD_START else SCORE_SUBSTRING
                            val candidateRank = if (pos == 0) RANK_WORD_START else RANK_SUBSTRING
                            if (candidateScore > score || (candidateScore == score && word.length < length)) {
                                score = candidateScore
                                rank = candidateRank
                                length = word.length
                            }
                        }
                    }
                    if (score == Double.NEGATIVE_INFINITY && term.length >= MIN_TYPO_LENGTH) {
                        // typo, only when nothing better matched
                        for (word in words) {
                            if (word.length >= MIN_TYPO_LENGTH && oneEditApart(term, word)) {
                                score = SCORE_TYPO
                                rank = RANK_TYPO
                                length = word.length
                                break
                            }
                        }
                    }
                }
                if (score != Double.NEGATIVE_INFINITY) {
                    val current = best
                    if (current == null || score > current.score) {
                        best = FieldMatch(score, rank, length, fieldCount, isNameOrAlias)
                    }
                }
            }
            return best
        }

        /** Edit distance <= 1 (substitution, insertion, deletion). */
        internal fun oneEditApart(a: String, b: String): Boolean {
            if (a == b) return true
            val longer: String
            val shorter: String
            if (a.length >= b.length) { longer = a; shorter = b } else { longer = b; shorter = a }
            if (longer.length - shorter.length > 1) return false
            if (longer.length == shorter.length) {
                var mismatch = false
                for (i in longer.indices) {
                    if (longer[i] == shorter[i]) continue
                    if (mismatch) return false
                    mismatch = true
                }
                return true
            }
            var i = 0
            var j = 0
            var skipped = false
            while (i < longer.length) {
                if (j < shorter.length && longer[i] == shorter[j]) j++
                else if (skipped) return false
                else skipped = true
                i++
            }
            return j == shorter.length
        }
    }
}
