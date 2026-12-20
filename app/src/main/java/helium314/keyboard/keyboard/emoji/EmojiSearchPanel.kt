// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.keyboard.emoji

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import helium314.keyboard.event.HapticEvent
import helium314.keyboard.keyboard.Key
import helium314.keyboard.keyboard.KeyboardElement
import helium314.keyboard.keyboard.KeyboardLayoutSet
import helium314.keyboard.keyboard.internal.KeyboardBuilder
import helium314.keyboard.keyboard.internal.KeyboardParams
import helium314.keyboard.keyboard.internal.keyboard_parser.EMOJI_HINT_LABEL
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.keyboard.internal.keyboard_parser.getCode
import helium314.keyboard.keyboard.internal.keyboard_parser.getEmojiDefaultVersion
import helium314.keyboard.keyboard.internal.keyboard_parser.getEmojiKeyDimensions
import helium314.keyboard.keyboard.internal.keyboard_parser.getEmojiPopupSpec
import helium314.keyboard.keyboard.internal.keyboard_parser.loadEmojiDefaultVersionsAndPopupSpecs
import helium314.keyboard.latin.AudioAndHapticFeedbackManager
import helium314.keyboard.latin.R
import helium314.keyboard.latin.RichInputMethodManager
import helium314.keyboard.latin.RichInputMethodSubtype
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.ResourceUtils
import helium314.keyboard.latin.utils.dpToPx
import helium314.keyboard.latin.utils.prefs
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Droneboard: owned by the IME view; the query never becomes the host app's input connection. */
internal class EmojiSearchPanel(
    context: Context,
    private val onDismiss: () -> Unit,
    private val onSelect: (String) -> Unit,
    private val describeEmoji: (String) -> String?,
) : LinearLayout(context), EmojiViewCallback {
    private val colors = Settings.getValues().mColors
    private val searchTextColor = colors.get(ColorType.EMOJI_SEARCH_TEXT)
    private val container = colors.get(ColorType.EMOJI_SEARCH_BACKGROUND)
    private val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    private val engine = EmojiSearchEngine()
    private val locales = (listOf(RichInputMethodManager.getInstance().currentSubtype.locale) +
        Settings.getValues().mSecondaryLocales + Locale.ENGLISH).distinctBy { it.language }
    private val documents = scope.async(Dispatchers.IO) { EmojiSearchDocuments.documentsFor(context, locales) }
    private var searchJob: Job? = null
    private val keyCache = HashMap<String, Key>()
    private val query = EditText(context)
    private val noMatches = TextView(context)
    private val gridView = EmojiPageKeyboardView(context, null)
    private val scrollView = ScrollView(context)
    private val grid: DynamicGridKeyboard
    private val keyParams: KeyboardParams
    private val keyWidth: Float
    private val keyHeight: Float
    private var disposed = false

    init {
        orientation = VERTICAL
        setBackgroundColor(colors.get(ColorType.MAIN_BACKGROUND))
        val row = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(PILL_MARGIN_DP), 0, px(PILL_MARGIN_DP), 0)
        }
        val pill = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBackground(container)
        }
        pill.addView(iconButton(R.drawable.ic_arrow_back, R.string.spoken_description_action_previous, onDismiss),
            LayoutParams(px(48), LayoutParams.MATCH_PARENT))
        query.apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setSingleLine()
            showSoftInputOnFocus = false
            setBackgroundColor(Color.TRANSPARENT)
            setPadding(0, 0, 0, 0)
            setTextColor(searchTextColor)
            setHintTextColor(ColorUtils.blendARGB(container, searchTextColor, 0.72f))
            setHighlightColor(ColorUtils.setAlphaComponent(searchTextColor, 80))
            setHint(R.string.emoji_search_title)
            textSize = 16f
        }
        pill.addView(query, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        val clear = iconButton(R.drawable.ic_close, R.string.emoji_search_clear) { query.text.clear() }
        pill.addView(clear, LayoutParams(px(48), LayoutParams.MATCH_PARENT))
        row.addView(pill, LayoutParams(LayoutParams.MATCH_PARENT, px(PILL_HEIGHT_DP)))
        val headerHeight = px(HEADER_HEIGHT_DP)
        addView(row, LayoutParams(LayoutParams.MATCH_PARENT, headerHeight))

        val keyboardWidth = ResourceUtils.getKeyboardWidth(context, Settings.getValues())
        val template = KeyboardLayoutSet.Builder(context, null, null).setSubtype(RichInputMethodSubtype.emojiSubtype)
            .setKeyboardGeometry(keyboardWidth, EmojiLayoutParams(resources).emojiKeyboardHeight).build()
            .getKeyboard(KeyboardElement.EMOJI_RECENTS)
        grid = DynamicGridKeyboard.ofKeyCount(context.prefs(), template, 40, false, keyboardWidth)
        val builder = KeyboardBuilder(context, KeyboardParams())
        builder.load(grid.mId)
        keyParams = builder.mParams
        val (width, height) = getEmojiKeyDimensions(keyParams, context)
        keyWidth = width
        keyHeight = height
        loadEmojiDefaultVersionsAndPopupSpecs(context)
        gridView.setKeyboard(grid)
        gridView.setEmojiViewCallback(this)
        scrollView.isVerticalScrollBarEnabled = false
        scrollView.addView(gridView, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        val results = FrameLayout(context)
        results.addView(scrollView, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        noMatches.setText(R.string.emoji_search_no_matches)
        noMatches.setTextColor(searchTextColor)
        noMatches.gravity = Gravity.CENTER
        noMatches.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        results.addView(noMatches, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        val screenHeight = px(resources.configuration.screenHeightDp)
        val typingHeight = ResourceUtils.getKeyboardHeight(resources, Settings.getValues())
        val resultsHeight = emojiSearchResultsHeight(screenHeight, typingHeight, headerHeight, grid.rowHeight)
        addView(results, LayoutParams(LayoutParams.MATCH_PARENT, resultsHeight))
        query.doAfterTextChanged {
            clear.isInvisible = it.isNullOrEmpty()
            search(it.toString())
        }
        clear.isInvisible = true
        search("")
    }

    fun focusQuery() { query.requestFocus() }

    fun dispose() {
        if (disposed) return
        disposed = true
        scope.cancel()
        gridView.cancelPendingInput()
    }

    fun insertText(text: CharSequence) {
        val (start, end) = selection()
        query.text.replace(start, end, text)
        query.setSelection((start + text.length).coerceAtMost(query.length()))
    }

    fun delete() {
        val (start, end) = selection()
        if (start != end) query.text.delete(start, end)
        else if (start > 0) query.text.delete(Character.offsetByCodePoints(query.text, start, -1), start)
    }

    fun submit() {
        if (query.text.isNotBlank()) grid.sortedKeys.firstOrNull()?.let { onReleaseKey(it) }
    }

    fun onHardwareKey(event: KeyEvent): Boolean {
        val down = event.action == KeyEvent.ACTION_DOWN
        when (event.keyCode) {
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> if (!down) onDismiss()
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> if (!down) submit()
            KeyEvent.KEYCODE_DEL -> if (down) delete()
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_MOVE_HOME, KeyEvent.KEYCODE_MOVE_END, KeyEvent.KEYCODE_FORWARD_DEL -> {
                if (down) query.onKeyDown(event.keyCode, event)
            }
            else -> {
                val code = event.unicodeChar
                if (!event.isPrintingKey && code <= 0) return false
                if (down && code > 0 && !Character.isISOControl(code)) insertText(String(Character.toChars(code)))
            }
        }
        return true
    }

    override fun onPressKey(key: Key) {
        if (disposed) return
        AudioAndHapticFeedbackManager.getInstance().performHapticAndAudioFeedback(key.code, this, HapticEvent.KEY_PRESS)
    }

    override fun onReleaseKey(key: Key) {
        if (disposed) return
        val emoji = if (key.code == KeyCode.MULTIPLE_CODE_POINTS) key.getOutputText() else Character.toString(key.code)
        if (emoji != null) onSelect(emoji)
    }

    override fun getDescription(emoji: String): String? = describeEmoji(emoji)
    override fun onRemoveRecentsKey(key: Key?) = Unit

    private fun search(text: String) {
        searchJob?.cancel()
        if (text.isBlank()) {
            render(RecentEmojis.get(), false)
            return
        }
        searchJob = scope.launch {
            val index = try {
                documents.await()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                return@launch
            }
            val recent = RecentEmojis.get()
            val matches = withContext(Dispatchers.Default) { engine.search(index, text, recentEmojis = recent) }
            render(matches, true)
        }
    }

    private fun render(emojis: List<String>, showEmpty: Boolean) {
        val shown = emojis.map(::getEmojiDefaultVersion)
            .filterNot(SupportedEmojis::isUnsupported).distinct().take(40)
        if (shown.isNotEmpty() || grid.sortedKeys.isNotEmpty()) {
            val keys = shown.map { emoji ->
                keyCache.getOrPut(emoji) {
                    val popupSpec = getEmojiPopupSpec(emoji)
                    val params = Key.KeyParams(emoji, emoji.getCode(), if (popupSpec != null) EMOJI_HINT_LABEL else null, popupSpec,
                        Key.LABEL_FLAGS_FONT_NORMAL, keyParams)
                    params.mAbsoluteWidth = keyWidth
                    params.mAbsoluteHeight = keyHeight
                    params.createKey()
                }
            }
            grid.setKeysLast(keys)
            gridView.invalidateAllKeys()
            gridView.requestLayout()
            gridView.setKeyboard(grid)
            scrollView.scrollTo(0, 0)
        }
        scrollView.isVisible = shown.isNotEmpty()
        noMatches.isVisible = showEmpty && shown.isEmpty()
    }

    private fun selection(): Pair<Int, Int> {
        val start = query.selectionStart.takeIf { it >= 0 } ?: query.length()
        val end = query.selectionEnd.takeIf { it >= 0 } ?: start
        return minOf(start, end) to maxOf(start, end)
    }

    private fun iconButton(icon: Int, label: Int, action: () -> Unit) = ImageButton(context).apply {
        background = null
        setImageResource(icon)
        imageTintList = ColorStateList.valueOf(searchTextColor)
        contentDescription = context.getString(label)
        setOnClickListener { action() }
    }

    private fun px(dp: Int) = dp.dpToPx(resources)

    companion object {
        const val PILL_MARGIN_DP = 8
        const val PILL_HEIGHT_DP = 52
        private const val HEADER_HEIGHT_DP = 64

        private fun roundedBackground(color: Int) = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 1000f
            setColor(color)
        }

        @JvmStatic
        fun browseButton(context: Context, onClick: OnClickListener) = TextView(context).apply {
            val colors = Settings.getValues().mColors
            val foreground = colors.get(ColorType.EMOJI_SEARCH_TEXT)
            val padding = 12.dpToPx(resources)
            gravity = Gravity.CENTER_VERTICAL
            ellipsize = TextUtils.TruncateAt.END
            setSingleLine()
            setText(R.string.emoji_search_title)
            textSize = 16f
            setTextColor(foreground)
            contentDescription = context.getString(R.string.emoji_search_title)
            compoundDrawableTintList = ColorStateList.valueOf(foreground)
            setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.sym_keyboard_search_lxx, 0, 0, 0)
            compoundDrawablePadding = padding
            setPaddingRelative(padding, 0, padding, 0)
            background = roundedBackground(colors.get(ColorType.EMOJI_SEARCH_BACKGROUND))
            setOnClickListener(onClick)
        }
    }
}
