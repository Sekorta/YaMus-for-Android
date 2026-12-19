package ru.yamus.app.ui.common

import android.content.Context
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.View
import ru.yamus.app.R
import ru.yamus.app.core.util.dp

/** View.setBackground появился только в API 16, а приложение работает с API 14. */
fun View.setBackgroundCompat(drawable: Drawable) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN) {
        background = drawable
    } else {
        @Suppress("DEPRECATION")
        setBackgroundDrawable(drawable)
    }
}

/**
 * Фон для круглых (в Material You и бывшем «Современном») элементов:
 * кнопка play, аватары.
 *
 * CardView на Android 4.x добавляет внутренние отступы под тень и из-за
 * большого cardCornerRadius заметно раздувает размеры, поэтому такие
 * элементы рисуем обычным GradientDrawable. В стиле Android 4 и терминале
 * фигура становится прямоугольной — по радиусу из темы.
 */
fun View.setCircleBackground(context: Context, colorAttr: Int) {
    val drawable = GradientDrawable().apply {
        if (ThemeManager.isFlat(context)) {
            shape = GradientDrawable.RECTANGLE
            cornerRadius =
                ThemeManager.dimension(context, R.attr.yamusCornerSmall).toFloat()
        } else {
            shape = GradientDrawable.OVAL
        }
        setColor(ThemeManager.color(context, colorAttr))
    }
    setBackgroundCompat(drawable)
}

/** Скруглённый квадрат Material You: кнопка play в форме FAB. */
fun View.setRoundedBackground(context: Context, colorAttr: Int, radiusDp: Int) {
    val drawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = context.dp(radiusDp).toFloat()
        setColor(ThemeManager.color(context, colorAttr))
    }
    setBackgroundCompat(drawable)
}
