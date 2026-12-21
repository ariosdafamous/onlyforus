package com.example.data.music

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.example.data.Partner

/**
 * Clean foundation for future Yandex Music playlist card and in-app "Listen together" button.
 * Intentionally decoupled from UI and notifications until explicitly enabled.
 */
object YandexMusicConfig {
    const val YANDEX_MUSIC_PACKAGE = "ru.yandex.music"
    const val DEFAULT_COUPLE_PLAYLIST_ID = "1f86990f-8e33-ef68-b242-427c0e0d5f4f"
    const val DEFAULT_COUPLE_PLAYLIST_URL =
        "https://music.yandex.ru/playlists/$DEFAULT_COUPLE_PLAYLIST_ID"

    fun openInYandexMusic(context: Context, url: String = DEFAULT_COUPLE_PLAYLIST_URL) {
        val uri = Uri.parse(url)
        val appIntent = Intent(Intent.ACTION_VIEW, uri).apply {
            setPackage(YANDEX_MUSIC_PACKAGE)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(appIntent)
        } catch (_: ActivityNotFoundException) {
            val fallback = Intent(Intent.ACTION_VIEW, uri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(fallback) }
        }
    }
}

/**
 * Model reserved for syncing "Playing on Lyova's / Ulyasha's phone" with a "Listen together" action.
 */
data class SharedPlaybackState(
    val partner: Partner = Partner.LYOVA,
    val trackTitle: String = "",
    val artistName: String = "",
    val trackUrl: String = YandexMusicConfig.DEFAULT_COUPLE_PLAYLIST_URL,
    val isPlaying: Boolean = false,
    val updatedAt: Long = 0L,
)
