package ru.yamus.app.ui.common

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.StateListDrawable
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.graphics.ColorUtils
import com.bumptech.glide.load.resource.bitmap.RoundedCorners
import com.bumptech.glide.request.RequestOptions
import ru.yamus.app.R
import ru.yamus.app.core.util.dp

/**
 * Всё, что зависит от выбранного стиля, но не от палитры.
 *
 * Цвета берутся из темы (Black/Dark/Light или Material You), а геометрия
 * и подача — из стиля (Material You, Android 4 или терминал). Поэтому один
 * и тот же стиль выглядит уместно с любой темой.
 */

private val coverOptionsCache = HashMap<Int, RequestOptions>()

/** Скругление обложек. В плоских стилях обложки остаются прямыми. */
fun coverOptions(context: Context, radiusDp: Int): RequestOptions {
    val radiusPx = context.dp(if (ThemeManager.isFlat(context)) 0 else radiusDp)
    synchronized(coverOptionsCache) {
        return coverOptionsCache.getOrPut(radiusPx) {
            if (radiusPx <= 0) {
                RequestOptions()
            } else {
                RequestOptions.bitmapTransform(RoundedCorners(radiusPx))
            }
        }
    }
}

/** Аватары: в Material You круглые, в плоских стилях — квадратные. */
fun avatarOptions(context: Context): RequestOptions =
    if (ThemeManager.isFlat(context)) RequestOptions() else RequestOptions.circleCropTransform()

/**
 * Фон поля поиска и ввода. Material You — тональная пилюля, Holo —
 * подлинное подчёркивание из Android 4.x, терминал — прозрачное поле
 * с акцентной рамкой, как строка ввода в консоли.
 */
fun fieldBackground(context: Context): Drawable {
    if (ThemeManager.isHolo(context)) {
        val res = if (ThemeManager.isHoloLight(context)) {
            R.drawable.edit_text_holo_light
        } else {
            R.drawable.edit_text_holo_dark
        }
        return AppCompatResources.getDrawable(context, res)
            ?: GradientDrawable()
    }
    if (ThemeManager.isMaterialYou(context)) {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = context.dp(23).toFloat()
            setColor(ThemeManager.color(context, R.attr.yamusCardElevated))
        }
    }
    return GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        if (ThemeManager.isTerminal(context)) {
            cornerRadius = 0f
            setColor(Color.TRANSPARENT)
            setStroke(
                context.dp(1).coerceAtLeast(1),
                ThemeManager.color(context, R.attr.yamusAccent)
            )
        } else if (ThemeManager.isFlat(context)) {
            cornerRadius = 0f
            setColor(Color.TRANSPARENT)
            setStroke(
                context.dp(1).coerceAtLeast(1),
                ThemeManager.color(context, R.attr.yamusDivider)
            )
        } else {
            cornerRadius = context.dp(23).toFloat()
            setColor(ThemeManager.color(context, R.attr.yamusCard))
        }
    }
}

/** Заголовки разделов: в плоских стилях и Material You — акцентом; в плоских ещё и капсом. */
fun TextView.applySectionHeaderStyle() {
    val flat = ThemeManager.isFlat(context)
    val material = ThemeManager.isMaterialYou(context)
    isAllCaps = flat
    setTextColor(
        ThemeManager.color(
            context,
            if (flat || material) R.attr.yamusAccent else R.attr.yamusTextSub
        )
    )
    if (ThemeManager.isTerminal(context)) {
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    }
}

/**
 * Текст заголовка раздела с префиксом-приглашением в терминальном стиле.
 * В остальных стилях текст остаётся как есть.
 */
fun TextView.setSectionHeaderText(text: CharSequence) {
    this.text = if (ThemeManager.isTerminal(context)) "> $text" else text
}

fun TextView.setSectionHeaderText(resId: Int) {
    setSectionHeaderText(context.getText(resId))
}

/**
 * Приглашение терминала на главных экранах. В остальных стилях строка
 * скрыта и не занимает места.
 */
fun bindTerminalPrompt(row: View, text: TextView, promptRes: Int) {
    if (!ThemeManager.isTerminal(row.context)) {
        row.visibility = View.GONE
        return
    }
    row.visibility = View.VISIBLE
    applyTerminalTypeface(row)
    text.setText(promptRes)
}

/**
 * Моноширинный шрифт для всего поддерева. На Android 4.x встроенный
 * MONOSPACE — единственный гарантированно доступный моноширинный шрифт,
 * поэтому внешние файлы не нужны.
 */
fun applyTerminalTypeface(root: View) {
    if (!ThemeManager.isTerminal(root.context)) return
    if (root is TextView) {
        val current = root.typeface
        val style = when {
            current == null -> Typeface.NORMAL
            current.isBold -> Typeface.BOLD
            current.isItalic -> Typeface.ITALIC
            else -> Typeface.NORMAL
        }
        root.typeface = Typeface.create(Typeface.MONOSPACE, style)
        return
    }
    if (root is ViewGroup) {
        for (index in 0 until root.childCount) {
            applyTerminalTypeface(root.getChildAt(index))
        }
    }
}

/**
 * Акцентная кнопка с состоянием нажатия.
 *
 * Штатная кнопка AppCompat на Android 4.x выглядит серой независимо от
 * темы, поэтому основные действия (вход) красим вручную. В Material You
 * это пилюля, в терминальном стиле кнопка контурная, а при нажатии
 * заливается акцентом.
 */
fun accentButtonBackground(context: Context): StateListDrawable {
    val accent = ThemeManager.color(context, R.attr.yamusAccent)
    val pressed = if (ThemeManager.isHolo(context)) {
        0xFF0099CC.toInt()
    } else {
        ColorUtils.blendARGB(accent, Color.BLACK, 0.18f)
    }
    val radius = when {
        ThemeManager.isFlat(context) -> 0f
        ThemeManager.isMaterialYou(context) ->
            ThemeManager.dimension(context, R.attr.yamusCornerPill).toFloat()
        else -> context.dp(6).toFloat()
    }

    fun shape(color: Int, stroke: Int = 0): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = radius
        setColor(color)
        if (stroke != 0) setStroke(context.dp(1).coerceAtLeast(1), stroke)
    }

    return StateListDrawable().apply {
        if (ThemeManager.isTerminal(context)) {
            // В покое — контур, при нажатии — лёгкая акцентная подсветка.
            val tint = Color.argb(0x33, Color.red(accent), Color.green(accent), Color.blue(accent))
            addState(intArrayOf(android.R.attr.state_pressed), shape(tint, accent))
            addState(intArrayOf(), shape(Color.TRANSPARENT, accent))
        } else {
            addState(intArrayOf(android.R.attr.state_pressed), shape(pressed))
            addState(intArrayOf(android.R.attr.state_enabled), shape(accent))
            addState(intArrayOf(), shape(accent))
        }
    }
}

/** Цвет текста акцентной кнопки; в терминале — всегда акцент. */
fun accentButtonTextColors(context: Context): ColorStateList =
    ColorStateList.valueOf(
        ThemeManager.color(
            context,
            if (ThemeManager.isTerminal(context)) R.attr.yamusAccent else R.attr.yamusOnAccent
        )
    )

/**
 * Диалоги живут в отдельном окне и не наследуют стиль activity.
 * В Holo ставим подлинный 9-patch фон Android 4.x, в Material You —
 * большую скруглённую карточку на тональной поверхности, в терминальном
 * стиле делаем их прямоугольными, с акцентной рамкой и тем же шрифтом.
 */
fun styleTerminalDialog(dialog: android.app.Dialog) {
    val context = dialog.context
    if (ThemeManager.isHolo(context)) {
        val window = dialog.window ?: return
        val background = if (ThemeManager.isHoloLight(context)) {
            R.drawable.dialog_full_holo_light
        } else {
            R.drawable.dialog_full_holo_dark
        }
        window.setBackgroundDrawableResource(background)
        styleHoloDialogButtons(dialog, context)
        return
    }
    if (ThemeManager.isMaterialYou(context)) {
        styleMaterialYouDialog(dialog, context)
        return
    }
    if (!ThemeManager.isTerminal(context)) return
    val window = dialog.window ?: return
    val accent = ThemeManager.color(context, R.attr.yamusAccent)
    val card = ThemeManager.color(context, R.attr.yamusCardElevated)
    val background = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = 0f
        setColor(card)
        setStroke(context.dp(1).coerceAtLeast(1), accent)
    }
    window.setBackgroundDrawable(InsetDrawable(background, context.dp(16)))
    // Строки списков создаются при первой раскладке, поэтому шрифт
    // применяем после неё.
    val decor = window.decorView
    decor.post { applyTerminalTypeface(decor) }
}

/**
 * Диалог Material You: скруглённая карточка 28dp на тональной поверхности
 * с полями по краям вместо системной прямоугольной панели. Кнопки —
 * строчными буквами, как в Material 3.
 */
private fun styleMaterialYouDialog(dialog: android.app.Dialog, context: Context) {
    val window = dialog.window ?: return
    val surface = ThemeManager.color(context, R.attr.yamusDialogBg)
    val background = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = context.dp(28).toFloat()
        setColor(surface)
    }
    window.setBackgroundDrawable(
        InsetDrawable(
            background,
            context.dp(24), context.dp(16),
            context.dp(24), context.dp(16)
        )
    )
    listOf(android.R.id.button1, android.R.id.button2, android.R.id.button3).forEach { id ->
        (dialog.findViewById<Button>(id))?.isAllCaps = false
    }
}

/**
 * Нижняя панель кнопок Holo-диалога по образцу Android 4.2:
 * кнопки занимают всю ширину и делят её поровну, над ними проходит
 * тонкий разделитель, а по бокам остаются поля 8dp.
 *
 * AppCompat рисует Material-панель (кнопки справа, отступы 12/4dp),
 * поэтому раскладку панели поправляем после показа диалога.
 */
private fun styleHoloDialogButtons(dialog: android.app.Dialog, context: Context) {
    val buttonPanel = dialog.findViewById(androidx.appcompat.R.id.buttonPanel) as? ViewGroup
        ?: return
    val bar = buttonPanel.getChildAt(0) as? LinearLayout ?: return
    val buttons = listOf(
        android.R.id.button2,
        android.R.id.button3,
        android.R.id.button1
    ).mapNotNull { id ->
        (dialog.findViewById(id) as? Button)?.takeIf { it.visibility == View.VISIBLE }
    }
    if (buttons.isEmpty()) return

    val density = context.resources.displayMetrics.density
    fun dp(value: Int): Int = (value * density + 0.5f).toInt().coerceAtLeast(1)
    val dividerColor = ThemeManager.color(context, R.attr.yamusDivider)

    (bar as? androidx.appcompat.widget.ButtonBarLayout)?.setAllowStacking(false)
    bar.removeAllViews()
    if (buttons.size > 1) {
        bar.showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
        bar.dividerDrawable = HoloLineDrawable(dividerColor, dp(1), vertical = true)
        bar.dividerPadding = 0
    } else {
        bar.showDividers = LinearLayout.SHOW_DIVIDER_NONE
    }
    for (button in buttons) {
        button.minHeight = dp(48)
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        bar.addView(
            button,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
    }
    bar.setPadding(dp(8), 0, dp(8), 0)
    bar.setBackgroundDrawable(HoloLineDrawable(dividerColor, dp(1), vertical = false))
}

/** Линия-разделитель Holo: горизонтальная сверху или вертикальная по центру. */
private class HoloLineDrawable(
    private val lineColor: Int,
    private val thickness: Int,
    private val vertical: Boolean
) : Drawable() {

    private var alphaValue = 255

    override fun draw(canvas: Canvas) {
        val paint = android.graphics.Paint().apply {
            color = lineColor
            alpha = alphaValue
            style = android.graphics.Paint.Style.FILL
        }
        val bounds = bounds
        if (vertical) {
            val left = bounds.left + (bounds.width() - thickness) / 2
            canvas.drawRect(
                left.toFloat(), bounds.top.toFloat(),
                (left + thickness).toFloat(), bounds.bottom.toFloat(), paint
            )
        } else {
            canvas.drawRect(
                bounds.left.toFloat(), bounds.top.toFloat(),
                bounds.right.toFloat(), (bounds.top + thickness).toFloat(), paint
            )
        }
    }

    override fun getIntrinsicWidth(): Int = if (vertical) thickness else -1

    override fun getIntrinsicHeight(): Int = if (vertical) -1 else thickness

    override fun setAlpha(alpha: Int) {
        alphaValue = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        // Цвет линии задан темой и не тонируется.
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
