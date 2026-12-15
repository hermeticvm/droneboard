// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.emoji

import helium314.keyboard.keyboard.emoji.EmojiSearchDocument
import helium314.keyboard.keyboard.emoji.EmojiSearchEngine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Tests for the pure emoji search engine. All fixtures are inline; no device, no network.
 */
class EmojiSearchEngineTest {

    private val engine = EmojiSearchEngine()

    private val heart = EmojiSearchDocument(
        emoji = "❤️",
        names = listOf("red heart"),
        tags = listOf("love"),
        keywords = listOf("heart"),
    )
    private val redCircle = EmojiSearchDocument(
        emoji = "🔴",
        names = listOf("red circle"),
        keywords = listOf("red"),
    )
    private val smilingFace = EmojiSearchDocument(
        emoji = "😊",
        names = listOf("smiling face"),
        aliases = listOf("blush"),
        tags = listOf("happy"),
        keywords = listOf("smile"),
    )
    private val rocket = EmojiSearchDocument(
        emoji = "🚀",
        names = listOf("rocket"),
        keywords = listOf("launch"),
        tags = listOf("ship"),
    )
    private val smile = EmojiSearchDocument(
        emoji = "😀",
        names = listOf("grinning face"),
        keywords = listOf("smile"),
    )
    private val documents = listOf(heart, redCircle, smilingFace, rocket, smile)

    @Test fun exactRanksAbovePrefixRanksAboveSubstring() {
        // "heart" is an exact token in ❤️'s keywords, "hearty" a prefix match, "unhearts" a mid-word substring
        val docs = listOf(
            EmojiSearchDocument(emoji = "💔", keywords = listOf("unhearts")),
            EmojiSearchDocument(emoji = "💗", keywords = listOf("hearty")),
            heart,
        )
        val result = engine.search(docs, "heart")
        assertEquals("❤️", result[0])
        assertEquals("💗", result[1])
        assertEquals("💔", result[2])
    }

    @Test fun exactNameOrAliasBeatsAnExactKeyword() {
        val astronaut = EmojiSearchDocument(emoji = "🧑‍🚀", names = listOf("astronaut"), keywords = listOf("rocket"))
        assertEquals(listOf("🚀", "🧑‍🚀"), engine.search(listOf(astronaut, rocket), "rocket"))
    }

    @Test fun tokensFromDifferentFieldsAreCombined() {
        // "red" is an alias, "heart" a name: both must match the same emoji across fields.
        val crossFieldHeart = EmojiSearchDocument(
            emoji = "❤️",
            names = listOf("heart"),
            aliases = listOf("red"),
            tags = listOf("love"),
        )
        val otherRed = EmojiSearchDocument(emoji = "🔴", names = listOf("red circle"))
        assertEquals(listOf("❤️"), engine.search(listOf(crossFieldHeart, otherRed), "red heart"))
        assertEquals(listOf("❤️"), engine.search(listOf(crossFieldHeart, otherRed), "heart red"))
    }

    @Test fun wordOrderDoesNotMatter() {
        assertEquals(engine.search(documents, "face smile"), engine.search(documents, "smile face"))
        assertTrue("😊" in engine.search(documents, "smile face"))
    }

    @Test fun diacriticsAndSeparatorsAreIgnored() {
        val doc = EmojiSearchDocument(emoji = "🍁", names = listOf("MAPLE_LEAF"))
        assertEquals(listOf("🍁"), engine.search(listOf(doc), "maple-leaf"))
        assertEquals(listOf("🍁"), engine.search(listOf(doc), "maple:_leaf"))
        val accent = EmojiSearchDocument(emoji = "🍁", names = listOf("CAFÉ"))
        assertEquals(listOf("🍁"), engine.search(listOf(accent), "CAFE"))
    }

    @Test fun prefixMatchesInBothDirections() {
        // document word is longer than the query ("laughing" query, "laugh" document word)
        val laugh = EmojiSearchDocument(emoji = "🤣", names = listOf("laugh"))
        assertEquals(listOf("🤣"), engine.search(listOf(laugh), "laughing"))
        // query is longer than the document word
        val laughing = EmojiSearchDocument(emoji = "😂", names = listOf("laughing"))
        assertEquals(listOf("😂"), engine.search(listOf(laughing), "laugh"))
    }

    @Test fun shortCodeDoesNotMatchAnUnrelatedLongerQuery() {
        val flag = EmojiSearchDocument(emoji = "🇶🇦", names = listOf("Qatar"), keywords = listOf("q", "qa"))
        assertEquals(emptyList(), engine.search(listOf(flag), "qqqvqxjqq"))
        assertEquals(listOf("🇶🇦"), engine.search(listOf(flag), "qa"))
    }

    @Test fun oneTypoIsAcceptedForLongerTokens() {
        val result = engine.search(documents, "hearrt")
        assertTrue("❤️" in result)
    }

    @Test fun oneSubstitutionMatchesButTwoDoNot() {
        assertEquals(listOf("🚀"), engine.search(listOf(rocket), "rocqet"))
        assertEquals(emptyList(), engine.search(listOf(rocket), "roqvet"))
    }

    @Test fun blankQueryReturnsEmpty() {
        assertEquals(emptyList(), engine.search(documents, ""))
        assertEquals(emptyList(), engine.search(documents, "   "))
        assertEquals(emptyList(), engine.search(documents, " :_- "))
    }

    @Test fun variationSelectorsAndSkinTonesAreDeduplicated() {
        val docs = listOf(
            EmojiSearchDocument(emoji = "❤", names = listOf("red heart")),
            EmojiSearchDocument(emoji = "❤️", names = listOf("red heart")),
            EmojiSearchDocument(emoji = "👍🏽", names = listOf("thumbs up")),
            EmojiSearchDocument(emoji = "👍", names = listOf("thumbs up")),
        )
        val result = engine.search(docs, "heart")
        assertEquals(1, result.size)
        val thumbs = engine.search(docs, "thumbs")
        assertEquals(1, thumbs.size)
        assertTrue(thumbs[0] == "👍🏽" || thumbs[0] == "👍")
    }

    @Test fun resultOrderingIsStable() {
        val first = engine.search(documents, "smile")
        val second = engine.search(documents, "smile")
        assertEquals(first, second)
        // documents with identical match keys keep input order
        val tieDocs = listOf(
            EmojiSearchDocument(emoji = "A", names = listOf("smile")),
            EmojiSearchDocument(emoji = "B", names = listOf("smile")),
            EmojiSearchDocument(emoji = "C", names = listOf("smile")),
        )
        assertEquals(listOf("A", "B", "C"), engine.search(tieDocs, "smile"))
    }

    @Test fun resultLimitIsHonored() {
        val many = (0..99).map { EmojiSearchDocument(emoji = "e$it", names = listOf("smile$it")) }
        assertEquals(40, engine.search(many, "smile").size)
        assertEquals(5, engine.search(many, "smile", limit = 5).size)
    }

    @Test fun recencyOnlyTieBreaksEqualResults() {
        val recent = EmojiSearchDocument(emoji = "💗", keywords = listOf("hearty")) // prefix match
        val exact = heart // exact token match, not recent
        // exact non-recent still beats prefix recent
        assertEquals(listOf("❤️", "💗"), engine.search(listOf(recent, exact), "heart", recentEmojis = listOf("💗")))
    }

    @Test fun equalScoreRecentEmojiWinsTie() {
        val a = EmojiSearchDocument(emoji = "A", names = listOf("smile"))
        val b = EmojiSearchDocument(emoji = "B", names = listOf("smile"))
        assertEquals(listOf("B", "A"), engine.search(listOf(a, b), "smile", recentEmojis = listOf("B")))
        // base-emoji comparison: a skin-tone variant matches the base entry in recents
        assertEquals(listOf("B", "A"), engine.search(listOf(a, b), "smile", recentEmojis = listOf("B🏽")))
        // without recents the original (stable) order is kept
        assertEquals(listOf("A", "B"), engine.search(listOf(a, b), "smile"))
    }

    @Test fun nonMatchingRecentEmojisAreNotReturned() {
        val result = engine.search(documents, "heart", recentEmojis = listOf("🚀", "😊"))
        assertEquals(listOf("❤️"), result)
        // recents never add results, even when nothing matches in the query
        assertTrue(engine.search(documents, "heart", recentEmojis = listOf("🚀")).none { it == "🚀" })
    }
}
