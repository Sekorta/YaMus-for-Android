package ru.yamus.app.core.player

import android.content.Context
import android.content.SharedPreferences
import android.os.Build

/**
 * Запоминает, что на этой прошивке FLAC в MP4 не играет потоком.
 *
 * Например, MIUI отправляет `flac-mp4` в NuPlayer offload, и MediaPlayer
 * обрывает трек через несколько секунд. После первого такого обрыва
 * следующие `flac-mp4` сразу скачиваются в локальный `.flac`.
 *
 * Привязка к `Build.FINGERPRINT`: после обновления прошивки проверка
 * повторится заново.
 */
internal object FlacMp4Compatibility {

    private const val PREFS = "yamus_prefs"
    private const val KEY_LOCAL_ONLY_FINGERPRINT = "flac_mp4_local_fingerprint"

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun needsLocal(context: Context?): Boolean {
        if (context == null) return false
        val fingerprint = Build.FINGERPRINT
        if (fingerprint.isNullOrEmpty()) return false
        return prefs(context).getString(KEY_LOCAL_ONLY_FINGERPRINT, null) == fingerprint
    }

    fun markNeedsLocal(context: Context?) {
        if (context == null) return
        val fingerprint = Build.FINGERPRINT
        if (fingerprint.isNullOrEmpty()) return
        prefs(context).edit().putString(KEY_LOCAL_ONLY_FINGERPRINT, fingerprint).apply()
    }
}
