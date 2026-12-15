// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.keyboard.emoji

import android.content.Context
import com.android.inputmethod.latin.BinaryDictionary
import helium314.keyboard.latin.dictionary.Dictionary
import helium314.keyboard.latin.dictionary.DictionaryFactory
import helium314.keyboard.latin.dictionary.DictionaryInfoUtils
import helium314.keyboard.latin.utils.DirectBoot
import helium314.keyboard.latin.utils.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * Builds [EmojiSearchDocument]s for the emoji search engine: one document per emoji,
 * grouping all names and keywords from the binary emoji dictionaries of [locales], plus
 * upstream gemoji data (MIT, see [GEMOJI_LICENSE_URL]) if the asset `emoji/gemoji.json`
 * is available.
 *
 * The dictionary side reuses the same iteration as [EmojiSearchIndex.load]: entries where
 * the word is an emoji map to their names, other entries map keywords to emojis.
 */
object EmojiSearchDocuments {
    private const val TAG = "EmojiSearchDocuments"

    /** gemoji JSON asset; optional, search works without it. */
    private const val GEMOJI_ASSET = "emoji/gemoji.json"

    /** https://github.com/github/gemoji (MIT), attribution required when shipping the asset. */
    const val GEMOJI_LICENSE_URL = "https://github.com/github/gemoji"

    private val cache = HashMap<String, List<EmojiSearchDocument>>()

    /**
     * Documents for [locales] plus gemoji, cached per locale list. Empty list if the
     * dictionaries are not readable (e.g. direct boot before unlock).
     */
    @Synchronized
    fun documentsFor(context: Context, locales: Collection<Locale>): List<EmojiSearchDocument> {
        val key = locales.distinctBy { it.language }.joinToString(",") { it.language }
        cache[key]?.let { return it }
        if (!DirectBoot.isUnlocked(context)) return emptyList()
        val byEmoji = LinkedHashMap<String, MutableDocument>()
        fun document(emoji: String) = byEmoji.getOrPut(emoji) { MutableDocument(emoji) }
        for (locale in locales.distinctBy { it.language }) {
            val file = DictionaryInfoUtils.getCachedDictForLocaleAndType(locale, Dictionary.TYPE_EMOJI, context)
                ?: DictionaryFactory.extractBuiltInEmojiDict(context, locale)
            file?.let { loadDictionary(it, locale, ::document) }
        }
        loadGemoji(context, ::document)
        val documents = byEmoji.values.map { it.toDocument() }
        cache[key] = documents
        Log.i(TAG, "emoji search documents: ${documents.size}")
        return documents
    }

    fun clear() = synchronized(this) { cache.clear() }

    internal class MutableDocument(val emoji: String) {
        val names = LinkedHashSet<String>()
        val aliases = LinkedHashSet<String>()
        val tags = LinkedHashSet<String>()
        val keywords = LinkedHashSet<String>()
        fun toDocument() = EmojiSearchDocument(emoji, names.toList(), aliases.toList(), tags.toList(), keywords.toList())
    }

    /**
     * One binary dictionary entry: if [word] is an emoji, its targets are this emoji's names;
     * otherwise every emoji target gets [word] as a keyword. Never keys a document by a
     * plain word.
     */
    internal fun addDictionaryEntry(
        word: String,
        targetWords: List<String>,
        document: (String) -> MutableDocument,
    ) {
        if (word.isEmpty() || targetWords.isEmpty()) return
        if (isEmoji(word)) {
            // emoji -> its name(s), e.g. 🚀 -> "rocket"
            val doc = document(word)
            targetWords.forEach { doc.names += it }
        } else {
            // keyword -> emojis, e.g. "launch" -> 🚀
            targetWords.forEach { if (isEmoji(it)) document(it).keywords += word }
        }
    }

    private fun loadDictionary(file: File, locale: Locale, document: (String) -> MutableDocument) {
        val dict = BinaryDictionary(file.absolutePath, 0, file.length(), false, locale, Dictionary.TYPE_EMOJI, false)
        try {
            if (!dict.isValidDictionary) return
            var token = 0
            do {
                val result = dict.getNextWordProperty(token)
                val property = result.mWordProperty
                addDictionaryEntry(property.mWord, property.mShortcutTargets.orEmpty().map { it.mWord }, document)
                token = result.mNextToken
            } while (token != 0)
        } catch (e: Exception) {
            Log.w(TAG, "could not read emoji dictionary $file", e)
        } finally {
            dict.close()
        }
    }

    internal fun loadGemoji(context: Context, document: (String) -> MutableDocument) {
        val json = try {
            context.assets.open(GEMOJI_ASSET).bufferedReader().use { it.readText() }
        } catch (e: Exception) {
            return // gemoji data is optional
        }
        loadGemojiJson(json, document)
    }

    /** Parses gemoji JSON (an array of {emoji, description, aliases, tags}); usable with test fixtures. */
    internal fun loadGemojiJson(json: String, document: (String) -> MutableDocument) {
        val array = JSONArray(json)
        for (i in 0 until array.length()) {
            val entry = array.optJSONObject(i) ?: continue
            val emoji = entry.optString("emoji").ifEmpty { continue }
            val doc = document(emoji)
            entry.optString("description").ifEmpty { null }?.let { doc.names += it }
            val aliases = entry.optJSONArray("aliases")
            if (aliases != null) for (j in 0 until aliases.length()) doc.aliases += aliases.optString(j)
            val tags = entry.optJSONArray("tags")
            if (tags != null) for (j in 0 until tags.length()) doc.tags += tags.optString(j)
        }
    }

    private fun isEmoji(text: String): Boolean {
        val cp = text.codePointAt(0)
        // emoji, pictographs, dingbats, symbols with emoji presentation, keycaps and flags
        return cp >= 0x1F000 || cp in 0x2190..0x2BFF || cp in 0x2600..0x27BF || cp in 0x3030..0x3299
            || cp == 0x00A9 || cp == 0x00AE || cp == 0x203C || cp == 0x2049 || cp == 0x2122 || cp == 0x2139
            || (text.length > 1 && text.contains('⃣')) || (cp in 0x23..0x39 && text.contains('️'))
    }
}
