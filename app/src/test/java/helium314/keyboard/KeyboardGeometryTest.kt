package helium314.keyboard

import androidx.core.content.edit
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.settings.createPrefKeyForBooleanSettings
import helium314.keyboard.latin.utils.prefs
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
class KeyboardGeometryTest {
    @Test fun keyboardGeometryDefaultsAlignWithAndroidAndRespectOverrides() {
        val prefs = RuntimeEnvironment.getApplication().prefs()
        val heightKey = createPrefKeyForBooleanSettings(Settings.PREF_KEYBOARD_HEIGHT_SCALE_PREFIX, 0, 2)
        val bottomKey = createPrefKeyForBooleanSettings(Settings.PREF_BOTTOM_PADDING_SCALE_PREFIX, 0, 2)
        val sideKey = createPrefKeyForBooleanSettings(Settings.PREF_SIDE_PADDING_SCALE_PREFIX, 0, 3)
        val oldHeight = prefs.all[heightKey] as? Float
        val oldBottom = prefs.all[bottomKey] as? Float
        val oldSide = prefs.all[sideKey] as? Float
        try {
            prefs.edit(commit = true) {
                remove(heightKey)
                remove(bottomKey)
                remove(sideKey)
            }
            assertEquals(0.94f, Settings.readHeightScale(prefs, false, false))
            assertEquals(0f, Settings.readBottomPaddingScale(prefs, false, false))
            assertEquals(0f, Settings.readBottomPaddingScale(prefs, true, true))
            assertEquals(0.07f, Settings.readSidePaddingScale(prefs, false, false, false))

            prefs.edit(commit = true) {
                putFloat(heightKey, 1.1f)
                putFloat(bottomKey, 0.5f)
                putFloat(sideKey, 0.25f)
            }
            assertEquals(1.1f, Settings.readHeightScale(prefs, false, false))
            assertEquals(0.5f, Settings.readBottomPaddingScale(prefs, false, false))
            assertEquals(0.25f, Settings.readSidePaddingScale(prefs, false, false, false))
        } finally {
            prefs.edit(commit = true) {
                if (oldHeight == null) remove(heightKey) else putFloat(heightKey, oldHeight)
                if (oldBottom == null) remove(bottomKey) else putFloat(bottomKey, oldBottom)
                if (oldSide == null) remove(sideKey) else putFloat(sideKey, oldSide)
            }
        }
    }
}
