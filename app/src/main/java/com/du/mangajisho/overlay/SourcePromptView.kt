package com.du.mangajisho.overlay

import android.content.Context
import android.graphics.Color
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
class SourcePromptView(context: Context) : FrameLayout(context) {

    var onCancel: (() -> Unit)? = null

    /** Confirmed value (may be blank when the user just accepts an empty box). */
    var onSubmit: ((String) -> Unit)? = null

    private val input: EditText
    private val card: LinearLayout

    init {
        setBackgroundColor(0x66000000.toInt())
        isClickable = true
        setOnClickListener { onCancel?.invoke() }

        card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(16f)
                setColor(Color.parseColor("#2B2B2B"))
            }
            setPadding(dp(20f).toInt(), dp(16f).toInt(), dp(20f).toInt(), dp(12f).toInt())
            isClickable = true
        }

        val title = TextView(context).apply {
            text = "Source"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
        }
        card.addView(title)

        val subtitle = TextView(context).apply {
            text = "Stored in the {source} field"
            setTextColor(Color.parseColor("#B0B0B0"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(2f).toInt(), 0, dp(10f).toInt())
        }
        card.addView(subtitle)

        input = EditText(context).apply {
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#808080"))
            hint = "Book, chapter, episode…"
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_DONE
            isSingleLine = true
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(10f)
                setColor(Color.parseColor("#1E1E1E"))
                setStroke(dp(1f).toInt(), Color.parseColor("#555555"))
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
            actionButton("Cancel") { onCancel?.invoke() },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(8f).toInt() }
        )
        actions.addView(
            actionButton("Add") { submit() }.apply {
                setTextColor(Color.parseColor("#0B0B0B"))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(20f)
                    setColor(Color.parseColor("#B6E3B0"))
                }
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        card.addView(actions)

        val cardParams = LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = Gravity.CENTER
        }
        addView(card, cardParams)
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

    private fun actionButton(label: String, onClick: () -> Unit): TextView =
        TextView(context).apply {
            text = label
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            gravity = Gravity.CENTER
            setPadding(dp(20f).toInt(), dp(10f).toInt(), dp(20f).toInt(), dp(10f).toInt())
            isClickable = true
            setOnClickListener { onClick() }
        }

    private fun dp(value: Float): Float = value * resources.displayMetrics.density
}
