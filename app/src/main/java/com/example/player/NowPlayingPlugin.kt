package com.example.player

import android.content.Context

/**
 * Встроенная копия плагина exteraGram для показа текущего трека в описании профиля.
 *
 * Исходник лежит в `assets/exteragram-plugin/` и отдаётся двумя путями:
 *  - кнопкой «Скачать плагин» в настройках «Broadcast и HTTP» (через SAF);
 *  - эндпоинтом `GET /plugin` локального HTTP-сервера ([TrackHttpServer]).
 *
 * При выдаче в исходник подставляется актуальный порт HTTP-сервера, чтобы
 * пользователю не приходилось менять его в настройках плагина вручную.
 */
object NowPlayingPlugin {

    const val FILE_NAME = "freemusical_now_playing.plugin"

    /** exteraGram распознаёт плагины по расширению `.plugin`; MIME-тип не зарегистрирован. */
    const val MIME_TYPE = "application/octet-stream"

    private const val ASSET_PATH = "exteragram-plugin/$FILE_NAME"
    private const val DEFAULT_PORT_LINE = "DEFAULT_PORT = 31414"

    /** Исходник плагина с подставленным текущим портом HTTP-сервера. */
    fun source(context: Context): String {
        val raw = context.assets.open(ASSET_PATH).bufferedReader(Charsets.UTF_8).use { it.readText() }
        val port = TrackApiConfig.httpPort(context)
        return raw.replace(DEFAULT_PORT_LINE, "DEFAULT_PORT = $port")
    }
}
