package it.filmografo.tv.player

import android.content.Context
import android.media.MediaCodecInfo.CodecProfileLevel
import android.os.Handler
import android.os.Looper
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ForwardingRenderer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import androidx.media3.exoplayer.video.VideoRendererEventListener
import androidx.media3.common.util.CodecSpecificDataUtil

/**
 * Renderers: Shield hardware video decoders, MediaCodec audio with bitstream passthrough,
 * and FFmpeg (on the Shield, never on the NAS) only for audio the device can neither pass
 * through nor decode.
 */
@UnstableApi
class FilmografoRenderersFactory(
    context: Context,
    private val dvProfile7: Boolean,
    private val subtitleDelay: SubtitleDelay,
    private val audioDelay: AudioDelay,
) : DefaultRenderersFactory(context) {
    init {
        setExtensionRendererMode(EXTENSION_RENDERER_MODE_ON)
        setEnableDecoderFallback(true)
        // Decoded PCM as float, so 24-bit sources keep their precision: on the Shield a float 5.1/7.1 track gets a
        // direct HDMI output at 32 bits (measured); 16-bit output dropped the lowest 8 bits. Stereo still goes
        // through Android's 16-bit mixer either way. Bitstream passthrough is unaffected.
        setEnableAudioFloatOutput(true)
    }

    override fun buildTextRenderers(
        context: Context,
        output: TextOutput,
        outputLooper: Looper,
        extensionRendererMode: Int,
        out: ArrayList<Renderer>,
    ) {
        val built = ArrayList<Renderer>()
        super.buildTextRenderers(context, output, outputLooper, extensionRendererMode, built)
        built.mapTo(out) { DelayedTextRenderer(it, subtitleDelay) }
    }

    override fun buildAudioSink(
        context: Context,
        enableFloatOutput: Boolean,
        enableAudioOutputPlaybackParams: Boolean,
    ): AudioSink? = super.buildAudioSink(context, enableFloatOutput, enableAudioOutputPlaybackParams)
        ?.let { HbrPassthroughAudioSink(it, audioDelay) }

    override fun buildVideoRenderers(
        context: Context,
        extensionRendererMode: Int,
        mediaCodecSelector: MediaCodecSelector,
        enableDecoderFallback: Boolean,
        eventHandler: Handler,
        eventListener: VideoRendererEventListener,
        allowedVideoJoiningTimeMs: Long,
        out: ArrayList<Renderer>,
    ) {
        val builder = MediaCodecVideoRenderer.Builder(context)
            .setCodecAdapterFactory(codecAdapterFactory)
            .setMediaCodecSelector(mediaCodecSelector)
            .setAllowedJoiningTimeMs(allowedVideoJoiningTimeMs)
            .setEnableDecoderFallback(enableDecoderFallback)
            .setEventHandler(eventHandler)
            .setEventListener(eventListener)
            .setMaxDroppedFramesToNotify(MAX_DROPPED_VIDEO_FRAME_COUNT_TO_NOTIFY)
        out.add(DolbyVisionAwareVideoRenderer(context, builder, dvProfile7))
    }
}

/** Subtitle delay chosen in the player: written on the main thread, read on the playback thread. */
class SubtitleDelay {
    /** Positive: subtitles later; negative: earlier. */
    @Volatile var us: Long = 0
}

/** Audio delay chosen in the player: written on the main thread, read on the playback thread. */
class AudioDelay {
    /** Positive: audio later than the picture; negative: earlier. */
    @Volatile var us: Long = 0
}

/**
 * Shifts subtitles in time without touching audio or video: the text renderer is told the playhead is
 * `delay` earlier than it is, so a line timed at T shows at T + delay. Works for every subtitle kind
 * (SRT/ASS/VTT, PGS, VobSub) since they all go through the text renderer. The renderer reads subtitle
 * samples ahead of the playhead, so negative delays work for anything already buffered.
 */
@UnstableApi
class DelayedTextRenderer(renderer: Renderer, private val delay: SubtitleDelay) : ForwardingRenderer(renderer) {
    override fun render(positionUs: Long, elapsedRealtimeUs: Long) {
        super.render(positionUs - delay.us, elapsedRealtimeUs)
    }
}

/**
 * Passthrough quirks of the Shield's audio driver:
 *  - DTS-HD (MA/HRA/DTS:X) through AudioTrack ENCODING_DTS_HD fails with "AudioTrack write failed: -6",
 *    while plain DTS, Dolby Digital(+) and TrueHD bitstream fine (tested 2026-12-09). We refuse DTS-HD
 *    here, so it goes to the FFmpeg decoder from the start: DTS-HD MA is lossless, so the receiver
 *    gets bit-identical multichannel PCM (labelled PCM instead of DTS-HD MA). No more failed start.
 *  - TrueHD travels as 8-channel high-bitrate bursts whatever the mix, so a 5.1 TrueHD track is
 *    configured as 8 channels; the receiver still decodes the real 5.1 from the bitstream.
 */
@UnstableApi
class HbrPassthroughAudioSink(sink: AudioSink, private val delay: AudioDelay) : ForwardingAudioSink(sink) {
    private fun isDtsHd(f: Format) = f.sampleMimeType == MimeTypes.AUDIO_DTS_HD || f.sampleMimeType == MimeTypes.AUDIO_DTS_X

    override fun supportsFormat(format: Format): Boolean = !isDtsHd(format) && super.supportsFormat(format)

    override fun getFormatSupport(format: Format): Int =
        if (isDtsHd(format)) AudioSink.SINK_FORMAT_UNSUPPORTED else super.getFormatSupport(format)

    override fun configure(inputFormat: Format, specifiedBufferSize: Int, outputChannels: IntArray?) {
        val format = if (inputFormat.sampleMimeType == MimeTypes.AUDIO_TRUEHD && inputFormat.channelCount in 1..7)
            inputFormat.buildUpon().setChannelCount(8).build() else inputFormat
        super.configure(format, specifiedBufferSize, outputChannels)
    }

    /**
     * Audio delay: the sink's position is the playback clock, and the picture follows the clock. Reporting
     * `position + delay` moves the picture ahead of the sound by `delay`, so the audio is heard that much later
     * (earlier when negative). Same for decoded PCM and bitstream; the audio itself is untouched.
     */
    override fun getCurrentPositionUs(sourceEnded: Boolean): Long {
        val p = super.getCurrentPositionUs(sourceEnded)
        return if (p == AudioSink.CURRENT_POSITION_NOT_SET) p else p + delay.us
    }
}

/**
 * Media3 gives Dolby Vision profile 7 (dual-layer UHD Blu-ray) no fallback decoder, so a P7 file
 * fails outright if the DV decoder refuses it. Its base layer is plain HDR10 HEVC, so we always
 * add the HEVC decoders as a fallback, or use them directly when the user picks HDR10 for P7.
 */
@UnstableApi
class DolbyVisionAwareVideoRenderer(
    private val appContext: Context,
    builder: Builder,
    private val preferDolbyVisionForProfile7: Boolean,
) : MediaCodecVideoRenderer(builder) {

    private fun isProfile7(format: Format): Boolean {
        if (format.sampleMimeType != MimeTypes.VIDEO_DOLBY_VISION) return false
        val profile = CodecSpecificDataUtil.getCodecProfileAndLevel(format)?.first
        return profile == CodecProfileLevel.DolbyVisionProfileDvheDtb ||
            format.codecs?.startsWith("dvhe.07") == true
    }

    private fun asHevc(format: Format): Format =
        format.buildUpon().setSampleMimeType(MimeTypes.VIDEO_H265).setCodecs(null).build()

    override fun supportsFormat(mediaCodecSelector: MediaCodecSelector, format: Format): Int {
        val result = super.supportsFormat(mediaCodecSelector, format)
        if (!isProfile7(format)) return result
        val dvOk = RendererCapabilities.getFormatSupport(result) == androidx.media3.common.C.FORMAT_HANDLED
        if (dvOk && preferDolbyVisionForProfile7) return result
        return super.supportsFormat(mediaCodecSelector, asHevc(format))
    }

    override fun getDecoderInfos(
        mediaCodecSelector: MediaCodecSelector,
        format: Format,
        requiresSecureDecoder: Boolean,
    ): List<MediaCodecInfo> {
        if (!isProfile7(format)) return super.getDecoderInfos(mediaCodecSelector, format, requiresSecureDecoder)
        val hevc = MediaCodecUtil.getDecoderInfosSortedByFormatSupport(
            appContext,
            mediaCodecSelector.getDecoderInfos(MimeTypes.VIDEO_H265, requiresSecureDecoder, false),
            asHevc(format),
        )
        if (!preferDolbyVisionForProfile7) return hevc
        val dv = super.getDecoderInfos(mediaCodecSelector, format, requiresSecureDecoder)
        return dv + hevc.filter { h -> dv.none { it.name == h.name } }
    }
}
