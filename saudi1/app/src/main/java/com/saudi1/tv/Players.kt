package com.saudi1.tv

import android.content.Context
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory

/** One way to make a player everywhere: the TV's own decoders first, and the built-in FFmpeg sound decoders
 *  (AC3, E-AC3, MP2, DTS...) when the TV has none, so channels with that sound are not silent. */
object Players {
    fun make(ctx: Context, live: Boolean, seekMs: Long = 10_000, audioFocus: Boolean = true, maxHd: Boolean = false,
             offAir: Boolean = false, noEffects: Boolean = false,
             listen: androidx.media3.exoplayer.audio.TeeAudioProcessor.AudioBufferSink? = null,
             early: () -> Boolean = { false }): ExoPlayer {
        // the picture decoder: the TV's chip (Hardware, fast, the default) or the software one, chosen in the player
        // (Options › Decoder) for a channel or film the chip shows badly; the other one stays as the fallback
        val selector = androidx.media3.exoplayer.mediacodec.MediaCodecSelector { mime, secure, tunneling ->
            val list = androidx.media3.exoplayer.mediacodec.MediaCodecUtil.getDecoderInfos(mime, secure, tunneling)
            if (mime.startsWith("video/") && softwareVideo) list.sortedBy { it.hardwareAccelerated } else list
        }
        // listen (episodes of a series only, IntroPrint): the same sound output as always, with a listener that is
        // handed a read-only look at the sound on its way to the speakers; every other player is made as before
        // Audio sync (owner, 16 Dec 2026): the sound's clock is moved by Players.syncMs, so the picture follows it
        // earlier or later (± 1 s); 0 = the sound exactly as the player made it before
        val renderers = (object : DefaultRenderersFactory(ctx) {
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): androidx.media3.exoplayer.audio.AudioSink? {
                val base = androidx.media3.exoplayer.audio.DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(enableFloatOutput).setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .apply { if (listen != null) setAudioProcessors(arrayOf(androidx.media3.exoplayer.audio.TeeAudioProcessor(listen))) }.build()
                return object : androidx.media3.exoplayer.audio.ForwardingAudioSink(base) {
                    override fun getCurrentPositionUs(sourceEnded: Boolean): Long {
                        val t = super.getCurrentPositionUs(sourceEnded)
                        val off = syncMs
                        return if (t == androidx.media3.exoplayer.audio.AudioSink.CURRENT_POSITION_NOT_SET || off == 0) t else (t - off * 1000L).coerceAtLeast(0)
                    }
                }
            }
        })
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
            .setEnableDecoderFallback(true)
            .setMediaCodecSelector(selector)
        val b = ExoPlayer.Builder(ctx, renderers)
            .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(ctx, OkHttpDataSource.Factory(App.http.newBuilder().apply { if (offAir) addInterceptor(OffAir.interceptor) }.addInterceptor(Relay.interceptor).build())))
                // the provider's off-air file is not asked for again 3 times (that took 6 s): the switch comes at once
                .apply { if (offAir) setLoadErrorHandlingPolicy(object : androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy() {
                    override fun getRetryDelayMsFor(info: androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo): Long =
                        if (OffAir.isOffAir(info.exception)) C.TIME_UNSET else super.getRetryDelayMsFor(info)
                }) }
                // films and episodes: a short drop of the provider is asked for again up to 8 times before it shows
                // (early: before its first picture a "no" of the provider is no short drop: asked eight times more it says the same,
                // and the viewer waited half a minute for it, 29 Dec 2026. A server's fault is asked once more, the rest not)
                .apply { if (!live) setLoadErrorHandlingPolicy(object : androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy(8) {
                    override fun getRetryDelayMsFor(info: androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo): Long {
                        val code = generateSequence(info.exception as Throwable?) { it.cause }.take(8).filterIsInstance<androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException>().firstOrNull()?.responseCode ?: 0
                        return if (code >= 400 && early() && info.errorCount > (if (code >= 500) 1 else 0)) C.TIME_UNSET else super.getRetryDelayMsFor(info)
                    }
                }) })
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), audioFocus)
            .setSeekBackIncrementMs(seekMs).setSeekForwardIncrementMs(seekMs)
        // Multiview: never more than full HD per screen (two 4K pictures at once are too much for the TV's chip)
        if (maxHd) b.setTrackSelector(androidx.media3.exoplayer.trackselection.DefaultTrackSelector(ctx).apply {
            setParameters(buildUponParameters().setMaxVideoSize(1920, 1080).setMaxVideoBitrate(12_000_000))
        })
        // live TV: starts after 1 s of picture (was 1.5 s; owner, 25 Nov 2026: channels felt slower), keeps up to 50 s in reserve so short provider hiccups don't show,
        // and after a hiccup waits for 3 s before playing again (no stop-start-stop). Staying close to live is
        // done by LiveActivity's catch-up (plays 1.07x while it is behind).
        if (live) b.setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(20_000, 60_000, Ahead.live().first, Ahead.live().second)
            .setPrioritizeTimeOverSizeThresholds(true).build())
        // films and episodes (owner, 21 Nov 2026: long episodes waited and stopped to load): start after 1.5 s of
        // picture like TiviMate, then keep up to 2 minutes loaded ahead (at most 100 MB, fine for small TVs too), so
        // a slow moment of the provider is covered by what is already loaded
        // (9 Dec 2026: starts after 0.8 s of picture, was 1.5 s - "is this a normal wait for the episode to start?")
        else b.setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(30_000, 120_000, Ahead.film().first, Ahead.film().second)
            .setTargetBufferBytes(100 * 1024 * 1024).setPrioritizeTimeOverSizeThresholds(false).build())
        // (Options › Picture, colour on the GPU, was taken out on 1 Dec 2026: it lagged and spoiled the picture)
        App.prefs.edit().remove("pic_mode").apply()
        // subtitles (CC) off unless the provider marks a subtitle as the one to show (owner, 4 Dec 2026): the TV's
        // own caption settings and the language of the device no longer turn them on; a choice in the player still does
        return b.build().also { p ->
            try {
                p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                    .setPreferredTextLanguages().setPreferredTextRoleFlags(0).setSelectUndeterminedTextLanguage(false).build()
            } catch (e: Exception) { }
        }
    }

    /** Audio sync in ms (+ = the sound is late: the picture waits for it; − = the sound is early). Kept per device. */
    @Volatile var syncMs: Int = App.prefs.getInt("audio_sync_ms", 0)
        set(v) { field = v.coerceIn(-1000, 1000); App.prefs.edit().putInt("audio_sync_ms", field).apply() }

    /** Hardware (false, the default) or software (true) picture decoding, for every player; set in the player */
    var softwareVideo: Boolean
        get() = App.prefs.getBoolean("sw_decoder", false)
        set(v) = App.prefs.edit().putBoolean("sw_decoder", v).apply()
}
