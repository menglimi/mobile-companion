package com.menglimi.xingyuan

/**
 * 通话里的两种说话方式。
 *
 * 旧版只有「按住说话」：一次只能录一段，松手才会上传。
 * 持续聆听把「开始/结束」交给本地电平检测，用户不需要一直按着屏幕，
 * 适合走路、做饭或躺在床上的长时间通话。
 */
enum class ListenMode(
    val key: String,
    val label: String,
    val shortLabel: String,
    val summary: String,
) {
    PUSH_TO_TALK(
        key = "push_to_talk",
        label = "按住说话",
        shortLabel = "按住",
        summary = "按住麦克风时录音，松开发送。安静环境或想精确控制每一句时更可靠。",
    ),
    HANDS_FREE(
        key = "hands_free",
        label = "持续聆听",
        shortLabel = "聆听",
        summary = "自动判断你什么时候开口、什么时候说完，分段发送；Bot 说话时你开口会立刻打断播放。",
    ),
    ;

    companion object {
        val default: ListenMode = PUSH_TO_TALK

        fun of(key: String?): ListenMode = entries.firstOrNull { it.key == key } ?: default
    }
}

/** 一次采样后需要执行的副作用。策略本身不碰录音机，只做判断。 */
enum class ListenAction {
    NONE,

    /** 刚检测到开口。 */
    SPEECH_STARTED,

    /** Bot 还在说话，用户已经开口：调用方应立刻停掉本机播放。 */
    BARGE_IN,

    /** 一句话说完，可以停止录音并发送。 */
    UTTERANCE_READY,

    /** 这一段没有有效人声（纯噪声、太短或静音超时），直接丢弃。 */
    DISCARD,
}

/**
 * 持续聆听的调参。默认值按 MediaRecorder.maxAmplitude（0..32767）标定：
 * 普通室内底噪约 300–900，正常说话 4k–20k，因此阈值放在 2.2k–9.5k 之间。
 */
data class ListenTuning(
    val minThreshold: Int = 2_200,
    val maxThreshold: Int = 9_500,
    val thresholdFactor: Float = 2.4f,
    val thresholdHeadroom: Int = 900,
    /** 连续多少个采样超过阈值才判定为开口，避免咳嗽/碰麦误触发。 */
    val attackSamples: Int = 2,
    /** 最后一个有效人声之后静音多久算说完。 */
    val releaseMs: Long = 900L,
    /** 短于这个时长的片段视为噪声。 */
    val minSpeechMs: Long = 380L,
    /** 单段最长时长，避免用户一直说话导致内存与上行过大。 */
    val maxSegmentMs: Long = 20_000L,
    /** 底噪跟踪的平滑系数，越小越稳、越大越快跟上环境变化。 */
    val noiseAdaptRate: Float = 0.08f,
    /** Bot 正在播放时，人声持续多久、且高出阈值多少才触发打断（避免把播放回声当成人声）。 */
    val bargeInMs: Long = 420L,
    val bargeInFactor: Float = 1.45f,
)

/**
 * 持续聆听的电平状态机（纯 Kotlin，可单测）。
 *
 * 调用方负责：开始/结束一段 MediaRecorder、每 [ListenTuning] 对应周期喂一次
 * `maxAmplitude`，并按返回的 [ListenAction] 执行动作。策略内部只维护：
 * 底噪估计、开口/静音计时、当前段是否已产生有效人声。
 */
class CallListenPolicy(private val tuning: ListenTuning = ListenTuning()) {

    enum class State { IDLE, LISTENING, SPEECH }

    var state: State = State.IDLE
        private set

    /** 当前生效的开口阈值，方便调试面板显示。 */
    val threshold: Int
        get() = (noiseFloor * tuning.thresholdFactor + tuning.thresholdHeadroom)
            .toInt()
            .coerceIn(tuning.minThreshold, tuning.maxThreshold)

    /** 本轮是否已经听到过有效人声。 */
    val hasSpeech: Boolean
        get() = spoke

    /** 最近一次开口持续了多久（毫秒），用于 UI 上的“正在听你说”计时。 */
    var speechStartedAt: Long = 0L
        private set

    private var noiseFloor: Float = 520f
    private var loudSamples = 0
    private var lastLoudAt = 0L
    private var segmentStartedAt = 0L
    private var spoke = false
    private var bargeInSince = 0L
    private var bargeInSent = false

    /** 开始新的一段录音。now 使用与后续采样相同的单调时钟（elapsedRealtime）。 */
    fun beginSegment(now: Long) {
        state = State.LISTENING
        segmentStartedAt = now
        speechStartedAt = 0L
        lastLoudAt = 0L
        loudSamples = 0
        spoke = false
        bargeInSince = 0L
        bargeInSent = false
    }

    /** 这一段结束（发送或丢弃后调用）。 */
    fun endSegment() {
        state = State.IDLE
        loudSamples = 0
    }

    fun reset() {
        state = State.IDLE
        loudSamples = 0
        spoke = false
        bargeInSince = 0L
        bargeInSent = false
        speechStartedAt = 0L
        lastLoudAt = 0L
    }

    /**
     * @param amplitude MediaRecorder.maxAmplitude 的当前值（0..32767）
     * @param botPlaying Bot 音频/TTS 是否正在播放
     */
    fun onSample(now: Long, amplitude: Int, botPlaying: Boolean): ListenAction {
        if (state == State.IDLE) return ListenAction.NONE
        val thresholdNow = threshold
        val loud = amplitude >= thresholdNow
        if (!loud) {
            // 只在安静时更新底噪，避免把人声学成环境噪声
            noiseFloor += (amplitude - noiseFloor) * tuning.noiseAdaptRate
        }
        return when (state) {
            State.IDLE -> ListenAction.NONE
            State.LISTENING -> onListening(now, loud)
            State.SPEECH -> onSpeech(now, amplitude, thresholdNow, loud, botPlaying)
        }
    }

    private fun onListening(now: Long, loud: Boolean): ListenAction {
        if (loud) {
            loudSamples += 1
            if (loudSamples >= tuning.attackSamples) {
                state = State.SPEECH
                spoke = true
                speechStartedAt = now
                lastLoudAt = now
                bargeInSince = now
                bargeInSent = false
                return ListenAction.SPEECH_STARTED
            }
        } else {
            loudSamples = 0
        }
        if (now - segmentStartedAt >= tuning.maxSegmentMs) {
            return ListenAction.DISCARD
        }
        return ListenAction.NONE
    }

    private fun onSpeech(
        now: Long,
        amplitude: Int,
        thresholdNow: Int,
        loud: Boolean,
        botPlaying: Boolean,
    ): ListenAction {
        if (loud) {
            lastLoudAt = now
            // 只有明显高于开口阈值的声音才算“打断”，普通回声/底噪抬升不打断 Bot
            val bargeInLoud = amplitude >= thresholdNow * tuning.bargeInFactor
            if (botPlaying && !bargeInSent && bargeInLoud && now - bargeInSince >= tuning.bargeInMs) {
                bargeInSent = true
                return ListenAction.BARGE_IN
            }
        } else {
            // 静音时停止累计打断计时，重新开口时再开始算
            bargeInSince = 0L
            if (now - lastLoudAt >= tuning.releaseMs) {
                val speechDuration = lastLoudAt - speechStartedAt
                state = State.LISTENING
                loudSamples = 0
                return if (spoke && speechDuration >= tuning.minSpeechMs) {
                    ListenAction.UTTERANCE_READY
                } else {
                    ListenAction.DISCARD
                }
            }
        }
        if (now - segmentStartedAt >= tuning.maxSegmentMs) {
            state = State.LISTENING
            return if (spoke) ListenAction.UTTERANCE_READY else ListenAction.DISCARD
        }
        return ListenAction.NONE
    }
}
