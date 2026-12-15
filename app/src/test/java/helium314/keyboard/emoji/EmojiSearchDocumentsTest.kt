// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.emoji

import helium314.keyboard.keyboard.emoji.EmojiSearchDocument
import helium314.keyboard.keyboard.emoji.EmojiSearchDocuments
import helium314.keyboard.keyboard.emoji.EmojiSearchEngine
import kotlin.test.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class) // org.json is not mocked in plain unit tests
class EmojiSearchDocumentsTest {

    private fun parse(json: String): List<EmojiSearchDocument> {
        val byEmoji = LinkedHashMap<String, EmojiSearchDocuments.MutableDocument>()
        EmojiSearchDocuments.loadGemojiJson(json) { emoji -> EmojiSearchDocuments.documentFor(byEmoji, emoji) }
        return byEmoji.values.map { it.toDocument() }
    }

    @Test fun gemojiJsonBuildsDocuments() {
        val json = """[
            {"emoji": "🚀", "description": "rocket", "category": "Travel & Places", "aliases": ["ship2"], "tags": ["ship", "launch"]},
            {"emoji": "🐑", "description": "sheep", "aliases": [], "tags": []}
        ]"""
        val documents = parse(json).associateBy { it.emoji }
        val rocket = documents.getValue("🚀")
        assertEquals(listOf("rocket"), rocket.names)
        assertEquals(listOf("ship2"), rocket.aliases)
        assertEquals("Travel & Places", rocket.category)
        assertTrue("launch" in rocket.tags)
        val sheep = documents.getValue("🐑")
        assertEquals(listOf("sheep"), sheep.names)
        assertTrue(sheep.aliases.isEmpty())
    }

    @Test fun gemojiFeedsTheSearchEngine() {
        val json = """[{"emoji": "🎂", "description": "birthday cake", "aliases": [], "tags": ["birthday", "party", "celebration"]}]"""
        val documents = parse(json)
        assertEquals(listOf("🎂"), EmojiSearchEngine().search(documents, "birthday cake"))
        // tag-only token still finds the emoji
        assertEquals(listOf("🎂"), EmojiSearchEngine().search(documents, "celebration"))
    }

    @Test fun gemojiVariantsMergeIntoOneDocument() {
        val json = """[
            {"emoji": "❤", "description": "heart", "aliases": [], "tags": ["love"]},
            {"emoji": "❤️", "description": "red heart", "aliases": [], "tags": ["affection"]}
        ]"""
        val documents = parse(json)
        // exactly one document for the base emoji
        assertEquals(1, documents.size)
        val doc = documents.single()
        assertEquals("❤️", doc.emoji) // emoji presentation selector wins
        assertEquals(listOf("heart", "red heart"), doc.names)
        assertTrue("love" in doc.tags && "affection" in doc.tags)
        assertEquals(listOf("❤️"), EmojiSearchEngine().search(documents, "love affection"))
    }

    @Test fun emojiPresentationPreferredOverTextForm() {
        // ❤️ first, then ❤ -> ❤️; and ❤ first, then ❤️ -> ❤️
        val vsFirst = """[
            {"emoji": "❤️", "description": "red heart", "aliases": [], "tags": ["love"]},
            {"emoji": "❤", "description": "heart", "aliases": [], "tags": []}
        ]"""
        assertEquals("❤️", parse(vsFirst).single().emoji)
        val plainFirst = """[
            {"emoji": "❤", "description": "heart", "aliases": [], "tags": ["love"]},
            {"emoji": "❤️", "description": "red heart", "aliases": [], "tags": []}
        ]"""
        assertEquals("❤️", parse(plainFirst).single().emoji)
    }

    @Test fun untonedBeatsSkinToneRegardlessOfOrder() {
        val tonedFirst = """[
            {"emoji": "👍🏽", "description": "thumbs up", "aliases": [], "tags": ["cool"]},
            {"emoji": "👍", "description": "thumb up", "aliases": [], "tags": []}
        ]"""
        val documents = parse(tonedFirst)
        assertEquals(1, documents.size)
        assertEquals("👍", documents.single().emoji) // toned first, untoned later -> untoned wins
        val plainFirst = """[
            {"emoji": "👍", "description": "thumb up", "aliases": [], "tags": []},
            {"emoji": "👍🏽", "description": "thumbs up", "aliases": [], "tags": ["cool"]}
        ]"""
        assertEquals("👍", parse(plainFirst).single().emoji) // untoned first stays
    }

    @Test fun dictionaryEntryWithEmojiWordAddsNames() {
        val byEmoji = LinkedHashMap<String, EmojiSearchDocuments.MutableDocument>()
        fun doc(emoji: String) = byEmoji.getOrPut(emoji) { EmojiSearchDocuments.MutableDocument(emoji) }
        EmojiSearchDocuments.addDictionaryEntry("🚀", listOf("rocket", "launch"), ::doc)
        assertEquals(listOf("rocket", "launch"), byEmoji.getValue("🚀").names.toList())
        assertTrue("rocket" !in byEmoji) // no document keyed by a plain word
    }

    @Test fun dictionaryEntryWithKeywordWordAddsKeyword() {
        val byEmoji = LinkedHashMap<String, EmojiSearchDocuments.MutableDocument>()
        fun doc(emoji: String) = byEmoji.getOrPut(emoji) { EmojiSearchDocuments.MutableDocument(emoji) }
        EmojiSearchDocuments.addDictionaryEntry("launch", listOf("🚀"), ::doc)
        assertTrue("launch" in byEmoji.getValue("🚀").keywords)
    }

    @Test fun dictionaryEntryIgnoresNonEmojiTargets() {
        val byEmoji = LinkedHashMap<String, EmojiSearchDocuments.MutableDocument>()
        fun doc(emoji: String) = byEmoji.getOrPut(emoji) { EmojiSearchDocuments.MutableDocument(emoji) }
        EmojiSearchDocuments.addDictionaryEntry("launch", listOf("🚀", "rocket"), ::doc)
        assertEquals(setOf("🚀"), byEmoji.keys)
        assertTrue("rocket" !in byEmoji.getValue("🚀").keywords)
    }

    @Test fun bundledGemojiAssetLoads() {
        val context = RuntimeEnvironment.getApplication()
        val byEmoji = LinkedHashMap<String, EmojiSearchDocuments.MutableDocument>()
        fun doc(emoji: String) = byEmoji.getOrPut(emoji) { EmojiSearchDocuments.MutableDocument(emoji) }
        EmojiSearchDocuments.loadGemoji(context, ::doc)
        assertTrue(byEmoji.isNotEmpty())
        assertTrue("rocket" in byEmoji.getValue("🚀").names)
    }
}
