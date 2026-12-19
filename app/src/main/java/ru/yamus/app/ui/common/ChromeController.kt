package ru.yamus.app.ui.common

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import com.bumptech.glide.Glide
import kotlinx.coroutines.launch
import ru.yamus.app.R
import ru.yamus.app.core.data.LikesStore
import ru.yamus.app.core.download.OfflineLibrary
import ru.yamus.app.core.player.PlaybackManager
import ru.yamus.app.core.util.AppScope
import ru.yamus.app.core.util.artistText
import ru.yamus.app.core.util.coverUrl
import ru.yamus.app.core.util.displayTitle
import ru.yamus.app.core.util.dp
import java.io.File

/**
 * Мини-плеер и нижняя панель навигации. Одинаково работает на главной
 * и на вторичных экранах (альбом, артист, плейлист, «Мне нравится»).
 */
class ChromeController(
    private val activity: Activity,
    activeTab: Int,
    private val onTabSelected: (Int) -> Unit,
    private val onMiniClick: () -> Unit
) : PlaybackManager.Listener {

    private val miniPlayer: View? = activity.findViewById(R.id.miniPlayer)
    private val miniCover: ImageView? = activity.findViewById(R.id.miniCover)
    private val miniTitle: TextView? = activity.findViewById(R.id.miniTitle)
    private val miniArtist: TextView? = activity.findViewById(R.id.miniArtist)
    private val miniLike: IconView? = activity.findViewById(R.id.miniLike)
    private val miniPlayPause: IconView? = activity.findViewById(R.id.miniPlayPause)

    private val tabViews = arrayOfNulls<View>(3)
    private val tabIcons = arrayOfNulls<IconView>(3)
    private val tabTexts = arrayOfNulls<TextView>(3)

    private var activeTab = activeTab
    private var started = false
    private var lastTrackId: String? = null
    private var lastCoverKey: String? = null
    private var lastPlaying: Boolean? = null
    private var lastLiked: Boolean? = null

    private val likesListener: () -> Unit = { refresh() }

    /** Обложка скачанного трека извлекается из файла асинхронно. */
    private val offlineListener = object : OfflineLibrary.Listener {
        override fun onLibraryChanged() {
            activity.runOnUiThread { refresh() }
        }
    }

    init {
        tabViews[0] = activity.findViewById(R.id.tabHome)
        tabViews[1] = activity.findViewById(R.id.tabSearch)
        tabViews[2] = activity.findViewById(R.id.tabMe)
        tabIcons[0] = activity.findViewById(R.id.tabHomeIcon)
        tabIcons[1] = activity.findViewById(R.id.tabSearchIcon)
        tabIcons[2] = activity.findViewById(R.id.tabMeIcon)
        tabTexts[0] = activity.findViewById(R.id.tabHomeText)
        tabTexts[1] = activity.findViewById(R.id.tabSearchText)
        tabTexts[2] = activity.findViewById(R.id.tabMeText)

        miniPlayer?.setOnClickListener { onMiniClick() }
        miniPlayPause?.setOnClickListener { PlaybackManager.toggle() }
        miniLike?.setOnClickListener {
            val track = PlaybackManager.currentTrack ?: return@setOnClickListener
            AppScope.launch { LikesStore.toggle(track) }
        }
        for (i in tabViews.indices) {
            tabViews[i]?.setOnClickListener { onTabSelected(i) }
        }
        updateTabs()
    }

    fun setActiveTab(index: Int) {
        activeTab = index
        updateTabs()
    }

    fun start() {
        if (started) return
        started = true
        PlaybackManager.addListener(this)
        LikesStore.addListener(likesListener)
        OfflineLibrary.addListener(offlineListener)
        refresh()
    }

    fun stop() {
        if (!started) return
        started = false
        PlaybackManager.removeListener(this)
        LikesStore.removeListener(likesListener)
        OfflineLibrary.removeListener(offlineListener)
    }

    override fun onPlaybackChanged() {
        activity.runOnUiThread { refresh() }
    }

    private fun updateTabs() {
        val accent = ThemeManager.color(activity, R.attr.yamusAccent)
        val inactive = ThemeManager.color(activity, R.attr.yamusTextSub)
        val caps = ThemeManager.isTerminal(activity) || ThemeManager.isHolo(activity)
        val material = ThemeManager.isMaterialYou(activity)
        val pillColor = if (material) {
            ThemeManager.color(activity, R.attr.yamusCardElevated)
        } else {
            0
        }
        val pillWidth = activity.dp(56)
        val pillHeight = activity.dp(32)
        val pillPadH = activity.dp(16)
        val pillPadV = activity.dp(4)
        for (i in tabViews.indices) {
            val selected = i == activeTab
            val color = if (selected) accent else inactive
            val icon = tabIcons[i]
            if (icon != null) {
                icon.setTintColor(color)
                if (material) {
                    // Material You: активная вкладка лежит на тональной
                    // пилюле, как индикатор в нижней навигации Material 3.
                    val params = icon.layoutParams
                    if (params.width != pillWidth || params.height != pillHeight) {
                        params.width = pillWidth
                        params.height = pillHeight
                        icon.layoutParams = params
                    }
                    icon.setBackgroundCompat(GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = pillHeight / 2f
                        setColor(if (selected) pillColor else Color.TRANSPARENT)
                    })
                    // Установка фона на старых версиях Android сбрасывает padding.
                    icon.setPadding(pillPadH, pillPadV, pillPadH, pillPadV)
                }
            }
            tabTexts[i]?.apply {
                setTextColor(color)
                isAllCaps = caps
                if (material) {
                    setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
                }
            }
        }
    }

    private fun refresh() {
        val player = miniPlayer ?: return
        val track = PlaybackManager.currentTrack
        if (track == null) {
            player.visibility = View.GONE
            lastTrackId = null
            lastCoverKey = null
            lastPlaying = null
            lastLiked = null
            return
        }
        player.visibility = View.VISIBLE

        if (lastTrackId != track.id) {
            lastTrackId = track.id
            miniTitle?.text = track.displayTitle()
            miniArtist?.text = track.artistText()
        }

        // У скачанного трека обложка встроена в файл и может появиться
        // позже (извлекается из тега). Сначала показываем сетевую, затем
        // подменяем её локальной, когда OfflineLibrary её подготовит.
        val offlineCover = OfflineLibrary.coverModel(activity, track) as? File
        val url = track.coverUrl(200)
        val coverKey = offlineCover?.absolutePath ?: url
        if (lastCoverKey != coverKey) {
            lastCoverKey = coverKey
            miniCover?.let {
                Glide.with(activity)
                    .load(offlineCover ?: url)
                    .apply(
                        coverOptions(
                            activity,
                            if (ThemeManager.isMaterialYou(activity)) 10 else 6
                        )
                    )
                    .into(it)
            }
        }

        val playing = PlaybackManager.isPlaying
        if (lastPlaying != playing) {
            lastPlaying = playing
            miniPlayPause?.setImageResource(
                if (playing) R.drawable.ic_pause else R.drawable.ic_play
            )
            miniPlayPause?.contentDescription = activity.getString(
                if (playing) R.string.pause else R.string.play
            )
        }

        val liked = LikesStore.isLiked(track.id)
        if (lastLiked != liked) {
            lastLiked = liked
            miniLike?.setImageResource(
                if (liked) R.drawable.ic_heart else R.drawable.ic_heart_outline
            )
            miniLike?.setTintColor(
                ThemeManager.color(
                    activity,
                    if (liked) R.attr.yamusAccent else R.attr.yamusTextSub
                )
            )
            miniLike?.contentDescription = activity.getString(
                if (liked) R.string.track_unlike else R.string.track_like
            )
        }
    }
}
