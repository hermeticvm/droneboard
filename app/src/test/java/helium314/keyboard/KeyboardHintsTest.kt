package helium314.keyboard

import androidx.core.content.edit
import helium314.keyboard.keyboard.KeyboardElement
import helium314.keyboard.keyboard.KeyboardLayoutSet
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.RichInputMethodSubtype
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.SubtypeUtilsAdditional
import helium314.keyboard.latin.utils.prefs
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import org.robolectric.shadows.ShadowLooper
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(shadows = [
    ShadowInputMethodService::class,
    ShadowLooper::class,
])
class KeyboardHintsTest {
    private val latinIME = Robolectric.setupService(LatinIME::class.java)
    private val keyboardSwitcher = KeyboardSwitcher.getInstance()

    init {
        ShadowLog.setupLogging()
        ShadowLog.stream = System.out
        keyboardSwitcher.onCreateInputView(latinIME, true)
        keyboardSwitcher.reloadMainKeyboard()
    }

    @Test fun secondaryHintsAreHiddenByDefaultAndToggleRestoresThem() {
        val prefs = latinIME.prefs()
        val key = Settings.PREF_SHOW_SECONDARY_CHARACTERS
        val old = prefs.all[key] as? Boolean
        try {
            prefs.edit(commit = true) { remove(key) }
            keyboardSwitcher.reloadMainKeyboard()
            val keyboard = keyboardSwitcher.keyboard!!
            val q = keyboard.getKey('q'.code) ?: keyboard.getKey('Q'.code)
            assertNotNull(q)
            assertEquals("1", q.getHintLabel())
            val a = keyboard.getKey('a'.code) ?: keyboard.getKey('A'.code)
            assertNotNull(a)
            assertNull(a.getHintLabel())

            prefs.edit(commit = true) { putBoolean(key, true) }
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
            assertTrue(Settings.getValues().mShowSecondaryCharacters)
            KeyboardLayoutSet.onKeyboardThemeChanged()
            keyboardSwitcher.reloadMainKeyboard()
            val withHints = keyboardSwitcher.keyboard!!
            val aWithHint = withHints.getKey('a'.code) ?: withHints.getKey('A'.code)
            assertNotNull(aWithHint?.getHintLabel())
        } finally {
            prefs.edit(commit = true) {
                if (old == null) remove(key) else putBoolean(key, old)
            }
            KeyboardLayoutSet.onKeyboardThemeChanged()
            keyboardSwitcher.reloadMainKeyboard()
        }
    }

    @Test fun builtInNumberLayoutsKeepNumberHints() {
        val prefs = latinIME.prefs()
        val key = Settings.PREF_SHOW_SECONDARY_CHARACTERS
        val old = prefs.all[key] as? Boolean
        try {
            prefs.edit(commit = true) { remove(key) }
            KeyboardLayoutSet.onKeyboardThemeChanged()
            val subtype = RichInputMethodSubtype.get(
                SubtypeUtilsAdditional.createDefaultSubtype(Locale.forLanguageTag("th"))
            )
            val keyboard = KeyboardLayoutSet.Builder(latinIME, null, null)
                .setSubtype(subtype)
                .setKeyboardGeometry(1000, 600)
                .build()
                .getKeyboard(KeyboardElement.ALPHABET)
            val slash = keyboard.getKey('/'.code)
            assertNotNull(slash)
            assertEquals("1", slash.getHintLabel())
        } finally {
            prefs.edit(commit = true) {
                if (old == null) remove(key) else putBoolean(key, old)
            }
            KeyboardLayoutSet.onKeyboardThemeChanged()
            keyboardSwitcher.reloadMainKeyboard()
        }
    }
}
