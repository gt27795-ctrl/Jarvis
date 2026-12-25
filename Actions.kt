package com.jarvis.app

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.Settings
import android.view.KeyEvent
import org.json.JSONObject
import java.time.LocalDateTime
import java.time.ZoneId

/** Выполняет команду модели. Возвращает фразу для озвучивания. */
fun execute(c: Context, name: String, a: JSONObject): String = try {
    fun go(i: Intent) = c.startActivity(i)

    when (name) {
        "set_timer" -> {
            go(
                Intent(AlarmClock.ACTION_SET_TIMER)
                    .putExtra(AlarmClock.EXTRA_LENGTH, a.getInt("seconds"))
                    .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            )
            "Запускаю таймер."
        }

        "show_timers" -> {
            go(Intent(AlarmClock.ACTION_SHOW_TIMERS))
            "Открываю таймеры, остановите нужный."
        }

        "reminder" -> {
            val t = LocalDateTime.parse(a.getString("time"))
                .atZone(ZoneId.systemDefault())
                .toInstant()
                .toEpochMilli()

            go(
                Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
                    .putExtra(CalendarContract.Events.TITLE, a.getString("title"))
                    .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, t)
            )

            "Подтвердите напоминание в календаре."
        }

        "open_app" -> {
            val q = a.getString("name").lowercase()
            val pm = c.packageManager

            val apps = pm.queryIntentActivities(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
                0
            )

            val app = apps.firstOrNull {
                it.loadLabel(pm).toString().lowercase() == q
            } ?: apps.firstOrNull {
                it.loadLabel(pm).toString().lowercase().contains(q)
            }

            if (app == null) {
                "Не нашёл приложение $q."
            } else {
                go(pm.getLaunchIntentForPackage(app.activityInfo.packageName)!!)
                "Открываю."
            }
        }

        "youtube_search" -> {
            go(
                Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse(
                        "https://www.youtube.com/results?search_query=" +
                            Uri.encode(a.getString("query"))
                    )
                )
            )
            "Ищу на YouTube."
        }

        "music" -> {
            val action = a.getString("action")

            if (action == "open") {
                go(
                    Intent.makeMainSelectorActivity(
                        Intent.ACTION_MAIN,
                        Intent.CATEGORY_APP_MUSIC
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } else {
                val key = when (action) {
                    "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
                    "previous" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
                    "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
                    else -> KeyEvent.KEYCODE_MEDIA_PLAY
                }

                val am = c.getSystemService(AudioManager::class.java)

                am.dispatchMediaKeyEvent(
                    KeyEvent(KeyEvent.ACTION_DOWN, key)
                )

                am.dispatchMediaKeyEvent(
                    KeyEvent(KeyEvent.ACTION_UP, key)
                )
            }

            "Готово."
        }

        "volume" -> {
            c.getSystemService(AudioManager::class.java)
                .adjustStreamVolume(
                    AudioManager.STREAM_MUSIC,
                    if (a.getString("direction") == "up")
                        AudioManager.ADJUST_RAISE
                    else
                        AudioManager.ADJUST_LOWER,
                    AudioManager.FLAG_SHOW_UI
                )

            "Готово."
        }

        "settings" -> {
            go(
                Intent(
                    when (a.getString("section")) {
                        "wifi" -> Settings.ACTION_WIFI_SETTINGS
                        "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
                        else -> Settings.ACTION_SETTINGS
                    }
                )
            )

            "Открываю настройки."
        }

        else -> "Эту команду я пока не умею."
    }

} catch (e: Exception) {
    "Не получилось выполнить команду на этом телефоне."
}