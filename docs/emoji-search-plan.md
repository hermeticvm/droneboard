# Emoji search improvement plan

Status: slices 1–4, Pass 2 (tasks 2A–2C) and Pass 3 (3A variant merge, 3B
recent-emoji tie-break) implemented. Review fixes applied: dictionary loader
grouping, normalization of document fields, and locale-keyed document cache.
Pass 2 added: tested dictionary-entry grouping, the bundled gemoji asset with
MIT license and README credit, and off-main-thread matching. Pass 3B added:
recency of `RecentEmojis` as a final tie-breaker in `EmojiSearchEngine.search`.
Next: Phase 3 item 3 (search evaluation query set), then Phase 4 (UI).

This plan is written to be executed in small slices by a local coding agent
such as Qwen4 35B-A3B. Do not implement the whole plan in one pass.

## Goal

Make Droneboard's emoji search find an emoji from any word in its name,
aliases, tags, or keywords; rank obvious matches first; and avoid blocking
input while dictionaries load.

## Current problems

- `app/src/main/java/helium314/keyboard/keyboard/emoji/EmojiSearchIndex.kt`
  requires every query word to occur in one dictionary keyword entry. Words
  from different aliases, names, or tags for the same emoji cannot be
  combined.
- `EmojiSearchActivity` calls search synchronously on every keystroke and
  passes every locale with an emoji dictionary. The first search can load
  many dictionaries on the main thread.
- Ranking is `match rank * 100 + dictionary weight - key length / 100`:
  weights can disturb the intended order, the length penalty is tiny, and
  there is no typo handling or word-form matching.

## Non-goals

Do not change in this work:

- emoji rendering, fonts, layout, key sizes, or skin-tone UI;
- the binary dictionary format;
- existing keyboard behavior outside emoji search;
- FUTO code or resources. Do not copy `EmojiAction.kt` or `emoji_i18n`.

## Proposed design

### Search data

Build one `EmojiSearchDocument` per emoji with separate fields:

- `names`: Unicode/CLDR names
- `aliases`: short aliases (including upstream `gemoji` aliases)
- `tags`: descriptive tags (including upstream `gemoji` tags)
- `keywords`: existing Signal/dictionary keywords
- `category`: emoji category

Use existing dictionaries plus upstream `github/gemoji` data (MIT,
attribution required). Keep a display form separate from the normalized search
form.

### Matching

Normalize queries and documents:

1. lowercase with `Locale.ROOT`;
2. NFD-normalize and remove combining marks;
3. replace `_`, `-`, and `:` with spaces;
4. collapse repeated spaces and trim.

Split the query into tokens. Every query token must match at least one field
of a document. Tokens do not need to occur in the same original keyword
string, and word order must not matter.

Rank matches in this order:

1. exact full field
2. exact token
3. token prefix, in either direction (`laughing` can match `laugh`)
4. word-start substring
5. mid-word substring
6. typo match (only when no exact/prefix match exists for that token)

Prefer matches in names/aliases over tags/keywords. Prefer shorter matching
fields when scores tie. Keep typo matches below every non-typo match. Return
deterministic results and deduplicate by base emoji, ignoring variation
selectors and skin-tone modifiers. Default result limit: 40.

### Loading and UI

- Build and cache the combined index once, off the main thread.
- Search active and secondary locales, with English as fallback.
- Do not load every installed emoji dictionary for normal search.
- Debounce input or run matching off the main thread before updating the
  emoji grid.
- Keep the old prefix fallback until the new search path passes its tests.

## Implementation slices

### Slice 1: pure search engine and tests (start here)

Create:

- `app/src/main/java/helium314/keyboard/keyboard/emoji/EmojiSearchEngine.kt`
- `app/src/test/java/helium314/keyboard/emoji/EmojiSearchEngineTest.kt`

Keep the engine free of Android imports, `Context`, Compose, and dictionary
APIs. It must accept documents and return emoji strings. Do not edit UI files
in this slice.

Required tests:

- exact match ranks above prefix, prefix above substring;
- `red heart` matches when `red` is in a tag and `heart` is in a name;
- `face smile` works regardless of word order;
- diacritics and `_ - :` separators are ignored;
- `laughing` matches `laugh` in either prefix direction;
- one typo is accepted for a longer token (`hearrt` matches `heart`);
- blank or whitespace-only query returns an empty list;
- `❤` and `❤️` are deduplicated;
- result ordering is stable for identical inputs.

### Slice 2: build documents from existing sources

Reuse the dictionary-loading logic currently in `EmojiSearchIndex.load()` to
group all names/keywords for each emoji into a document. Add a loader for
upstream `gemoji` JSON data if the asset is available; keep the loader
interface usable with small test fixtures. Do not change `EmojiSearchIndex`
UI behavior yet.

### Slice 3: wire search into the activity

Replace only the search call in `EmojiSearchActivity` with the new engine
first, using active/secondary locales plus an English fallback. Preserve the
existing key creation, selection, fallback, and layout code. Do not touch
threading or lifecycle behavior in this slice.

### Slice 4: loading and performance polish

Move index construction off the main thread, cache it, add input debounce,
and optionally add a small recency/frequency boost. Measure first-search time
and per-keystroke time on a device before making further changes.

## Open questions for the human

These require a human decision and are not for the local agent to guess:

- how much existing binary dictionary data should be read at index-build time;
- whether imported user dictionaries should join the combined index;
- how recency/frequency should be stored;
- minimum token length for typo matching.

## Local Qwen4 35B-A3B operating instructions

Follow these rules strictly.

1. Work on one slice per session. Unless the user explicitly asks for more,
   implement **Slice 1 only** first and stop after reporting results.
2. Read these files before editing:
   - `docs/emoji-search-plan.md`
   - `app/src/main/java/helium314/keyboard/keyboard/emoji/EmojiSearchIndex.kt`
   - `app/src/main/java/helium314/keyboard/keyboard/emoji/EmojiSearchActivity.kt`
   - one existing test in `app/src/test/java/helium314/keyboard/` to match
     test conventions.
3. Do not invent APIs. For Slice 1, keep the new engine independent of
   Android and existing dictionary internals.
4. Make the smallest diff that satisfies the slice. Do not reformat unrelated
   code, rename existing symbols, add dependencies, or create extra files.
5. Add focused unit tests with the implementation. Tests must be deterministic,
   offline, and must not require a device or network.
6. Run the narrow unit test after the final edit, for example:
   `./gradlew :app:testRunTestsUnitTest --tests 'helium314.keyboard.emoji.*' --console=plain`
   (`testDebugUnitTest` does not exist in this project; use `testRunTestsUnitTest`.)
   If Gradle cannot run because the environment lacks Android SDK/JDK
   dependencies, report the exact failure and do not claim tests passed.
7. Stop and report instead of guessing when:
   - a required behavior is not in this plan;
   - a change would touch more than the files named for the slice;
   - a test or build fails for a reason unrelated to your edit;
   - you need to change dictionary formats, licenses, or UI behavior.
8. Final report format:
   - files changed;
   - tests added;
   - exact test command and result;
   - any unresolved risk or blocker.

## Pass 2: next agent instructions

Context: the working tree already contains the implementation from Slices 1–4
and the review fixes for dictionary grouping, document normalization, and
locale-keyed caching. Do not revert those fixes. Do not commit.

Run tests with the JDK/SDK already installed in this environment if needed:

```bash
export JAVA_HOME=/home/dh/jdtmp/jdk-21.0.13.1+2
export ANDROID_HOME=/home/dh/android-sdk
./gradlew :app:testRunTestsUnitTest --tests 'helium314.keyboard.emoji.*' --console=plain
```

Do the tasks below in order. Keep each diff small. If a task fails its test or
requires touching files outside its allowed list, stop and report.

### Task 2A: test the real dictionary-entry grouping

Files allowed: `EmojiSearchDocuments.kt` and `EmojiSearchDocumentsTest.kt`.

The loader currently has untested dictionary logic. Extract a small internal
function for one dictionary entry, for example:

```kotlin
internal fun addDictionaryEntry(
    word: String,
    targetWords: List<String>,
    document: (String) -> MutableDocument,
)
```

Behavior must be:

- If `word` is an emoji, get/create that emoji's document and add every target
  word to `names`.
- Otherwise, for every target word that is an emoji, get/create that emoji's
  document and add `word` to `keywords`.
- Never create a document keyed by a plain word like `"rocket"`.

Make `loadDictionary` call this helper. Add tests in
`EmojiSearchDocumentsTest.kt` for:

- `word = "🚀"`, targets `["rocket", "launch"]` → one `"🚀"` document, both
  names present, no `"rocket"` document;
- `word = "launch"`, targets `["🚀"]` → `"🚀"` document contains keyword
  `"launch"`;
- a non-emoji target in the keyword branch is ignored.

Run the targeted tests before moving on.

### Task 2B: add the optional gemoji asset and attribution

Files allowed: the new asset, a new license/attribution file, `README.md`, and
`EmojiSearchDocumentsTest.kt`.

1. Add upstream `github/gemoji` (`db/emoji.json`) as
   `app/src/main/assets/emoji_search/gemoji.json`.
2. Add the upstream MIT license text in the repository in the same style as the
   existing third-party license files (do not invent copyright text; preserve
   the upstream notice).
3. Add a short credit line in `README.md` near the emoji dictionary credit,
   saying emoji metadata comes from `github/gemoji` under MIT.
4. Add a Robolectric test in `EmojiSearchDocumentsTest.kt` that loads the
   bundled asset through `EmojiSearchDocuments.loadGemoji` and asserts it is
   non-empty and contains a known emoji such as `🚀`.

If the environment cannot access GitHub, stop and report the exact failure;
do not create a hand-written substitute asset.

### Task 2C: move matching off the main thread

Files allowed: `EmojiSearchActivity.kt`.

In `searchNow`, after the documents are loaded, compute the engine result with
`withContext(Dispatchers.Default) { searchEngine.search(documents, text) }`.
Keep the existing fallback call on the main thread after that result. Do not
change the debounce time, cache behavior, keyboard construction, or selection
logic.

Fix the comment above the search to accurately describe the current behavior:
loading is off-main and debounced; the old prefix fallback is used when the
new search returns no matches. Do not add a second concurrent fallback/reload
path in this pass.

Run the targeted tests again after the final edit. Report:
- files changed;
- tests added;
- exact command and result;
- remaining gaps, including on-device timing (which the agent cannot measure
  without a device).

## Roadmap after Pass 2

Do not start this roadmap until Pass 2's tasks pass their tests.

### Phase 3: search behavior parity

1. Merge dictionary and gemoji entries that differ only by variation selector
   or skin tone into one search document (Pass 3A below).
2. Add recent-emoji ordering as a tie-breaker among matching results
   (Pass 3B below).
3. Build a small search evaluation checklist/query set covering aliases, tags,
   multi-word queries, typos, translations, skin tones, flags, and recents.
   Keep deterministic cases as tests; keep subjective cases for manual QA.
4. Decide whether inline `:emoji` search / suggestion-strip suggestions should
   use the same engine as the search panel. If yes, migrate `InputLogic` /
   `LatinIME` carefully; do not leave two inconsistent ranking rules.
5. Fix first-search behavior: preload documents when the emoji/search panel
   opens, or show immediate fallback results and replace them when loading
   finishes. Keep stale-result cancellation simple and tested.

### Phase 4: search UI and Android-native look

Treat this as separate from the search engine; it needs device/screenshot
review by a human.

1. Improve the search panel shell: search field at the top, Material3 styling,
   proper touch targets, insets, ripple, clear/back buttons, placeholder,
   loading/empty state, theme colors, and RTL.
2. Improve the result grid: predictable spacing, emoji sizing/centering,
   current skin-tone display, long-press skin-tone variants, and consistent
   recents/search presentation.
3. Emoji rendering: prefer system emoji fonts; add an upstream OFL-1.1 Noto
   Color Emoji fallback only if missing glyphs/tofu are observed on supported
   Android versions. Keep license notices.
4. Picker polish: category tabs, section headers, recents empty state,
   long-press popup, selection/ripple feedback. Avoid rewriting the whole
   picker unless smaller changes are insufficient.

### Phase 5: validation, cleanup, and PR

1. Verify on a device: first-search latency, typing responsiveness, rotation,
   themes, RTL/translations, skin tones, flags, ZWJ emoji, variation selectors,
   selection return to the app, cancel/back behavior, direct boot.
2. Run the targeted tests, full unit test suite, lint, and build checks.
3. Remove dead code once the new path is stable (for example, remove the old
   `EmojiSearchIndex` if nothing uses it). Do not leave two active search
   engines in the final PR.
4. Keep commits separable: search engine/data/tests, then behavior parity,
   then visual polish, then cleanup/docs. The PR description should include
   screenshots, timing numbers, license/attribution notes, and an explicit
   clean-room note. Do not copy FUTO code or resources.

### Context discipline for the local agent

- Run one task per session; reset the session between engine, inline-search,
  visual, and validation work.
- Read only targeted files/ranges. Never paste the full `gemoji.json`, full
  test logs, or long build output into the conversation.
- Run narrow tests during work; run the full suite only at phase boundaries.
- End each session with the compact report format used in Pass 2 and update
  this plan if the next task changes.

## Pass 3A: next agent instruction — merge emoji variants

Run this only after Pass 2 is complete and its tests pass. Do not start 3B in
the same session.

Files allowed: `EmojiSearchDocuments.kt` and `EmojiSearchDocumentsTest.kt`.

Implement one search document per base emoji:

1. Add an internal helper in `EmojiSearchDocuments`, for example:

   ```kotlin
   internal fun documentFor(
       documents: MutableMap<String, MutableDocument>,
       emoji: String,
   ): MutableDocument
   ```

   Its map key must be `EmojiSearchEngine.baseEmoji(emoji)`. If the doc does
   not exist, create `MutableDocument(emoji)` using the first display form.
   Later entries with the same base emoji add names/aliases/tags/keywords to
   the existing document instead of creating a duplicate.

2. Use this helper from `documentsFor` and from the gemoji loader callback so
   dictionary data and gemoji data merge when they differ only by variation
   selector or skin tone.

3. Add a fixture test in `EmojiSearchDocumentsTest.kt`:
   - gemoji entries for `❤` (description `heart`, tag `love`) and `❤️`
     (description `red heart`, tag `affection`);
   - after loading, exactly one document exists for that base emoji;
   - its fields contain data from both entries;
   - `EmojiSearchEngine.search(docs, "love affection")` returns that emoji.

Keep the first display form deterministic. Do not change the ranking rules or
the Activity.

Run:
`./gradlew :app:testRunTestsUnitTest --tests 'helium314.keyboard.emoji.*' --console=plain`

Report files changed, tests added, exact command/result, and any risk.

## Pass 3B: queued agent instruction — recent-emoji tie-break

Run only after Pass 3A passes.

Files allowed: `EmojiSearchEngine.kt`, `EmojiSearchActivity.kt`, and
`EmojiSearchEngineTest.kt`.

1. Add an optional `recentEmojis: List<String> = emptyList()` parameter to
   `EmojiSearchEngine.search`.
2. Compare base emoji strings (`baseEmoji`) so skin-tone/variation variants
   match the same recent entry.
3. Recency must be a **tie-breaker only**, not a replacement for match quality:
   - exact non-recent still beats prefix recent;
   - a matching recent emoji beats an equal-score non-recent emoji;
   - non-matching recent emojis are never returned.
4. Pass `RecentEmojis.get()` from `EmojiSearchActivity`.
5. Add unit tests for all three cases above.

Do not change debounce timing, keyboard layout, or selection behavior. Run the
targeted tests and report using the same format.
