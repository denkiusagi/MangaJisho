package com.du.mangajisho.overlay

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.du.mangajisho.ui.theme.PopupPalette

/**
 * Focusable `TYPE_ACCESSIBILITY_OVERLAY` card that asks the user for a free-text
 * source while adding an Anki card (exposed to templates as `{source}`).
 *
 * Hosted by [SideTabAccessibilityService] because the popup add flow runs in
 * the service, outside any Activity. It is focusable so the soft keyboard and
 * text editing work (the debug inspector sheet uses the same technique). The
 * window is `FLAG_NOT_TOUCH_MODAL`, so touches outside the card fall through to
 * the app underneath — tapping outside dismisses the prompt (cancel).
 */
class SourcePromptView(
    context: Context,
    /**
     * Colours come from the active Material theme ([popupPalette]), so the card
     * follows Settings → Appearance instead of being a fixed dark sheet. It was
     * added after the theming pass and shipped with hard-coded `#2B2B2B`
     * surfaces, so it stayed dark on a light theme.
     */
    private val palette: PopupPalette = PopupPalette.DEFAULT
) : FrameLayout(context) {

    var onCancel: (() -> Unit)? = null

    /** Confirmed value (may be blank when the user just accepts an empty box). */
    var onSubmit: ((String) -> Unit)? = null

    private val input: EditText
    private val card: LinearLayout

    init {
        setBackgroundColor(palette.scrim)
        isClickable = true
        setOnClickListener { onCancel?.invoke() }

        card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(16f)
                setColor(palette.actionBackground)
            }
            setPadding(dp(20f).toInt(), dp(16f).toInt(), dp(20f).toInt(), dp(12f).toInt())
            isClickable = true
        }

        val title = TextView(context).apply {
            text = "Source"
            setTextColor(palette.text)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
        }
        card.addView(title)

        val subtitle = TextView(context).apply {
            text = "Stored in the {source} field"
            setTextColor(palette.hint)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(2f).toInt(), 0, dp(10f).toInt())
        }
        card.addView(subtitle)

        input = EditText(context).apply {
            setTextColor(palette.text)
            setHintTextColor(palette.hint)
            hint = "Book, chapter, episode…"
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_DONE
            isSingleLine = true
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(10f)
                setColor(palette.boxFill)
                setStroke(dp(1f).toInt(), palette.boxStroke)
            }
            setPadding(dp(12f).toInt(), dp(10f).toInt(), dp(12f).toInt(), dp(10f).toInt())
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_DONE) {
                    submit()
                    true
                } else {
                    false
                }
            }
        }
        card.addView(
            input,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        val actions = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, dp(12f).toInt(), 0, 0)
        }
        actions.addView(
            actionButton("Cancel", palette.text) { onCancel?.invoke() },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(8f).toInt() }
        )
        actions.addView(
            actionButton("Add", palette.onAccent) { submit() }.apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(20f)
                    setColor(palette.confirm)
                }
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        card.addView(actions)

        val cardParams = LayoutParams(cardWidthPx(), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.CENTER
        }
        addView(card, cardParams)
    }

    /**
     * The card was `WRAP_CONTENT`, so it shrank to the EditText's intrinsic
     * width and read as a narrow strip. A prompt you type a book/chapter title
     * into wants room, so it takes most of the screen width, clamped so it
     * still looks deliberate on a tablet or an unfolded foldable.
     */
    private fun cardWidthPx(): Int {
        val screen = resources.displayMetrics.widthPixels
        val target = (screen * WIDTH_FRACTION).toInt()
        return target.coerceIn(
            dp(MIN_WIDTH_DP).toInt(),
            dp(MAX_WIDTH_DP).toInt()
        )
    }

    /** Pre-fills the field and moves focus/IME to it. */
    fun prepare(initialValue: String) {
        input.setText(initialValue)
        input.setSelection(initialValue.length)
        input.requestFocus()
        // Some OEMs don't honour SOFT_INPUT_STATE_ALWAYS_VISIBLE alone.
        val imm = context.getSystemService(InputMethodManager::class.java)
        input.post { runCatching { imm?.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT) } }
    }

    private fun submit() {
        onSubmit?.invoke(input.text.toString())
    }

    private fun actionButton(label: String, textColor: Int, onClick: () -> Unit): TextView =
        TextView(context).apply {
            text = label
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            gravity = Gravity.CENTER
            setPadding(dp(20f).toInt(), dp(10f).toInt(), dp(20f).toInt(), dp(10f).toInt())
            isClickable = true
            setOnClickListener { onClick() }
        }

    private fun dp(value: Float): Float = value * resources.displayMetrics.density

    private companion object {
        const val WIDTH_FRACTION = 0.88f
        const val MIN_WIDTH_DP = 280f
        const val MAX_WIDTH_DP = 520f
    }
}
