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
import java.util.concurrent.Executors

/**
 * Droneboard: builds [EmojiSearchDocument]s for the emoji search engine: one document per emoji,
 * grouping all names and keywords from the binary emoji dictionaries of [locales], plus
 * upstream gemoji data (MIT, see [GEMOJI_LICENSE_URL]) if the asset `emoji_search/gemoji.json`
 * is available.
 *
 * The dictionary side reuses the same iteration as [EmojiSearchIndex.load]: entries where
 * the word is an emoji map to their names, other entries map keywords to emojis.
 */
object EmojiSearchDocuments {
    private const val TAG = "EmojiSearchDocuments"

    /** gemoji JSON asset; optional, search works without it. */
    private const val GEMOJI_ASSET = "emoji_search/gemoji.json"

    /** https://github.com/github/gemoji (MIT), attribution required when shipping the asset. */
    const val GEMOJI_LICENSE_URL = "https://github.com/github/gemoji"

    private val cache = HashMap<String, List<EmojiSearchDocument>>()
    private val prewarming = HashSet<String>()
    private var generation = 0
    private val prewarmExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "emoji-search-prewarm").apply { isDaemon = true }
    }

    private fun cacheKey(locales: Collection<Locale>) =
        locales.distinctBy { it.language }.joinToString(",") { it.language }

    /** Starts loading the search documents off the main thread so opening search does not wait for them. */
    fun prewarm(context: Context, locales: Collection<Locale>) {
        val appContext = context.applicationContext
        val uniqueLocales = locales.distinctBy { it.language }
        val key = cacheKey(uniqueLocales)
        val currentGeneration = synchronized(this) {
            if (cache.containsKey(key) || !prewarming.add(key)) return
            generation
        }
        prewarmExecutor.execute {
            try {
                if (synchronized(this) { generation == currentGeneration }) {
                    documentsFor(appContext, uniqueLocales)
                }
            } finally {
                synchronized(this) { prewarming.remove(key) }
            }
        }
    }

    /**
     * Documents for [locales] plus gemoji, cached per locale list. Empty list if the
     * dictionaries are not readable (e.g. direct boot before unlock).
     */
    @Synchronized
    fun documentsFor(context: Context, locales: Collection<Locale>): List<EmojiSearchDocument> {
        val uniqueLocales = locales.distinctBy { it.language }
        val key = cacheKey(uniqueLocales)
        cache[key]?.let { return it }
        if (!DirectBoot.isUnlocked(context)) return emptyList()
        val byEmoji = LinkedHashMap<String, MutableDocument>()
        fun document(emoji: String) = documentFor(byEmoji, emoji)
        for (locale in uniqueLocales) {
            val file = DictionaryInfoUtils.getCachedDictForLocaleAndType(locale, Dictionary.TYPE_EMOJI, context)
                ?: DictionaryFactory.extractBuiltInEmojiDict(context, locale)
            file?.let { loadDictionary(it, locale, ::document) }
        }
        loadGemoji(context, ::document)
        val documents = byEmoji.values.map { document ->
            document.toDocument().also {
                // Prepare search fields before the first query so typing stays responsive.
                it.searchFields
                it.baseEmoji
            }
        }
        cache[key] = documents
        Log.i(TAG, "emoji search documents: ${documents.size}")
        return documents
    }

    fun clear() = synchronized(this) {
        cache.clear()
        prewarming.clear()
        generation++
    }

    internal class MutableDocument(var emoji: String) {
        val names = LinkedHashSet<String>()
        val aliases = LinkedHashSet<String>()
        val tags = LinkedHashSet<String>()
        val keywords = LinkedHashSet<String>()
        var category: String? = null
        fun toDocument() = EmojiSearchDocument(emoji, names.toList(), aliases.toList(), tags.toList(), keywords.toList(), category)
    }

    /**
     * Document for [emoji], keyed by its base emoji ([EmojiSearchEngine.baseEmoji]): display
     * forms that differ only by variation selector or skin tone merge into one document.
     * The display form is chosen deliberately: an untoned form always beats a skin-tone
     * variant; among candidates with the same skin-tone state, one containing the emoji
     * presentation selector (U+FE0F) wins; otherwise the first-seen form is kept.
     */
    internal fun documentFor(
        documents: MutableMap<String, MutableDocument>,
        emoji: String,
    ): MutableDocument {
        val base = EmojiSearchEngine.baseEmoji(emoji)
        val existing = documents[base]
        if (existing == null) return MutableDocument(emoji).also { documents[base] = it }
        val tone = hasSkinTone(emoji)
        val existingTone = hasSkinTone(existing.emoji)
        if (existingTone && !tone) existing.emoji = emoji
        else if (tone == existingTone && hasEmojiPresentation(emoji) && !hasEmojiPresentation(existing.emoji)) existing.emoji = emoji
        return existing
    }
    private fun hasEmojiPresentation(text: String) = text.contains('\uFE0F')

    private fun hasSkinTone(text: String) = SKIN_TONES.any { text.contains(it) }

    /** Skin-tone modifiers, as two-char surrogate pairs (non-BMP code points). */
    private val SKIN_TONES = arrayOf(
        String(Character.toChars(0x1F3FB)), String(Character.toChars(0x1F3FC)),
        String(Character.toChars(0x1F3FD)), String(Character.toChars(0x1F3FE)),
        String(Character.toChars(0x1F3FF)),
    )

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
        var dict: BinaryDictionary? = null
        try {
            dict = BinaryDictionary(file.absolutePath, 0, file.length(), false, locale, Dictionary.TYPE_EMOJI, false)
            if (!dict.isValidDictionary) return
            var token = 0
            do {
                val result = dict.getNextWordProperty(token)
                val property = result.mWordProperty
                addDictionaryEntry(property.mWord, property.mShortcutTargets.orEmpty().map { it.mWord }, document)
                token = result.mNextToken
            } while (token != 0)
        } catch (e: Throwable) {
            Log.w(TAG, "could not read emoji dictionary $file", e)
        } finally {
            dict?.close()
        }
    }

    internal fun loadGemoji(context: Context, document: (String) -> MutableDocument) {
        val json = try {
            context.assets.open(GEMOJI_ASSET).bufferedReader().use { it.readText() }
        } catch (e: Exception) {
            return // gemoji data is optional
        }
        try {
            loadGemojiJson(json, document)
        } catch (e: Exception) {
            Log.w(TAG, "could not read emoji metadata", e)
        }
    }

    /** Parses gemoji JSON (an array of {emoji, description, aliases, tags}); usable with test fixtures. */
    internal fun loadGemojiJson(json: String, document: (String) -> MutableDocument) {
        val array = JSONArray(json)
        for (i in 0 until array.length()) {
            val entry = array.optJSONObject(i) ?: continue
            val emoji = entry.optString("emoji").ifEmpty { continue }
            val doc = document(emoji)
            entry.optString("description").ifEmpty { null }?.let { doc.names += it }
            entry.optString("category").ifEmpty { null }?.let { if (doc.category == null) doc.category = it }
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
