package app.pictureshow.core.playback

/**
 * Turns [DeviceCapabilities] into the server's [DeviceProfile]: direct play for what Media3 demuxes and the device
 * decodes, codec conditions that keep the server honest, HLS transcoding into what the device decodes, and subtitle
 * delivery Media3 can render. Decisions and their evidence are in the leg notes; the rules that matter most:
 *
 * - E-AC-3 with more than six channels never goes into MPEG-TS: Media3's TS reader reports each dependent substream
 *   of 7.1 E-AC-3 as a new format and the decoder is rebuilt every frame. A codec profile scoped to `ts,mpegts`
 *   limits E-AC-3 there to six channels, which the server checks both for TS files (direct play) and before copying
 *   audio into a TS transcode (StreamBuilder.GetCompatibilityAudioCodec gets the transcoding container).
 * - HDR range types are what the decoder outputs and the display shows. Dolby Vision profile 8 with an HDR10, HLG or
 *   SDR base layer plays through the base layer when the display lacks Dolby Vision; profiles 5 and 7 need a Dolby
 *   Vision decoder and display. `DOVIInvalid` (which includes profile 8.6) is allowed only for one file at a time, after
 *   its own details showed a complete HDR10 picture ([Hdr10Base], [buildForHdr10Base]).
 */
object DeviceProfileBuilder {
    private const val FULL_HD_WIDTH = 1920

    fun build(detected: DeviceCapabilities): DeviceProfile {
        val capabilities = PlaybackCapabilityPolicy.effective(detected)
        val reportedVideo = capabilities.videoDecoders.map(::withConservativeProfile)
        val convert = capabilities.settings.tuning.convert
        val video = selectVideoDecoders(reportedVideo).filterKeys { it != VideoCodec.AV1 || !convert.av1 }
        val audio = audioChannelLimits(capabilities)
        val bitrate = capabilities.settings.maxStreamingBitrate
        return DeviceProfile(
            name = capabilities.name,
            maxStreamingBitrate = bitrate,
            maxStaticBitrate = bitrate,
            directPlayProfiles = directPlayProfiles(video.keys, audio.keys),
            transcodingProfiles = transcodingProfiles(capabilities, video.keys, audio.keys),
            codecProfiles = guardedVideoCodecProfiles(reportedVideo, video, capabilities.display) +
                (if (convert.fourK) listOf(belowFourK()) else emptyList()) + audioCodecProfiles(audio),
            subtitleProfiles = subtitleProfiles(capabilities.settings.tuning.subtitleBurnIn)
        )
    }

    /**
     * PLAY-68: the same profile for one file whose picture is complete HDR10 under an invalid Dolby Vision layer. The type
     * joins every HEVC limit that already allows HDR10, so size, level, bit depth and frame rate are still the decoder's.
     */
    fun buildForHdr10Base(detected: DeviceCapabilities): DeviceProfile {
        val base = build(detected)
        return base.copy(
            codecProfiles = base.codecProfiles.map { profile ->
                if (profile.type != CodecType.Video || profile.codec != VideoCodec.HEVC.serverName) {
                    profile
                } else {
                    profile.copy(
                        conditions = profile.conditions.map { condition ->
                            val ranges = condition.value.orEmpty().split('|')
                            if (condition.property == ProfileConditionValue.VideoRangeType && VideoRangeType.HDR10.name in ranges) {
                                condition.copy(value = (ranges + VideoRangeType.DOVIInvalid.name).joinToString("|"))
                            } else {
                                condition
                            }
                        }
                    )
                }
            }
        )
    }

    /** SET-34: with 4K converted, nothing larger than 1080p plays as it is; wide films keep their full 1920 across. */
    private fun belowFourK() = CodecProfile(
        type = CodecType.Video,
        conditions = listOf(
            lessThanEqual(ProfileConditionValue.Width, FULL_HD_WIDTH.toString()),
            lessThanEqual(ProfileConditionValue.Height, FULL_HD_HEIGHT.toString())
        )
    )

    /**
     * PLAY-60: the profile for mpv. FFmpeg demuxes every container the server names and decodes every audio and
     * subtitle format in software, so those are unrestricted. Video keeps the platform profile's hardware codecs with
     * all their guards (level, size, bit depth, HDR range: the display's and decoder's limits are mpv's too), plus the
     * older codecs FFmpeg decodes in software at up to 1080p. Transcoding stays the platform's HLS profile.
     */
    fun buildMpv(detected: DeviceCapabilities): DeviceProfile {
        val base = build(detected)
        val hardware = base.directPlayProfiles.flatMap { it.videoCodec.orEmpty().split(',') }.filter(String::isNotBlank).toSet()
        // FFmpeg decodes these in software whatever their profile, so the device decoder's profile limits for them
        // don't bind mpv (it falls back to software when MediaCodec refuses); only the 1080p guard does.
        val software = MPV_SOFTWARE_VIDEO
        val softwareGuard = run {
            listOf(
                CodecProfile(
                    type = CodecType.Video,
                    codec = software.joinToString(","),
                    conditions = listOf(
                        lessThanEqual(ProfileConditionValue.Width, FULL_HD_WIDTH.toString()),
                        lessThanEqual(ProfileConditionValue.Height, FULL_HD_HEIGHT.toString())
                    )
                )
            )
        }
        return base.copy(
            directPlayProfiles = listOf(
                DirectPlayProfile(
                    container = MPV_CONTAINERS,
                    videoCodec = (hardware.sorted() + software.filter { it !in hardware }).joinToString(","),
                    audioCodec = "",
                    type = DlnaProfileType.Video
                )
            ),
            codecProfiles = base.codecProfiles.filter { profile ->
                profile.type == CodecType.Video &&
                    !(
                        profile.codec.orEmpty().split(',').filter(String::isNotBlank).let {
                            it.isNotEmpty() &&
                                it.all { codec -> codec in software }
                        }
                        )
            } + softwareGuard,
            subtitleProfiles = mpvSubtitleProfiles(detected.settings.tuning.subtitleBurnIn)
        )
    }

    private fun mpvSubtitleProfiles(policy: SubtitleBurnIn): List<SubtitleProfile> {
        val image = listOf("pgssub", "dvdsub", "dvbsub")
        if (policy == SubtitleBurnIn.Always) {
            return (MPV_TEXT_SUBTITLES + image).map { SubtitleProfile(format = it, method = SubtitleDeliveryMethod.Encode) }
        }
        val embedded = (MPV_TEXT_SUBTITLES + image).map { SubtitleProfile(format = it, method = SubtitleDeliveryMethod.Embed) }
        val external = MPV_TEXT_SUBTITLES.map { SubtitleProfile(format = it, method = SubtitleDeliveryMethod.External) }
        // HLS can't carry image subtitles, so a transcode burns them in, as for the platform player.
        val burnIn = image.map { SubtitleProfile(format = it, method = SubtitleDeliveryMethod.Encode) }
        return when (policy) {
            SubtitleBurnIn.ImageOnly -> embedded.filter { it.format !in image } + external + burnIn
            else -> embedded + external + burnIn
        }
    }

    /** An empty platform profile list is missing information, never permission to accept every profile. */
    private fun withConservativeProfile(decoder: VideoDecoder): VideoDecoder = when {
        decoder.profiles.isNotEmpty() -> decoder
        decoder.profileCapabilities.isNotEmpty() -> decoder.copy(profiles = decoder.profileCapabilities.map { it.profile }.toSet())
        else -> decoder.copy(
            profiles = when (decoder.codec) {
                VideoCodec.H264 -> setOf("Baseline", "Constrained Baseline")
                VideoCodec.HEVC, VideoCodec.AV1 -> setOf("Main")
                VideoCodec.VP8 -> setOf("0")
                VideoCodec.VP9 -> setOf("Profile 0")
                VideoCodec.MPEG2, VideoCodec.VC1 -> setOf("Simple")
                VideoCodec.MPEG4 -> setOf("Simple Profile")
            },
            maxLevel = conservativeLevel(decoder.codec, decoder.maxLevel),
            maxBitDepth = minOf(decoder.maxBitDepth, 8),
            hdrFormats = emptySet(),
            dolbyVisionProfiles = emptySet()
        )
    }

    /** Unknown profile reports cannot lend their high level to the fallback profile. Use the minimum spec level. */
    private fun conservativeLevel(codec: VideoCodec, reported: CodecLevel?): CodecLevel? {
        val cap = when (codec) {
            VideoCodec.H264, VideoCodec.HEVC -> CodecLevel(1)
            VideoCodec.AV1 -> CodecLevel(2)
            // These codecs have no level conversion in this profile model; do not retain a misleading summary.
            else -> return null
        }
        return listOfNotNull(cap, reported).minWith(compareBy({ it.major }, { it.minor }))
    }

    /** Hardware decoders win; a software decoder is used for a codec only when no hardware decoder exists for it. */
    private fun selectVideoDecoders(decoders: List<VideoDecoder>): Map<VideoCodec, VideoDecoder> =
        decoders.filter { it.codec != VideoCodec.AV1 || it.hardware || it.sustainablePerformance != null }
            .map { decoder ->
                val point = decoder.sustainablePerformance
                if (decoder.codec == VideoCodec.AV1 && !decoder.hardware && point != null) {
                    decoder.copy(
                        maxWidth = minOf(decoder.maxWidth, point.width),
                        maxHeight = minOf(decoder.maxHeight, point.height),
                        maxFrameRate = minOf(decoder.maxFrameRate, point.frameRate),
                        maxFrameRateAtMaxSize = minOf(decoder.maxFrameRateAtMaxSize, point.frameRate)
                    )
                } else {
                    decoder
                }
            }.groupBy { it.codec }.mapValues { (_, forCodec) ->
                val preferred = forCodec.filter { it.hardware }.ifEmpty { forCodec }
                if (preferred.first().codec == VideoCodec.AV1 && preferred.none { it.hardware }) {
                    // Envelopes belong to individual decoders; combining width from one and speed from another overclaims.
                    preferred.maxBy { it.maxWidth.toLong() * it.maxHeight * it.maxFrameRate }
                } else {
                    preferred.reduce(::merge)
                }
            }.toSortedMap(compareBy { it.ordinal })

    private fun merge(a: VideoDecoder, b: VideoDecoder): VideoDecoder = a.copy(
        profiles = a.profiles + b.profiles,
        maxLevel = listOfNotNull(a.maxLevel, b.maxLevel).maxWithOrNull(compareBy({ it.major }, { it.minor })),
        maxWidth = maxOf(a.maxWidth, b.maxWidth),
        maxHeight = maxOf(a.maxHeight, b.maxHeight),
        maxFrameRate = maxOf(a.maxFrameRate, b.maxFrameRate),
        maxFrameRateAtMaxSize = maxOf(a.maxFrameRateAtMaxSize, b.maxFrameRateAtMaxSize),
        maxBitDepth = maxOf(a.maxBitDepth, b.maxBitDepth),
        hdrFormats = a.hdrFormats + b.hdrFormats,
        dolbyVisionProfiles = a.dolbyVisionProfiles + b.dolbyVisionProfiles
    )

    /**
     * The server ANDs every applicable codec profile. A broad outer bound retains the established homogeneous
     * profile shape; profile-scoped conditions below constrain heterogeneous reports to one real decoder tuple.
     * Incomparable alternatives for the same profile cannot be expressed as an OR here: choose an actual envelope.
     */
    private fun guardedVideoCodecProfiles(
        reported: List<VideoDecoder>,
        selected: Map<VideoCodec, VideoDecoder>,
        display: DisplayCapabilities
    ): List<CodecProfile> = selected.flatMap { (codec, summary) ->
        val available = reported.filter {
            it.codec == codec && (it.hardware || codec != VideoCodec.AV1 || it.sustainablePerformance != null)
        }
        val preferred = available.filter { it.hardware }.ifEmpty { available }
        val tuples = preferred.flatMap { decoder ->
            if (decoder.profileCapabilities.isEmpty()) {
                if (decoder.profiles.isEmpty()) listOf(decoder) else decoder.profiles.map { decoder.copy(profiles = setOf(it)) }
            } else {
                // Android HDR variants can share the server profile and bit depth. Within this physical decoder,
                // use their common reported ceiling so an HDR-specific level never leaks into an SDR claim.
                val commonLevels = decoder.profileCapabilities.groupBy { it.profile.lowercase() to it.maxBitDepth }
                    .mapValues { (_, variants) ->
                        variants.mapNotNull { it.maxLevel }.minWithOrNull(compareBy({ it.major }, { it.minor }))
                    }
                decoder.profileCapabilities.map { tuple ->
                    decoder.copy(
                        profiles = setOf(tuple.profile),
                        maxLevel = commonLevels[tuple.profile.lowercase() to tuple.maxBitDepth],
                        maxBitDepth = tuple.maxBitDepth,
                        hdrFormats = tuple.hdrFormats + if (HdrFormat.DOLBY_VISION in decoder.hdrFormats && tuple.maxBitDepth >= 10) {
                            setOf(HdrFormat.DOLBY_VISION)
                        } else {
                            emptySet()
                        },
                        profileCapabilities = emptyList()
                    )
                }
            }
        }.map { decoder ->
            val point = decoder.sustainablePerformance
            if (decoder.codec == VideoCodec.AV1 && !decoder.hardware && point != null) {
                decoder.copy(
                    maxWidth = minOf(decoder.maxWidth, point.width),
                    maxHeight = minOf(decoder.maxHeight, point.height),
                    maxFrameRate = minOf(decoder.maxFrameRate, point.frameRate),
                    maxFrameRateAtMaxSize = minOf(decoder.maxFrameRateAtMaxSize, point.frameRate)
                )
            } else {
                decoder
            }
        }
        val heterogeneous = preferred.size > 1 ||
            preferred.any { decoder ->
                decoder.profileCapabilities.any {
                    it.maxLevel != decoder.maxLevel ||
                        it.maxBitDepth != decoder.maxBitDepth ||
                        it.hdrFormats != decoder.hdrFormats
                }
            }
        if (!heterogeneous) {
            videoCodecProfiles(listOf(summary), display)
        } else {
            val scoped = tuples.groupBy { it.profiles.singleOrNull() }.flatMap { (profile, alternatives) ->
                val actual = alternatives.firstOrNull { candidate -> alternatives.all { dominates(candidate, it) } }
                    ?: alternatives.maxBy { it.maxWidth.toLong() * it.maxHeight * it.maxFrameRate }
                videoCodecProfiles(listOf(actual), display).map { constraints ->
                    constraints.copy(
                        applyConditions = (
                            profile?.let {
                                listOf(equalsAny(ProfileConditionValue.VideoProfile, listOf(it.lowercase())))
                            } ?: emptyList()
                            ) + constraints.applyConditions
                    )
                }
            }
            // Without named profiles there is no profile predicate: retain a single real envelope.
            if (tuples.all { it.profiles.isEmpty() }) scoped else videoCodecProfiles(listOf(summary), display) + scoped
        }
    }

    private fun dominates(a: VideoDecoder, b: VideoDecoder): Boolean {
        val aLevel = a.maxLevel
        val bLevel = b.maxLevel
        return a.maxWidth >= b.maxWidth &&
            a.maxHeight >= b.maxHeight &&
            a.maxFrameRate >= b.maxFrameRate &&
            a.maxFrameRateAtMaxSize >= b.maxFrameRateAtMaxSize &&
            a.maxBitDepth >= b.maxBitDepth &&
            a.hdrFormats.containsAll(b.hdrFormats) &&
            a.dolbyVisionProfiles.containsAll(b.dolbyVisionProfiles) &&
            (aLevel == null || (bLevel != null && compareValuesBy(aLevel, bLevel, { it.major }, { it.minor }) >= 0))
    }

    /** Input channels each playable audio codec accepts: a decoder's limit, or the passthrough limit when enabled. */
    private fun audioChannelLimits(capabilities: DeviceCapabilities): Map<AudioCodec, Int> {
        val limits = sortedMapOf<AudioCodec, Int>(compareBy { it.ordinal })
        for (decoder in capabilities.audioDecoders) {
            limits[decoder.codec] = maxOf(limits[decoder.codec] ?: 0, decoder.maxChannels)
        }
        if (AudioCodec.PCM !in limits) limits[AudioCodec.PCM] = PCM_CHANNELS
        if (capabilities.settings.passthroughEnabled) {
            for (encoding in capabilities.audioOutput.passthrough) {
                limits[encoding.codec] = maxOf(limits[encoding.codec] ?: 0, encoding.maxChannels)
            }
        }
        val tuning = capabilities.settings.tuning.normalized()
        val channelCap = if (tuning.downmix) 2 else tuning.maxAudioChannels
        return if (channelCap == null) limits else limits.mapValues { (_, channels) -> minOf(channels, channelCap) }
    }

    private fun directPlayProfiles(video: Set<VideoCodec>, audio: Set<AudioCodec>): List<DirectPlayProfile> =
        Media3Formats.containers.mapNotNull { container ->
            val videoCodecs = VideoCodec.entries.filter { it in container.video && it in video }
            val audioCodecs = AudioCodec.entries.filter { it in container.audio && it in audio }
            // An empty codec list means "any" to the server, so a container without playable codecs is left out.
            if (videoCodecs.isEmpty() || audioCodecs.isEmpty()) {
                null
            } else {
                DirectPlayProfile(
                    container = container.serverNames,
                    videoCodec = videoCodecs.joinToString(",") { it.serverName },
                    audioCodec = audioCodecs.flatMap { it.serverNames }.joinToString(","),
                    type = DlnaProfileType.Video
                )
            }
        }

    private fun transcodingProfiles(
        capabilities: DeviceCapabilities,
        video: Set<VideoCodec>,
        audio: Set<AudioCodec>
    ): List<TranscodingProfile> {
        // Prefer HEVC when one reported hardware Main decoder handles the display at ordinary video rates.
        // Jellyfin moves HEVC behind AVC when server HEVC encoding is disabled; keep AVC in the same list.
        val tuning = capabilities.settings.tuning
        val hevcFirst = when (tuning.convertedFormat) {
            ConvertedFormat.Automatic -> prefersHevcTranscode(capabilities)
            ConvertedFormat.H264 -> false
            ConvertedFormat.Hevc -> true
        }
        val preferred = if (hevcFirst) {
            listOf(VideoCodec.HEVC, VideoCodec.H264, VideoCodec.AV1, VideoCodec.VP9)
        } else {
            listOf(VideoCodec.H264, VideoCodec.HEVC, VideoCodec.AV1, VideoCodec.VP9)
        }
        val videoOrder = preferred.filter { it in video }
        val audioOrder = transcodeAudioOrder(capabilities).filter { it in audio }
        val output = capabilities.audioOutput
        val passthroughChannels = if (capabilities.settings.passthroughEnabled) {
            output.passthrough.maxOfOrNull { it.maxChannels } ?: 0
        } else {
            0
        }
        val routeChannels = maxOf(output.pcmChannels, passthroughChannels).toString()
        val fourK = tuning.convert.fourK
        val widest = if (fourK) minOf(capabilities.display.maxWidth, FULL_HD_WIDTH) else capabilities.display.maxWidth
        val tallest = if (fourK) minOf(capabilities.display.maxHeight, FULL_HD_HEIGHT) else capabilities.display.maxHeight
        val size = listOf(
            ProfileCondition(ProfileConditionType.LessThanEqual, ProfileConditionValue.Width, widest.toString()),
            ProfileCondition(ProfileConditionType.LessThanEqual, ProfileConditionValue.Height, tallest.toString())
        )
        // Software AVC levels often describe a 14 fps legal input at 1080p, rather than decoder speed.
        // Keep direct-play validation intact; use ordinary 30 fps for the server's AVC encode target.
        val softwareAvc = selectVideoDecoders(capabilities.videoDecoders)[VideoCodec.H264]
        val point = softwareAvc?.sustainablePerformance
        val encodeRate = if (videoOrder.firstOrNull() == VideoCodec.H264 &&
            softwareAvc?.hardware == false &&
            softwareAvc.maxFrameRate < 30 &&
            point != null &&
            point.frameRate >= 30 &&
            capabilities.display.maxWidth <= point.width &&
            capabilities.display.maxHeight <= point.height
        ) {
            listOf(ProfileCondition(ProfileConditionType.GreaterThanEqual, ProfileConditionValue.VideoFramerate, "30"))
        } else {
            emptyList()
        }

        fun hls(container: String, videoCodecs: List<VideoCodec>, audioCodecs: List<AudioCodec>) = TranscodingProfile(
            container = container,
            type = DlnaProfileType.Video,
            videoCodec = videoCodecs.joinToString(",") { it.serverName },
            audioCodec = audioCodecs.flatMap { it.serverNames }.joinToString(","),
            protocol = MediaStreamProtocol.Hls,
            context = EncodingContext.Streaming,
            maxAudioChannels = routeChannels,
            minSegments = 1,
            breakOnNonKeyFrames = false,
            conditions = size + encodeRate
        )

        // The server preserves encoder delay in fMP4's unsigned tfdt (including AAC re-encodes), which Media3
        // rejects before decoding. TS carries wrapped 33-bit timestamps that its shared adjuster handles.
        // Offer no fMP4 fallback: the server ranks all profiles by copy compatibility, so a fallback can beat TS
        // even when it is later in this list. Both AVC and HEVC remain eligible for video copy.
        val tsVideo = videoOrder.filter { it in Media3Formats.hlsTsVideo }
        val tsAudio = audioOrder.filter { it in Media3Formats.hlsTsAudio }
        // Empty codec strings mean unrestricted support to the server, not an unsupported target.
        return if (tsVideo.isEmpty() || tsAudio.isEmpty()) emptyList() else listOf(hls("ts", tsVideo, tsAudio))
    }

    /** Do not combine the size of one decoder with the speed or profile of another. */
    private fun prefersHevcTranscode(capabilities: DeviceCapabilities): Boolean {
        val display = capabilities.display
        val targetRate = minOf(30.0, display.maxRefreshRate)
        return capabilities.videoDecoders.any { decoder ->
            val mainTuples = decoder.profileCapabilities.filter { it.profile.equals("Main", ignoreCase = true) && it.maxBitDepth >= 8 }
            val main = if (decoder.profileCapabilities.isNotEmpty()) {
                mainTuples.isNotEmpty()
            } else {
                decoder.profiles.any { it.equals("Main", ignoreCase = true) }
            }
            // The codec-wide level can belong to Main 10. Use Main's own common reported ceiling.
            val mainLevel = if (decoder.profileCapabilities.isEmpty()) {
                decoder.maxLevel
            } else {
                mainTuples.mapNotNull { it.maxLevel }.minWithOrNull(compareBy({ it.major }, { it.minor }))
            }
            val rate = if (display.maxWidth > FULL_HD_WIDTH || display.maxHeight > 1080) {
                minOf(decoder.maxFrameRate, decoder.maxFrameRateAtMaxSize)
            } else {
                decoder.maxFrameRate
            }
            decoder.codec == VideoCodec.HEVC &&
                decoder.hardware &&
                main &&
                decoder.maxWidth >= display.maxWidth &&
                decoder.maxHeight >= display.maxHeight &&
                rate >= targetRate &&
                // Output is bounded by display refresh; a higher decoder peak must not raise level requirements.
                hevcLevelCovers(mainLevel, display.maxWidth, display.maxHeight, minOf(rate, display.maxRefreshRate))
        }
    }

    private fun hevcLevelCovers(level: CodecLevel?, width: Int, height: Int, rate: Double): Boolean {
        val reported = level?.let { serverLevel(VideoCodec.HEVC, it) } ?: return false
        val limit = hevcLevelLimits.lastOrNull { it.first <= reported } ?: return false
        val pixels = width.toLong() * height
        return pixels <= limit.second &&
            pixels * rate <= limit.third &&
            width.toLong() * width <= 8 * limit.second &&
            height.toLong() * height <= 8 * limit.second
    }

    // H.265 Annex A picture/sample-rate limits (level_idc, MaxLumaPs, MaxLumaSr), not encoder policy.
    // Public standard facts, cross-checked against FFmpeg's h265_profile_level.c; no implementation copied.
    private val hevcLevelLimits = listOf(
        Triple(30, 36_864L, 552_960L),
        Triple(60, 122_880L, 3_686_400L),
        Triple(63, 245_760L, 7_372_800L),
        Triple(90, 552_960L, 16_588_800L),
        Triple(93, 983_040L, 33_177_600L),
        Triple(120, 2_228_224L, 66_846_720L),
        Triple(123, 2_228_224L, 133_693_440L),
        Triple(150, 8_912_896L, 267_386_880L),
        Triple(153, 8_912_896L, 534_773_760L),
        Triple(156, 8_912_896L, 1_069_547_520L),
        Triple(180, 35_651_584L, 1_069_547_520L),
        Triple(183, 35_651_584L, 2_139_095_040L),
        Triple(186, 35_651_584L, 4_278_190_080L)
    )

    /** The first codec is what the server encodes to; the rest are kept so matching sources are copied, not encoded. */
    private fun transcodeAudioOrder(capabilities: DeviceCapabilities): List<AudioCodec> {
        val passthrough = if (capabilities.settings.passthroughEnabled) capabilities.audioOutput.passthrough else emptySet()
        val encodeTargets = when {
            passthrough.any { it.codec == AudioCodec.EAC3 } -> listOf(AudioCodec.EAC3, AudioCodec.AC3, AudioCodec.AAC)
            passthrough.any { it.codec == AudioCodec.AC3 } -> listOf(AudioCodec.AC3, AudioCodec.AAC, AudioCodec.EAC3)
            else -> listOf(AudioCodec.AAC, AudioCodec.AC3, AudioCodec.EAC3)
        }
        val copyOnly = listOf(AudioCodec.MP3, AudioCodec.OPUS, AudioCodec.FLAC, AudioCodec.ALAC, AudioCodec.DTS, AudioCodec.TRUEHD)
        return encodeTargets + copyOnly
    }

    private fun videoCodecProfiles(decoders: Collection<VideoDecoder>, display: DisplayCapabilities): List<CodecProfile> =
        decoders.flatMap { decoder ->
            val conditions = buildList {
                if (decoder.profiles.isNotEmpty()) {
                    add(equalsAny(ProfileConditionValue.VideoProfile, decoder.profiles.map { it.lowercase() }))
                }
                val level = decoder.maxLevel?.let { serverLevel(decoder.codec, it) }
                if (level != null && !relaxHevcLevel(decoder)) add(lessThanEqual(ProfileConditionValue.VideoLevel, level.toString()))
                add(lessThanEqual(ProfileConditionValue.VideoBitDepth, decoder.maxBitDepth.toString()))
                val requirePerformance = decoder.codec == VideoCodec.AV1 && !decoder.hardware
                add(lessThanEqual(ProfileConditionValue.Width, decoder.maxWidth.toString()).copy(isRequired = requirePerformance))
                add(lessThanEqual(ProfileConditionValue.Height, decoder.maxHeight.toString()).copy(isRequired = requirePerformance))
                add(lessThanEqual(ProfileConditionValue.VideoFramerate, number(decoder.maxFrameRate)).copy(isRequired = requirePerformance))
                if (requirePerformance) {
                    add(
                        ProfileCondition(
                            ProfileConditionType.GreaterThanEqual,
                            ProfileConditionValue.VideoFramerate,
                            "1",
                            isRequired = true
                        )
                    )
                }
                add(equalsAny(ProfileConditionValue.VideoRangeType, rangeTypes(decoder, display).map { it.name }))
            }
            val base = CodecProfile(type = CodecType.Video, codec = decoder.codec.serverName, conditions = conditions)
            val extras = buildList {
                if (relaxHevcLevel(decoder)) {
                    val reportedLevel = serverLevel(decoder.codec, requireNotNull(decoder.maxLevel))!!
                    val scopes = listOf(
                        listOf(
                            lessThanEqual(ProfileConditionValue.Width, "1920"),
                            lessThanEqual(ProfileConditionValue.Height, "1080"),
                            lessThanEqual(ProfileConditionValue.VideoFramerate, "30")
                        ) to 186,
                        // The same picture held upright, as a phone's clip is.
                        listOf(
                            lessThanEqual(ProfileConditionValue.Width, "1080"),
                            lessThanEqual(ProfileConditionValue.Height, "1920"),
                            lessThanEqual(ProfileConditionValue.VideoFramerate, "30")
                        ) to 186,
                        listOf(ProfileCondition(ProfileConditionType.GreaterThanEqual, ProfileConditionValue.Width, "1921")) to
                            reportedLevel,
                        listOf(ProfileCondition(ProfileConditionType.GreaterThanEqual, ProfileConditionValue.Height, "1921")) to
                            reportedLevel,
                        listOf(
                            ProfileCondition(ProfileConditionType.GreaterThanEqual, ProfileConditionValue.Width, "1081"),
                            ProfileCondition(ProfileConditionType.GreaterThanEqual, ProfileConditionValue.Height, "1081")
                        ) to
                            reportedLevel,
                        listOf(
                            ProfileCondition(
                                ProfileConditionType.GreaterThanEqual,
                                ProfileConditionValue.VideoFramerate,
                                "30.000000000000004"
                            )
                        ) to
                            reportedLevel,
                        listOf(lessThanEqual(ProfileConditionValue.VideoFramerate, "0")) to
                            reportedLevel
                    )
                    scopes.forEach { (scope, cap) ->
                        add(
                            CodecProfile(
                                type = CodecType.Video,
                                codec = decoder.codec.serverName,
                                applyConditions = scope,
                                conditions = listOf(lessThanEqual(ProfileConditionValue.VideoLevel, cap.toString()))
                            )
                        )
                    }
                }
                if (decoder.codec == VideoCodec.AV1 && !decoder.hardware) {
                    // Explicit scope accompanies the unconditional envelope: unknown/outside values never gain capability.
                    add(
                        CodecProfile(
                            type = CodecType.Video,
                            codec = decoder.codec.serverName,
                            applyConditions = listOf(
                                lessThanEqual(ProfileConditionValue.Width, decoder.maxWidth.toString()),
                                lessThanEqual(ProfileConditionValue.Height, decoder.maxHeight.toString()),
                                lessThanEqual(ProfileConditionValue.VideoFramerate, number(decoder.maxFrameRate))
                            ),
                            conditions = conditions
                        )
                    )
                }
            }
            if (decoder.maxWidth > FULL_HD_WIDTH && decoder.maxFrameRateAtMaxSize < decoder.maxFrameRate) {
                val aboveFullHd = CodecProfile(
                    type = CodecType.Video,
                    codec = decoder.codec.serverName,
                    applyConditions = listOf(
                        ProfileCondition(ProfileConditionType.GreaterThanEqual, ProfileConditionValue.Width, (FULL_HD_WIDTH + 1).toString())
                    ),
                    conditions = listOf(lessThanEqual(ProfileConditionValue.VideoFramerate, number(decoder.maxFrameRateAtMaxSize)))
                )
                listOf(base, aboveFullHd) + extras
            } else {
                listOf(base) + extras
            }
        }

    /** A 4K60 HEVC engine has ample throughput for mislabeled 1080p30 streams, wide or upright. Other limits remain enforced. */
    private fun relaxHevcLevel(decoder: VideoDecoder): Boolean = decoder.codec == VideoCodec.HEVC &&
        decoder.hardware &&
        decoder.maxLevel != null &&
        (serverLevel(decoder.codec, decoder.maxLevel) ?: 0) >= 153 &&
        decoder.maxWidth >= 3840 &&
        decoder.maxHeight >= 2160 &&
        decoder.maxFrameRateAtMaxSize >= 60.0

    /**
     * Range types follow MediaStream.GetVideoColorRange on the server. HDR10+ is listed only when it is shown as such;
     * the server already accepts HDR10+ streams wherever HDR10 is allowed (ConditionProcessor's special case).
     */
    internal fun rangeTypes(decoder: VideoDecoder, display: DisplayCapabilities): List<VideoRangeType> {
        val shown = decoder.hdrFormats intersect display.hdrFormats
        val hdr10 = HdrFormat.HDR10 in shown
        val hlg = HdrFormat.HLG in shown
        val dolbyVisionCodec = decoder.codec == VideoCodec.HEVC || decoder.codec == VideoCodec.AV1
        val dolbyVision = dolbyVisionCodec && HdrFormat.DOLBY_VISION in shown
        val result = mutableSetOf(VideoRangeType.SDR)
        if (hdr10) result += VideoRangeType.HDR10
        if (hlg) result += VideoRangeType.HLG
        if (HdrFormat.HDR10_PLUS in shown) result += VideoRangeType.HDR10Plus
        if (dolbyVisionCodec) {
            // Profile 8.x/10.x with a compatible base layer: the base layer plays wherever its own range does.
            result += VideoRangeType.DOVIWithSDR
            if (dolbyVision || hdr10) {
                result += VideoRangeType.DOVIWithHDR10
                result += VideoRangeType.DOVIWithHDR10Plus
            }
            if (dolbyVision || hlg) result += VideoRangeType.DOVIWithHLG
        }
        if (dolbyVision) {
            // No compatible base layer (profile 5, 10.0) or an enhancement layer (profile 7): Dolby Vision only.
            val withoutBase = if (decoder.codec == VideoCodec.HEVC) 5 else 10
            if (withoutBase in decoder.dolbyVisionProfiles) result += VideoRangeType.DOVI
            if (decoder.codec == VideoCodec.HEVC && 7 in decoder.dolbyVisionProfiles) {
                result += VideoRangeType.DOVIWithEL
                result += VideoRangeType.DOVIWithELHDR10Plus
            }
        }
        return VideoRangeType.entries.filter { it in result }
    }

    /** Levels in the server's (ffprobe's) units: H.264 level x10, HEVC level x30, AV1 seq_level_idx. */
    internal fun serverLevel(codec: VideoCodec, level: CodecLevel): Int? = when (codec) {
        VideoCodec.H264 -> level.major * 10 + level.minor
        VideoCodec.HEVC -> (level.major * 10 + level.minor) * 3
        VideoCodec.AV1 -> (level.major - 2) * 4 + level.minor
        else -> null
    }

    private fun audioCodecProfiles(limits: Map<AudioCodec, Int>): List<CodecProfile> {
        val perCodec = limits.map { (codec, channels) ->
            CodecProfile(
                type = CodecType.VideoAudio,
                codec = codec.serverNames.joinToString(","),
                conditions = listOf(lessThanEqual(ProfileConditionValue.AudioChannels, channels.toString()))
            )
        }
        val eac3 = limits[AudioCodec.EAC3] ?: return perCodec
        if (eac3 <= TS_EAC3_CHANNELS) return perCodec
        return perCodec + CodecProfile(
            type = CodecType.VideoAudio,
            codec = "eac3",
            container = "ts,mpegts",
            conditions = listOf(lessThanEqual(ProfileConditionValue.AudioChannels, TS_EAC3_CHANNELS.toString()))
        )
    }

    private fun subtitleProfiles(policy: SubtitleBurnIn): List<SubtitleProfile> {
        val embedded = Media3Formats.containers.flatMap { container ->
            container.embeddedSubtitles.map {
                SubtitleProfile(format = it, method = SubtitleDeliveryMethod.Embed, container = container.serverNames)
            }
        }
        val external = Media3Formats.externalTextSubtitles.map { SubtitleProfile(format = it, method = SubtitleDeliveryMethod.External) }
        // Image subtitles in a transcode (HLS cannot carry them) are burned in.
        val burnIn = listOf("pgssub", "dvdsub", "dvbsub").map { SubtitleProfile(format = it, method = SubtitleDeliveryMethod.Encode) }
        return when (policy) {
            SubtitleBurnIn.Automatic -> embedded + external + burnIn
            SubtitleBurnIn.Always -> (embedded.mapNotNull { it.format } + Media3Formats.externalTextSubtitles + listOf("dvbsub"))
                .distinct().map { SubtitleProfile(format = it, method = SubtitleDeliveryMethod.Encode) }
            SubtitleBurnIn.ImageOnly -> embedded.filter { it.format !in setOf("pgssub", "dvdsub", "dvbsub") } + external + burnIn
        }
    }

    private fun lessThanEqual(property: ProfileConditionValue, value: String) =
        ProfileCondition(ProfileConditionType.LessThanEqual, property, value)

    private fun equalsAny(property: ProfileConditionValue, values: List<String>) =
        ProfileCondition(ProfileConditionType.EqualsAny, property, values.joinToString("|"))

    private fun number(value: Double): String = if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()

    private const val FULL_HD_HEIGHT = 1080
    private const val MPV_CONTAINERS =
        "mkv,webm,mp4,m4v,mov,ts,mpegts,m2ts,mts,avi,mpeg,mpg,vob,flv,asf,wmv,ogg,ogv,3gp,3g2,wtv,dvr-ms,rm,rmvb"
    private val MPV_SOFTWARE_VIDEO = listOf(
        "mpeg1video",
        "mpeg2video",
        "mpeg4",
        "msmpeg4v1",
        "msmpeg4v2",
        "msmpeg4v3",
        "h263",
        "vc1",
        "wmv1",
        "wmv2",
        "wmv3",
        "theora"
    )
    private val MPV_TEXT_SUBTITLES =
        listOf("srt", "subrip", "ass", "ssa", "vtt", "webvtt", "ttml", "mov_text", "microdvd", "sub", "smi", "sami", "mpl2")
    private const val TS_EAC3_CHANNELS = 6
    private const val PCM_CHANNELS = 8
}
