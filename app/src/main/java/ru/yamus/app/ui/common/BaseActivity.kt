package ru.yamus.app.ui.common

import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import ru.yamus.app.core.player.PlaybackManager
import ru.yamus.app.ui.player.PlayerSheet

/**
 * Базовая Activity: выставляет выбранную пользователем тему ДО super.onCreate,
 * иначе AppCompat успевает создать окно с темой по умолчанию.
 *
 * Также держит общие элементы интерфейса: выезжающий плеер и мини-плеер
 * с нижней панелью навигации.
 */
open class BaseActivity : AppCompatActivity() {

    protected var playerSheet: PlayerSheet? = null
    protected var chrome: ChromeController? = null

    /**
     * Как только начинается воспроизведение, проверяем, разрешены ли
     * уведомления: без них на Android 13+ системный плеер может не появиться
     * на экране блокировки.
     */
    private val notificationPrompt = object : PlaybackManager.Listener {
        override fun onPlaybackChanged() {
            runOnUiThread { PlaybackNotifications.ensure(this@BaseActivity) }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // apply() не только выставляет тему, но и сбрасывает кэш цветов:
        // после смены темы старые значения иначе остаются в подписях вкладок,
        // иконках и кнопках до перезапуска процесса.
        ThemeManager.apply(this)
        super.onCreate(savedInstanceState)
        applyEdgeToEdge()

        // Начиная с Android 13+, а с targetSdk 36/37 — всегда, системная
        // кнопка «назад» идёт через OnBackPressedDispatcher и больше не
        // вызывает Activity.onBackPressed(). Поэтому обрабатываем назад
        // отдельным колбэком, а не переопределением onBackPressed().
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (handleBack()) return
                isEnabled = false
                onBackPressedDispatcher.onBackPressed()
            }
        })
    }

    /** Переходы между экранами без анимации: страницы меняются мгновенно. */
    override fun startActivity(intent: Intent) {
        super.startActivity(intent)
        overridePendingTransition(0, 0)
    }

    @Suppress("NewApi")
    override fun startActivity(intent: Intent, options: Bundle?) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN) {
            super.startActivity(intent, options)
        } else {
            super.startActivity(intent)
        }
        overridePendingTransition(0, 0)
    }

    override fun finish() {
        super.finish()
        overridePendingTransition(0, 0)
    }

    /**
     * Android 15+ принудительно включает edge-to-edge. Компенсируем системные
     * отступы, чтобы тулбары и нижняя панель не заезжали под статус-бар.
     */
    private fun applyEdgeToEdge() {
        if (Build.VERSION.SDK_INT < 35) return
        try {
            WindowCompat.setDecorFitsSystemWindows(window, false)
            val content = findViewById<View>(android.R.id.content) ?: return
            ViewCompat.setOnApplyWindowInsetsListener(content) { view, insets ->
                val bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() or
                        WindowInsetsCompat.Type.displayCutout()
                )
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                insets
            }
            // В Holo под системными панелями должен быть чёрный фон, как
            // в Android 4.x (в светлой Holo окно под статус-баром светлое).
            if (ThemeManager.isHolo(this)) {
                content.setBackgroundColor(Color.BLACK)
                WindowInsetsControllerCompat(window, content).apply {
                    isAppearanceLightStatusBars = false
                    isAppearanceLightNavigationBars = false
                }
            }
            ViewCompat.requestApplyInsets(content)
        } catch (_: Exception) {
        }
    }

    protected fun installPlayerSheet() {
        // Плеер создаётся лениво, при первом открытии: инфляция его разметки
        // заметно тормозит запуск экранов на старых телефонах.
    }

    // В терминальном стиле весь текст экрана переводится на моноширинный
    // шрифт. Переопределяем setContentView, чтобы не трогать каждый экран.
    override fun setContentView(layoutResID: Int) {
        super.setContentView(layoutResID)
        applyTerminalTypeface(findViewById(android.R.id.content))
    }

    override fun setContentView(view: View) {
        super.setContentView(view)
        applyTerminalTypeface(view)
    }

    override fun setContentView(view: View, params: ViewGroup.LayoutParams) {
        super.setContentView(view, params)
        applyTerminalTypeface(view)
    }

    private fun ensurePlayerSheet(): PlayerSheet {
        playerSheet?.let { return it }
        val created = PlayerSheet(this)
        playerSheet = created
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            created.attach()
        }
        return created
    }

    protected fun installChrome(activeTab: Int, onTabSelected: (Int) -> Unit) {
        if (chrome == null) {
            chrome = ChromeController(this, activeTab, onTabSelected) { ensurePlayerSheet().open() }
        }
    }

    override fun onStart() {
        super.onStart()
        playerSheet?.attach()
        chrome?.start()
        PlaybackManager.addListener(notificationPrompt)
        if (PlaybackManager.currentTrack != null) PlaybackNotifications.ensure(this)
    }

    override fun onStop() {
        PlaybackManager.removeListener(notificationPrompt)
        chrome?.stop()
        playerSheet?.detach()
        super.onStop()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == PlaybackNotifications.REQUEST_CODE) {
            PlaybackNotifications.onPermissionResult(this)
        }
        if (requestCode == StoragePermission.REQUEST_WRITE ||
            requestCode == StoragePermission.REQUEST_READ
        ) {
            StoragePermission.onRequestPermissionsResult(
                requestCode,
                StoragePermission.isGranted(this, permissions, grantResults)
            )
        }
    }

    override fun onDestroy() {
        chrome?.stop()
        playerSheet?.destroy()
        chrome = null
        playerSheet = null
        super.onDestroy()
    }

    /** Возвращает true, если экран сам обработал системное «назад». */
    protected open fun handleBack(): Boolean {
        return playerSheet?.handleBack() == true
    }
}
