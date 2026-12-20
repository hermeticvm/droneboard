package helium314.keyboard

import android.text.InputType
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.core.content.edit
import androidx.core.view.allViews
import helium314.keyboard.keyboard.KeyboardElement
import helium314.keyboard.keyboard.KeyboardLayoutSet
import helium314.keyboard.keyboard.KeyboardMode
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.emoji.EmojiLayoutParams
import helium314.keyboard.keyboard.emoji.emojiSearchResultsHeight
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.InputAttributes
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.R
import helium314.keyboard.latin.RichInputMethodSubtype
import helium314.keyboard.latin.common.Constants
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.LayoutType
import helium314.keyboard.latin.utils.ResourceUtils
import helium314.keyboard.latin.utils.ToolbarMode
import helium314.keyboard.latin.utils.prefs
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import org.robolectric.shadows.ShadowLooper
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// todo: expand with swipe & touch stuff
@RunWith(RobolectricTestRunner::class)
@Config(shadows = [
    ShadowInputMethodService::class,
    ShadowLooper::class,
])
class InputTest {
    private val latinIME = Robolectric.setupService(LatinIME::class.java)
    private val keyboardSwitcher = KeyboardSwitcher.getInstance()
    init {
        ShadowLog.setupLogging()
        ShadowLog.stream = System.out
        // create keyboardView
        keyboardSwitcher.onCreateInputView(latinIME, true)
        // create and set keyboard
        keyboardSwitcher.reloadMainKeyboard()
    }

    @Test fun pressShift() {
        assertEquals(KeyboardElement.ALPHABET, keyboardSwitcher.keyboard?.mId?.element)
        touchKey(KeyCode.SHIFT, MotionEvent.ACTION_DOWN)
        assertEquals(KeyboardElement.ALPHABET_MANUAL_SHIFTED, keyboardSwitcher.keyboard?.mId?.element)
    }

    @Test fun keyInput() {
        touchKey('a'.code, MotionEvent.ACTION_DOWN)
        touchKey('a'.code, MotionEvent.ACTION_UP)
        assertEquals("a", ShadowInputMethodService.text)
    }

    @Test fun emojiSearchKeepsQueryOutOfTheHostEditor() {
        keyboardSwitcher.startEmojiSearch()
        val query = keyboardSwitcher.stripContainer!!.allViews.filterIsInstance<EditText>().single()
        touchKey('r'.code, MotionEvent.ACTION_DOWN, 100L)
        touchKey('r'.code, MotionEvent.ACTION_UP, 100L)
        assertEquals("r", query.text.toString())
        assertEquals("", ShadowInputMethodService.text)
        touchKey(KeyCode.DELETE, MotionEvent.ACTION_DOWN, 200L)
        touchKey(KeyCode.DELETE, MotionEvent.ACTION_UP, 200L)
        assertEquals("", query.text.toString())
        assertEquals("", ShadowInputMethodService.text)

        keyboardSwitcher.dismissEmojiSearch()
        keyboardSwitcher.resetKeyboardStateToAlphabet()
        touchKey('a'.code, MotionEvent.ACTION_DOWN, 300L)
        touchKey('a'.code, MotionEvent.ACTION_UP, 300L)
        assertEquals("a", ShadowInputMethodService.text)
    }

    @Test fun emojiSearchAppliesSearchFrameAndRestoresHostLayout() {
        val strip = keyboardSwitcher.stripContainer!!
        val originalHeight = strip.layoutParams.height
        keyboardSwitcher.startEmojiSearch()
        assertEquals(View.VISIBLE, strip.visibility)
        assertEquals(ViewGroup.LayoutParams.WRAP_CONTENT, strip.layoutParams.height)
        assertEquals(KeyboardMode.TEXT, keyboardSwitcher.keyboard?.mId?.mode)
        keyboardSwitcher.cancelEmojiSearch()
        assertEquals(originalHeight, strip.layoutParams.height)
        assertEquals(KeyboardElement.ALPHABET, keyboardSwitcher.keyboard?.mId?.element)
    }

    @Test fun suggestionStripVisibilityDoesNotShowSuggestionsAlongsideToolbar() {
        val stripView = keyboardSwitcher.stripContainer!!.findViewById<View>(R.id.suggestion_strip_view) as helium314.keyboard.latin.suggestions.SuggestionStripView
        val suggestionsStrip = stripView.findViewById<View>(R.id.suggestions_strip)
        val toolbarContainer = stripView.findViewById<View>(R.id.toolbar_container)

        stripView.setToolbarVisibility(true)
        assertEquals(View.VISIBLE, toolbarContainer.visibility)
        assertEquals(View.GONE, suggestionsStrip.visibility)

        // Switching to emoji or emoji search and back toggles SuggestionStripView visibility;
        // when toolbarContainer is open, suggestionsStrip must stay GONE instead of appearing beside the toolbar.
        keyboardSwitcher.setEmojiKeyboard()
        keyboardSwitcher.startEmojiSearch()
        keyboardSwitcher.dismissEmojiSearch()
        keyboardSwitcher.resetKeyboardStateToAlphabet()
        assertEquals(View.VISIBLE, stripView.visibility)
        assertEquals(View.VISIBLE, toolbarContainer.visibility)
        assertEquals(View.GONE, suggestionsStrip.visibility)

        stripView.setToolbarVisibility(false)
        assertEquals(View.GONE, toolbarContainer.visibility)
        assertEquals(View.VISIBLE, suggestionsStrip.visibility)
    }

    @Test fun emojiSearchUsesTextLayoutFromNumericHost() {
        val editor = EditorInfo().apply { inputType = InputType.TYPE_CLASS_NUMBER }
        val settings = Settings.getInstance()
        settings.loadSettings(latinIME, settings.current.mLocale, InputAttributes(editor, false, latinIME.packageName))
        try {
            keyboardSwitcher.loadKeyboard(editor, Settings.getValues(), 0, null, null)
            assertEquals(KeyboardElement.NUMBER, keyboardSwitcher.keyboard?.mId?.element)
            keyboardSwitcher.startEmojiSearch()
            val searchKeyboard = keyboardSwitcher.keyboard!!
            assertEquals(KeyboardMode.TEXT, searchKeyboard.mId.mode)
            assertEquals(KeyboardElement.ALPHABET, searchKeyboard.mId.element)
            assertTrue(searchKeyboard.getKey('a'.code) != null)
        } finally {
            keyboardSwitcher.cancelEmojiSearch()
            settings.loadSettings(latinIME)
        }
    }

    @Test fun emojiBottomRowOffersSearchOnlyWithoutTheTopStrip() {
        val prefs = latinIME.prefs()
        val layoutPreference = Settings.PREF_LAYOUT_PREFIX + LayoutType.EMOJI_BOTTOM.name
        val oldLayout = prefs.getString(layoutPreference, null)
        val oldMode = prefs.getString(Settings.PREF_TOOLBAR_MODE, null)
        val oldGlobal = prefs.all[Settings.PREF_TOOLBAR_HIDING_GLOBAL] as? Boolean
        try {
            val editor = EditorInfo().apply { imeOptions = EditorInfo.IME_ACTION_DONE }
            for (hasAction in listOf(false, true)) {
                prefs.edit(commit = true) {
                    putString(layoutPreference, if (hasAction) "emoji_bottom_row_with_action" else "emoji_bottom_row")
                }
                KeyboardLayoutSet.onKeyboardThemeChanged()
                for ((mode, hideGlobally, lowerSearch) in listOf(
                    Triple(ToolbarMode.EXPANDABLE, true, false),
                    Triple(ToolbarMode.HIDDEN, true, true),
                    Triple(ToolbarMode.HIDDEN, false, false),
                )) {
                    prefs.edit(commit = true) {
                        putString(Settings.PREF_TOOLBAR_MODE, mode.name)
                        putBoolean(Settings.PREF_TOOLBAR_HIDING_GLOBAL, hideGlobally)
                    }
                    val expected = buildList {
                        add(KeyCode.ALPHA)
                        if (lowerSearch) add(KeyCode.EMOJI_SEARCH)
                        add(KeyCode.DELETE)
                        if (hasAction) add(Constants.CODE_ENTER)
                    }
                    val actual = KeyboardLayoutSet.Builder.buildEmojiClipBottomRow(latinIME, editor)
                        .getKeyboard(KeyboardElement.EMOJI_BOTTOM_ROW).sortedKeys
                        .filterNot { it.isSpacer }.map { it.code }
                    assertEquals(expected, actual, "action row=$hasAction, mode=$mode, hide globally=$hideGlobally")
                }
            }
        } finally {
            prefs.edit(commit = true) {
                putString(layoutPreference, oldLayout)
                putString(Settings.PREF_TOOLBAR_MODE, oldMode)
                if (oldGlobal == null) remove(Settings.PREF_TOOLBAR_HIDING_GLOBAL)
                else putBoolean(Settings.PREF_TOOLBAR_HIDING_GLOBAL, oldGlobal)
            }
            KeyboardLayoutSet.onKeyboardThemeChanged()
        }
    }

    @Test fun emojiSearchShowsWholeRowsWithinTheScreenBudget() {
        assertEquals(156, emojiSearchResultsHeight(screenHeight = 950, typingHeight = 280, headerHeight = 64, rowHeight = 52))
        assertEquals(46, emojiSearchResultsHeight(screenHeight = 420, typingHeight = 160, headerHeight = 64, rowHeight = 46))
    }

    @Test fun emojiSizeDefaultIsMoreCompactAndDoesNotOverrideSavedSizing() {
        val prefs = latinIME.prefs()
        val font = Settings.PREF_EMOJI_FONT_SCALE
        val fit = Settings.PREF_EMOJI_KEY_FIT
        val oldFont = prefs.all[font] as? Float
        val oldFit = prefs.all[fit] as? Boolean
        fun emojiKeySize(): Pair<Int, Int> {
            val settings = Settings.getValues()
            KeyboardLayoutSet.onKeyboardThemeChanged()
            val keyboard = KeyboardLayoutSet.Builder(latinIME, null, null)
                .setSubtype(RichInputMethodSubtype.emojiSubtype)
                .setKeyboardGeometry(
                    ResourceUtils.getKeyboardWidth(latinIME, settings),
                    EmojiLayoutParams(latinIME.resources).emojiKeyboardHeight,
                )
                .build().getKeyboard(KeyboardElement.EMOJI_RECENTS)
            return keyboard.mMostCommonKeyWidth to keyboard.mMostCommonKeyHeight
        }
        try {
            prefs.edit(commit = true) { putFloat(font, 1f); putBoolean(fit, true) }
            val original = emojiKeySize()

            prefs.edit(commit = true) { remove(font) }
            val compact = emojiKeySize()
            assertTrue(compact.first < original.first && compact.second < original.second,
                "Default emoji cells $compact should be smaller than cells at 100% $original")

            prefs.edit(commit = true) { putFloat(font, 1.25f) }
            val larger = emojiKeySize()
            assertTrue(larger.first > original.first && larger.second > original.second,
                "Saved 125% emoji cells $larger should be bigger than cells at 100% $original")

            prefs.edit(commit = true) { putBoolean(fit, false) }
            assertEquals(original, emojiKeySize(), "With fitting disabled, scaling only changes the glyph")
        } finally {
            prefs.edit(commit = true) {
                if (oldFont == null) remove(font) else putFloat(font, oldFont)
                if (oldFit == null) remove(fit) else putBoolean(fit, oldFit)
            }
            KeyboardLayoutSet.onKeyboardThemeChanged()
        }
    }

    @Test fun holdShift() {
        touchKey(KeyCode.SHIFT, MotionEvent.ACTION_DOWN)
        assertEquals(KeyboardElement.ALPHABET_MANUAL_SHIFTED, keyboardSwitcher.keyboard?.mId?.element)
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks() // this doesn't actually wait, just results in handling the delayed message immediately
        assertEquals(KeyboardElement.ALPHABET_SHIFT_LOCKED, keyboardSwitcher.keyboard?.mId?.element)
    }

    @Test fun slidingInput() {
        touchKey(KeyCode.SHIFT, MotionEvent.ACTION_DOWN)
        touchKey('F'.code, MotionEvent.ACTION_MOVE)
        touchKey('F'.code, MotionEvent.ACTION_UP)
        assertEquals("F", ShadowInputMethodService.text)
        assertEquals(KeyboardElement.ALPHABET, keyboardSwitcher.keyboard?.mId?.element)
    }

    @Test fun endCapsLockWithShift() {
        // keyboardSwitcher.setAlphabetShiftLockedKeyboard() isn't enough because it doesn't set the fully correct state
        touchKey(KeyCode.SHIFT, MotionEvent.ACTION_DOWN)
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
        touchKey(KeyCode.SHIFT, MotionEvent.ACTION_UP)

        // need to set event time to prevent mTouchNoiseThresholdTime thing triggering (todo: should be done automatically in the test)
        touchKey(KeyCode.SHIFT, MotionEvent.ACTION_DOWN, 50L)
        touchKey(KeyCode.SHIFT, MotionEvent.ACTION_UP, 50L)
        assertEquals(KeyboardElement.ALPHABET, keyboardSwitcher.keyboard?.mId?.element)
    }

    @Test fun slidingInputFromCapsLock() {
        touchKey(KeyCode.SHIFT, MotionEvent.ACTION_DOWN)
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
        touchKey(KeyCode.SHIFT, MotionEvent.ACTION_UP)

        touchKey(KeyCode.SHIFT, MotionEvent.ACTION_DOWN, 50L)
        assertEquals(KeyboardElement.ALPHABET, keyboardSwitcher.keyboard?.mId?.element)
        touchKey('f'.code, MotionEvent.ACTION_MOVE)
        touchKey('f'.code, MotionEvent.ACTION_UP)
        assertEquals("f", ShadowInputMethodService.text)
        assertEquals(KeyboardElement.ALPHABET_SHIFT_LOCKED, keyboardSwitcher.keyboard?.mId?.element)
    }

    private fun touchKey(code: Int, action: Int, eventTime: Long = 0L) {
        val kb = keyboardSwitcher.keyboard!!
        val key = kb.getKey(code)!!
        val x = key.x + key.height / 2
        val y = key.y + key.width / 2
        val me = MotionEvent.obtain( // todo: there are many more parameters, also related to pointers
            0L,
            eventTime,
            action,
            x.toFloat(),
            y.toFloat(),
            0
        )
        keyboardSwitcher.mainKeyboardView!!.onTouchEvent(me)
    }

    @BeforeTest
    fun reset() {
        keyboardSwitcher.reloadMainKeyboard()
        ShadowInputMethodService.reset()
    }
}
