package ru.yamus.app.ui.common

import android.app.Activity
import android.content.Context
import android.util.TypedValue
import androidx.core.content.ContextCompat
import ru.yamus.app.R
import ru.yamus.app.core.auth.TokenStorage

object ThemeManager {

    /**
     * Цвета и размеры темы не меняются до пересоздания activity — кэшируем
     * разбор атрибутов. Тема выбирается по паре «стиль + палитра», поэтому
     * смена стиля или темы тоже сбрасывает кэш.
     */
    private val colors = HashMap<Int, Int>()
    private val dimensions = HashMap<Int, Int>()
    private var cachedTheme = 0

    fun themeRes(context: Context): Int {
        return when (TokenStorage.style) {
            TokenStorage.STYLE_HOLO -> if (TokenStorage.holoTheme == TokenStorage.HOLO_THEME_LIGHT) {
                R.style.Theme_YaMus_Holo_Light
            } else {
                R.style.Theme_YaMus_Holo_Dark
            }
            TokenStorage.STYLE_TERMINAL -> when (TokenStorage.theme) {
                TokenStorage.THEME_BLACK -> R.style.Theme_YaMus_Black_Terminal
                TokenStorage.THEME_LIGHT -> R.style.Theme_YaMus_Light_Terminal
                else -> R.style.Theme_YaMus_Dark_Terminal
            }
            TokenStorage.STYLE_MODERN -> when (TokenStorage.theme) {
                TokenStorage.THEME_BLACK -> R.style.Theme_YaMus_My_Black
                TokenStorage.THEME_LIGHT -> R.style.Theme_YaMus_My_Light
                else -> R.style.Theme_YaMus_My_Dark
            }
            else -> when (TokenStorage.theme) {
                TokenStorage.THEME_BLACK -> R.style.Theme_YaMus_Black
                TokenStorage.THEME_LIGHT -> R.style.Theme_YaMus_Light
                else -> R.style.Theme_YaMus_Dark
            }
        }
    }

    fun apply(activity: Activity) {
        val theme = themeRes(activity)
        synchronized(colors) {
            if (theme != cachedTheme) {
                colors.clear()
                dimensions.clear()
                cachedTheme = theme
            }
        }
        activity.setTheme(theme)
    }

    /** Стиль Holo из Android 4.x (с собственной чёрной или белой темой). */
    fun isHolo(context: Context): Boolean = TokenStorage.style == TokenStorage.STYLE_HOLO

    fun isHoloLight(context: Context): Boolean =
        TokenStorage.style == TokenStorage.STYLE_HOLO &&
            TokenStorage.holoTheme == TokenStorage.HOLO_THEME_LIGHT

    /** Плоский стиль: прямые углы, без теней (Holo и терминал). */
    fun isFlat(context: Context): Boolean = isHolo(context) || isTerminal(context)

    /** Псевдотерминал: моноширинный шрифт, приглашение, рамки. */
    fun isTerminal(context: Context): Boolean = TokenStorage.style == TokenStorage.STYLE_TERMINAL

    /**
     * Material You (бывший стиль «Современный»): тональные поверхности,
     * крупные скругления, пилюли. На Android 12+ — динамические цвета обоев.
     */
    fun isMaterialYou(context: Context): Boolean = TokenStorage.style == TokenStorage.STYLE_MODERN

    fun color(context: Context, attr: Int): Int {
        synchronized(colors) { colors[attr]?.let { return it } }
        val value = TypedValue()
        context.theme.resolveAttribute(attr, value, true)
        val result = if (value.resourceId != 0) {
            ContextCompat.getColor(context, value.resourceId)
        } else {
            value.data
        }
        synchronized(colors) { colors[attr] = result }
        return result
    }

    fun dimension(context: Context, attr: Int): Int {
        synchronized(dimensions) { dimensions[attr]?.let { return it } }
        val value = TypedValue()
        context.theme.resolveAttribute(attr, value, true)
        val result = if (value.resourceId != 0) {
            context.resources.getDimensionPixelSize(value.resourceId)
        } else {
            TypedValue.complexToDimensionPixelSize(value.data, context.resources.displayMetrics)
        }
        synchronized(dimensions) { dimensions[attr] = result }
        return result
    }

    /** Целое значение атрибута (например, радиус обложки в dp). */
    fun integer(context: Context, attr: Int): Int {
        val value = TypedValue()
        context.theme.resolveAttribute(attr, value, true)
        return if (value.resourceId != 0) {
            context.resources.getInteger(value.resourceId)
        } else {
            value.data
        }
    }

    fun bool(context: Context, attr: Int): Boolean {
        val value = TypedValue()
        context.theme.resolveAttribute(attr, value, true)
        return value.data != 0
    }
}
