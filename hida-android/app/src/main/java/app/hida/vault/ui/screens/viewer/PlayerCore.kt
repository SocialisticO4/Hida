package app.hida.vault.ui.screens.viewer

import android.app.NotificationManager
import android.content.Context
import android.media.AudioManager
import android.net.Uri
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.mediacodec.MediaCodecDecoderException
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import app.hida.vault.core.MediaFile
import app.hida.vault.ui.components.LocalUserActivity
import app.hida.vault.ui.nav.LocalApp
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** Why something cannot be played, in words for the screen. */
internal class PlaybackProblem(val title: String, val body: String)

/** How many broken decoders one file may set aside before the player gives up on it. */
private const val MAX_DECODER_RETRIES = 3

/** One audio or subtitle track the user can pick. */
internal class TrackOption(val group: Tracks.Group, val index: Int, val label: String, val selected: Boolean)

/**
 * One Media3 player for a screen, playing straight from the vault's `content://` Uri: nothing
 * decrypted is written to disk. It uses Media3's own (Java) file readers and the phone's
 * decoders, nothing else: a format neither knows is reported in [problem] or [notice].
 *
 * Considerate by default: it takes audio focus, pauses when headphones are unplugged and when
 * the app leaves the screen, and starts muted when the phone is on silent or Do Not Disturb.
 */
@Stable
@OptIn(UnstableApi::class)
internal class PlayerState(private val context: Context, video: Boolean) {
    /**
     * Decoders that broke partway through the current file. A phone's own (hardware) decoder can
     * choke on a stream its software twin reads fine, so the player passes them over and tries
     * the next one before it calls a file damaged. Read on the playback thread, hence concurrent.
     */
    private val brokenDecoders: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private var decoderRetries = 0
    /** What the decoder that stopped was reading, for the message if every decoder stops. */
    private var failedFormat: String? = null
    private val codecSelector = MediaCodecSelector { mimeType, secure, tunneling ->
        MediaCodecSelector.DEFAULT.getDecoderInfos(mimeType, secure, tunneling).filter { it.name !in brokenDecoders }
    }

    val player: ExoPlayer = ExoPlayer.Builder(
        context,
        DefaultRenderersFactory(context).setEnableDecoderFallback(true).setMediaCodecSelector(codecSelector),
    )
        // Constant-bitrate seeking lets MP3, AAC (ADTS) and AMR files without an index be seeked.
        .setMediaSourceFactory(DefaultMediaSourceFactory(context, DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true)))
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(if (video) C.AUDIO_CONTENT_TYPE_MOVIE else C.AUDIO_CONTENT_TYPE_MUSIC)
                .build(),
            /* handleAudioFocus = */ true,
        )
        .setHandleAudioBecomingNoisy(true)
        .build()

    var playing by mutableStateOf(false)
        private set
    var buffering by mutableStateOf(false)
        private set
    var ended by mutableStateOf(false)
        private set
    var ready by mutableStateOf(false)
        private set
    /** The first picture of the current file has been drawn. */
    var firstFrame by mutableStateOf(false)
        private set
    /** Nothing can be played. */
    var problem by mutableStateOf<PlaybackProblem?>(null)
        private set
    /** It plays, but without its picture or without its sound. */
    var notice by mutableStateOf<String?>(null)
    var positionMs by mutableLongStateOf(0L)
    var durationMs by mutableLongStateOf(0L)
        private set
    /** Width over height of the picture; 0 until known. */
    var aspect by mutableFloatStateOf(0f)
        private set
    var speed by mutableFloatStateOf(1f)
        private set
    var muted by mutableStateOf(false)
        private set
    var metadata by mutableStateOf(MediaMetadata.EMPTY)
        private set
    var cues by mutableStateOf<List<Cue>>(emptyList())
        private set
    var audioTracks by mutableStateOf<List<TrackOption>>(emptyList())
        private set
    var textTracks by mutableStateOf<List<TrackOption>>(emptyList())
        private set
    /** Called when the file has played to its end. */
    var onEnded: (() -> Unit)? = null

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            playing = isPlaying
            if (isPlaying) ended = false
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            buffering = playbackState == Player.STATE_BUFFERING
            if (playbackState == Player.STATE_READY) {
                ready = true
                durationMs = player.duration.takeIf { it != C.TIME_UNSET }?.coerceAtLeast(0L) ?: 0L
            }
            // A file with nothing playable inside "ends" at once; that is not the end of a song,
            // so it doesn't move a queue on past the message explaining why.
            if (playbackState == Player.STATE_ENDED && !ended && problem == null) {
                ended = true
                positionMs = durationMs
                onEnded?.invoke()
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            if (retryOnAnotherDecoder(error)) return
            problem = when (error.errorCode) {
                PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED -> PlaybackProblem(
                    "This format can’t be played here",
                    "Android can’t read this kind of file. Another app may be able to play it.",
                )
                PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
                PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
                PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
                PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES -> PlaybackProblem(
                    "This phone can’t play this format",
                    "Its format" + (formatNames().takeIf { it.isNotEmpty() }?.let { " ($it)" } ?: "") + " isn’t supported here. Another app may be able to play it.",
                )
                // Every decoder for it was tried and each stopped: as likely a variant this phone
                // can't decode (10-bit HEVC on many phones) as a damaged file, so say both.
                PlaybackException.ERROR_CODE_DECODING_FAILED if brokenDecoders.isNotEmpty() -> PlaybackProblem(
                    "It stopped partway",
                    "The file may be damaged, or in a format this phone can’t fully play" +
                        (failedFormat?.let { " ($it)" } ?: "") + ". Another app may do better.",
                )
                PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
                PlaybackException.ERROR_CODE_DECODING_FAILED -> PlaybackProblem(
                    "The file looks damaged",
                    "A part of it can’t be read. Another app may still be able to play it.",
                )
                else -> PlaybackProblem("Couldn’t play this file", "It may be damaged. Another app may be able to play it.")
            }
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            if (videoSize.width > 0 && videoSize.height > 0) {
                aspect = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
            }
        }

        override fun onRenderedFirstFrame() {
            firstFrame = true
        }

        override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
            metadata = mediaMetadata
        }

        override fun onCues(cueGroup: CueGroup) {
            cues = cueGroup.cues
        }

        override fun onTracksChanged(tracks: Tracks) {
            audioTracks = options(tracks, C.TRACK_TYPE_AUDIO)
            textTracks = options(tracks, C.TRACK_TYPE_TEXT)
            if (tracks.groups.isEmpty()) return
            val video = tracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }
            val audio = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
            val noPicture = video.isNotEmpty() && video.none { it.isSupported }
            val noSound = audio.isNotEmpty() && audio.none { it.isSupported }
            fun names(groups: List<Tracks.Group>) = groups.map { codecName(it.getTrackFormat(0)) }.distinct().joinToString(", ")
            when {
                (noPicture && (noSound || audio.isEmpty())) || (noSound && video.isEmpty()) -> {
                    problem = PlaybackProblem(
                        "This phone can’t play this format",
                        "Its format (${names(video + audio)}) isn’t supported here. Another app may be able to play it.",
                    )
                    player.pause()
                }
                noPicture -> notice = "Sound only: this phone can’t show ${names(video)} video"
                noSound -> notice = "No sound: this phone can’t play ${names(audio)} audio"
            }
        }
    }

    init {
        player.addListener(listener)
    }

    /**
     * When a decoder fails partway through (not at the start, which Media3's own fallback covers),
     * sets it aside for this file and carries on from the same moment with the next decoder for
     * that format, if there is one. True when it is trying again.
     */
    private fun retryOnAnotherDecoder(error: PlaybackException): Boolean {
        if (error.errorCode != PlaybackException.ERROR_CODE_DECODING_FAILED || decoderRetries >= MAX_DECODER_RETRIES) return false
        val failed = generateSequence(error.cause) { it.cause }.filterIsInstance<MediaCodecDecoderException>().firstOrNull()?.codecInfo
            ?: return false
        val type = if (failed.mimeType.startsWith("audio/")) C.TRACK_TYPE_AUDIO else C.TRACK_TYPE_VIDEO
        failedFormat = player.currentTracks.groups.firstOrNull { it.type == type && it.isSelected }?.getTrackFormat(0)?.let { codecName(it) }
        val others = runCatching {
            MediaCodecSelector.DEFAULT.getDecoderInfos(failed.mimeType, false, false).any { it.name != failed.name && it.name !in brokenDecoders }
        }.getOrDefault(false)
        if (!others || !brokenDecoders.add(failed.name)) return false
        decoderRetries++
        player.seekTo(player.currentPosition.coerceAtLeast(0L))
        player.prepare()
        return true
    }

    val hasVideo: Boolean get() = aspect > 0f

    /** Starts [uri] at [startMs], with [subtitles] files beside it. Mutes first if the phone is meant to be quiet. */
    fun load(uri: Uri, startMs: Long, play: Boolean, subtitles: List<MediaItem.SubtitleConfiguration> = emptyList()) {
        ended = false
        ready = false
        firstFrame = false
        problem = null
        notice = null
        aspect = 0f
        durationMs = 0L
        positionMs = startMs.coerceAtLeast(0L)
        metadata = MediaMetadata.EMPTY
        cues = emptyList()
        audioTracks = emptyList()
        textTracks = emptyList()
        if (phoneIsQuiet(context)) setMutedState(true)
        brokenDecoders.clear()
        decoderRetries = 0
        failedFormat = null
        player.setMediaItem(MediaItem.Builder().setUri(uri).setSubtitleConfigurations(subtitles).build(), positionMs)
        player.prepare()
        player.playWhenReady = play
    }

    fun unload() {
        if (released) return
        player.stop()
        player.clearMediaItems()
    }

    fun toggle() {
        when {
            ended -> {
                seekTo(0)
                player.play()
            }
            player.isPlaying -> player.pause()
            else -> player.play()
        }
    }

    fun seekTo(ms: Long) {
        val target = if (durationMs > 0) ms.coerceIn(0L, durationMs) else ms.coerceAtLeast(0L)
        player.seekTo(target)
        positionMs = target
        if (durationMs <= 0 || target < durationMs - 250) ended = false
    }

    fun skip(deltaMs: Long) = seekTo(player.currentPosition + deltaMs)

    /** While a finger drags the seek bar: the player shows frames as fast as it can. */
    fun scrubbing(active: Boolean) {
        player.isScrubbingModeEnabled = active
    }

    fun changeSpeed(value: Float) {
        speed = value
        player.playbackParameters = PlaybackParameters(value)
    }

    fun setMutedState(value: Boolean) {
        muted = value
        player.volume = if (value) 0f else 1f
    }

    fun select(option: TrackOption) {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(option.group.type, false)
            .setOverrideForType(TrackSelectionOverride(option.group.mediaTrackGroup, option.index))
            .build()
    }

    fun subtitlesOff() {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .build()
        cues = emptyList()
    }

    private var released = false

    fun release() {
        released = true
        player.removeListener(listener)
        player.release()
    }

    private fun formatNames(): String =
        player.currentTracks.groups.filter { !it.isSupported && (it.type == C.TRACK_TYPE_VIDEO || it.type == C.TRACK_TYPE_AUDIO) }
            .map { codecName(it.getTrackFormat(0)) }.distinct().joinToString(", ")

    private fun options(tracks: Tracks, type: Int): List<TrackOption> {
        val out = ArrayList<TrackOption>()
        for (group in tracks.groups) {
            if (group.type != type) continue
            for (i in 0 until group.length) {
                if (!group.isTrackSupported(i)) continue
                val format = group.getTrackFormat(i)
                out += TrackOption(group, i, trackLabel(format, type, out.size + 1), group.isTrackSelected(i))
            }
        }
        return out
    }

    private fun trackLabel(format: Format, type: Int, number: Int): String {
        val language = format.language?.takeIf { it != C.LANGUAGE_UNDETERMINED }?.let {
            Locale.forLanguageTag(it).displayLanguage.takeIf { name -> name.isNotBlank() && name != it }
        }
        val parts = ArrayList<String>()
        format.label?.takeIf { it.isNotBlank() }?.let { parts += it }
        if (language != null && parts.none { it.contains(language, ignoreCase = true) }) parts += language
        if (parts.isEmpty()) parts += "Track $number"
        if (type == C.TRACK_TYPE_AUDIO) {
            when (format.channelCount) {
                1 -> parts += "Mono"
                2 -> parts += "Stereo"
                6 -> parts += "5.1"
                8 -> parts += "7.1"
            }
            parts += codecName(format)
        }
        return parts.joinToString(" · ")
    }
}

/** A codec's everyday name ("H.264", "Dolby Digital") from its MIME type. */
@OptIn(UnstableApi::class)
internal fun codecName(format: Format): String = when (val mime = format.sampleMimeType ?: format.containerMimeType) {
    MimeTypes.VIDEO_H264 -> "H.264"
    MimeTypes.VIDEO_H265 -> "HEVC"
    MimeTypes.VIDEO_VP8 -> "VP8"
    MimeTypes.VIDEO_VP9 -> "VP9"
    MimeTypes.VIDEO_AV1 -> "AV1"
    MimeTypes.VIDEO_MP4V -> "MPEG-4"
    MimeTypes.VIDEO_MPEG2 -> "MPEG-2"
    MimeTypes.VIDEO_H263 -> "H.263"
    MimeTypes.VIDEO_VC1 -> "VC-1"
    MimeTypes.VIDEO_DIVX -> "DivX"
    MimeTypes.VIDEO_DOLBY_VISION -> "Dolby Vision"
    MimeTypes.VIDEO_MJPEG -> "Motion JPEG"
    MimeTypes.AUDIO_AAC -> "AAC"
    MimeTypes.AUDIO_MPEG -> "MP3"
    MimeTypes.AUDIO_MPEG_L2 -> "MP2"
    MimeTypes.AUDIO_AC3 -> "Dolby Digital"
    MimeTypes.AUDIO_E_AC3, MimeTypes.AUDIO_E_AC3_JOC -> "Dolby Digital Plus"
    MimeTypes.AUDIO_AC4 -> "Dolby AC-4"
    MimeTypes.AUDIO_TRUEHD -> "Dolby TrueHD"
    MimeTypes.AUDIO_DTS, MimeTypes.AUDIO_DTS_HD, MimeTypes.AUDIO_DTS_EXPRESS -> "DTS"
    MimeTypes.AUDIO_OPUS -> "Opus"
    MimeTypes.AUDIO_VORBIS -> "Vorbis"
    MimeTypes.AUDIO_FLAC -> "FLAC"
    MimeTypes.AUDIO_ALAC -> "ALAC"
    MimeTypes.AUDIO_RAW -> "PCM"
    MimeTypes.AUDIO_AMR_NB, MimeTypes.AUDIO_AMR_WB -> "AMR"
    MimeTypes.AUDIO_WAV -> "WAV"
    null -> "an unknown format"
    else -> mime.substringAfter('/').removePrefix("x-").removePrefix("vnd.").uppercase()
}

/** Silent or vibrate ringer, or Do Not Disturb: sound should not start by itself. */
internal fun phoneIsQuiet(context: Context): Boolean {
    val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    val ringerQuiet = audio != null && audio.ringerMode != AudioManager.RINGER_MODE_NORMAL
    val notifications = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
    val dnd = notifications != null && notifications.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL &&
        notifications.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_UNKNOWN
    return ringerQuiet || dnd
}

/**
 * The player of a screen. It is released when the screen leaves or the vault locks, pauses when
 * the app goes to the background, and keeps the display awake only while something plays
 * (a window flag, not a wake lock).
 */
@Composable
internal fun rememberPlayerState(video: Boolean): PlayerState {
    val context = LocalContext.current
    val view = LocalView.current
    val state = remember { PlayerState(context.applicationContext, video) }
    val onActivity = LocalUserActivity.current

    // Ten times a second while playing: enough for a seek bar that moves smoothly.
    LaunchedEffect(state, state.playing) {
        while (state.playing) {
            state.positionMs = state.player.currentPosition
            // Watching or listening is using the vault: the idle auto-lock counts from the last
            // touch, and would otherwise lock in the middle of anything longer than the timeout.
            onActivity()
            delay(100)
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(state) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) state.player.pause() }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            view.keepScreenOn = false
            state.release()
        }
    }
    LaunchedEffect(state.playing) { view.keepScreenOn = state.playing }
    return state
}

/**
 * Plays [path] in [state] for as long as this stays in the composition, then stops and gives
 * the vault its Uris back. Change [path] to move to another file. [subtitles] are read when the
 * file starts; each has its own vault Uri, released with the file's.
 */
@Composable
internal fun PlayFromVault(
    state: PlayerState,
    path: String,
    startMs: Long,
    autoPlay: Boolean,
    motionClip: Boolean = false,
    subtitles: List<SubtitleSidecar> = emptyList(),
) {
    val app = LocalApp.current
    val currentSubtitles by rememberUpdatedState(subtitles)
    LaunchedEffect(state, path) {
        val uri = runCatching { if (motionClip) app.vault.motionVideoUri(path) else app.vault.mediaUri(path) }.getOrNull()
        if (uri == null) {
            state.notice = "The file could not be opened"
            return@LaunchedEffect
        }
        val subtitleUris = ArrayList<Uri>()
        try {
            val configurations = currentSubtitles.mapNotNull { sidecar ->
                val subtitleUri = runCatching { app.vault.mediaUri(sidecar.file.path) }.getOrNull() ?: return@mapNotNull null
                subtitleUris += subtitleUri
                sidecar.configuration(subtitleUri)
            }
            state.load(uri, startMs, autoPlay, configurations)
            awaitCancellation()
        } finally {
            state.unload()
            app.vault.releaseMediaUri(uri)
            subtitleUris.forEach { app.vault.releaseMediaUri(it) }
        }
    }
}

// ───────────────────────── Subtitle files beside a video ─────────────────────────

/** Subtitle formats Media3 reads from a separate file, by extension. */
@OptIn(UnstableApi::class)
private val SUBTITLE_TYPES = mapOf(
    "srt" to MimeTypes.APPLICATION_SUBRIP,
    "vtt" to MimeTypes.TEXT_VTT,
    "webvtt" to MimeTypes.TEXT_VTT,
    "ass" to MimeTypes.TEXT_SSA,
    "ssa" to MimeTypes.TEXT_SSA,
    "ttml" to MimeTypes.APPLICATION_TTML,
    "dfxp" to MimeTypes.APPLICATION_TTML,
)

/**
 * A subtitle file in the vault that belongs to a video, as video players pair them: the same
 * name ("Film.mkv" and "Film.srt"), perhaps with a language or a note in between
 * ("Film.en.srt", "Film.English.forced.srt").
 */
internal class SubtitleSidecar(
    val file: MediaFile,
    val mimeType: String,
    /** ISO 639 code, or null when the name does not say. */
    val language: String?,
    val label: String,
    val forced: Boolean,
    /** Shown from the start: the best match for the phone's language. */
    val preferred: Boolean,
) {
    fun configuration(uri: Uri): MediaItem.SubtitleConfiguration =
        MediaItem.SubtitleConfiguration.Builder(uri)
            .setMimeType(mimeType)
            .setLanguage(language)
            .setLabel(label)
            .setSelectionFlags(
                (if (preferred) C.SELECTION_FLAG_DEFAULT else 0) or (if (forced) C.SELECTION_FLAG_FORCED else 0)
            )
            .build()
}

/**
 * The subtitle files among [all] that go with [video], best first: the language of [locale], then
 * files that name no language, then the rest. The first one that is not "forced" is
 * [SubtitleSidecar.preferred]. Files of any section count: subtitles land in Documents.
 */
internal fun subtitleSidecars(video: MediaFile, all: List<MediaFile>, locale: Locale = Locale.getDefault()): List<SubtitleSidecar> {
    // Pairing goes by the names the user knows; a file imported without one has only a random name.
    val videoName = video.originalName?.trim()?.takeIf { '.' in it } ?: return emptyList()
    val base = videoName.substringBeforeLast('.').lowercase()
    val found = ArrayList<SubtitleSidecar>()
    for (candidate in all) {
        if (!candidate.isDocument) continue
        val mime = SUBTITLE_TYPES[candidate.ext.lowercase()] ?: continue
        val name = candidate.originalName?.trim()?.takeIf { '.' in it } ?: continue
        val stem = name.substringBeforeLast('.').lowercase()
        val tags = when {
            stem == base -> emptyList()
            stem.startsWith("$base.") -> stem.removePrefix("$base.").split('.').filter { it.isNotBlank() }
            else -> continue
        }
        var language: String? = null
        val notes = ArrayList<String>()
        for (tag in tags) {
            val code = if (language == null) languageCode(tag) else null
            if (code != null) language = code else notes += tag
        }
        val forced = notes.any { it == "forced" }
        val label = if (language != null) {
            Locale.forLanguageTag(language).getDisplayLanguage(locale).replaceFirstChar { it.titlecase(locale) } +
                if (notes.isEmpty()) "" else notes.joinToString(", ", " (", ")") { if (it.length <= 3) it.uppercase() else it.replaceFirstChar { c -> c.titlecase() } }
        } else {
            name
        }
        found += SubtitleSidecar(candidate, mime, language, label, forced, preferred = false)
    }
    if (found.isEmpty()) return found
    found.sortWith(
        compareBy<SubtitleSidecar>(
            {
                when (it.language) {
                    locale.language -> 0
                    null -> 1
                    else -> 2
                }
            },
            { it.forced },
            { it.label.lowercase() },
        )
    )
    val pick = found.indexOfFirst { !it.forced }
    if (pick >= 0) {
        val best = found[pick]
        found[pick] = SubtitleSidecar(best.file, best.mimeType, best.language, best.label, best.forced, preferred = true)
    }
    return found
}

/** "en", "eng" or "English" as a two-letter language code; null when [tag] is not a language. */
private fun languageCode(tag: String): String? {
    val word = tag.lowercase()
    if (!word.all { it in 'a'..'z' }) return null
    if (word.length == 2) return word.takeIf { it in Locale.getISOLanguages() }
    if (word.length == 3) {
        return Locale.getISOLanguages().firstOrNull { code ->
            runCatching { Locale.forLanguageTag(code).isO3Language }.getOrNull() == word
        }
    }
    return Locale.getISOLanguages().firstOrNull { code ->
        Locale.forLanguageTag(code).getDisplayLanguage(Locale.ENGLISH).equals(word, ignoreCase = true)
    }
}
