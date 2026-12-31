package ai.opencode.feature.voice

import ai.opencode.core.tuning.AnimationTimeScale
import kotlin.math.max
import kotlin.math.min

/**
 * Steps [WispOrbSim] and lights every cell with [WispOrbCells] for one frame. Shared by the AGSL
 * renderer ([WispOrbRenderer]) and the software renderer ([WispOrbSoftwareRenderer]), so both show
 * the same orb even when `RuntimeShader` (API 33+) is unavailable.
 *
 * A plain object, one per mounted orb; main thread only.
 */
internal class WispOrbStepper {
    private val sim = WispOrbSim()
    private var phosphor = FloatArray(0)
    private val traces = FloatArray(traceCount * 4)
    private var tool: String? = null
    private var last: Double? = null

    // Hot loop: the meter resolved once.
    private val levels = VoiceAudioLevels.shared

    var config = LivingOrbConfig(mood = FloatingCallMood.live, isMuted = false, isSpeaking = false)
    var tuning = WispOrbTuning()
    var isStill = false

    /** The lattice size the current [cells] use. */
    var columns = 0
        private set

    /** [WispOrbCells.floatsPerCell] floats per LED for the last frame. */
    var cells = FloatArray(0)
        private set

    /** Uniforms for the last frame. */
    var uniforms = WispOrbUniforms()
        private set

    fun resetClock() {
        last = null
    }

    /** New buffers, every LED dark, only when the lattice changes. */
    private fun prepare(next: Int) {
        if (next == columns) return
        val count = max(1, next * next)
        phosphor = FloatArray(count * 4)
        cells = FloatArray(count * WispOrbCells.floatsPerCell)
        columns = next
    }

    /** Steps (or stills) the orb for the frame at [nowSeconds]. */
    fun step(nowSeconds: Double, pixelWidth: Int, pixelHeight: Int, scale: Float): Boolean {
        if (pixelWidth < 1 || pixelHeight < 1 || scale <= 0f) return false
        val tuning = tuning.clamped()
        prepare(tuning.columns)
        val dt = AnimationTimeScale.shared.scaledDelta(max(0.0, min(0.05, nowSeconds - (last ?: nowSeconds))))
        last = if (isStill) null else nowSeconds

        val (user, agent) = voice(nowSeconds)
        if (config.tool != tool) {
            tool = config.tool
            sim.setWorkingTool(tool)
        }
        sim.setMuted(config.isMuted)
        sim.step(dt.toFloat(), user, agent, config.wispState(user), isStill, tuning)
        val frame = sim.frame(tuning, placement(pixelWidth, pixelHeight, scale, tuning))
        config.bloom?.let { bloom ->
            val clip = frame[WispOrbUniforms.clipShape]
            if (bloom.visible != null) {
                val edge = bloom.edge(feather = 8.0)
                frame[WispOrbUniforms.clipRect] = floatArrayOf(
                    edge.shape.left * scale, edge.shape.top * scale, edge.shape.right * scale, edge.shape.bottom * scale,
                )
                clip[0] = edge.corner * scale
                clip[1] = edge.feather * scale
            }
            clip[2] = min(bloom.bottom, 1e6f) * scale
            clip[3] = max(0.5f, bloom.fade) * scale
            frame[WispOrbUniforms.clipShape] = clip
        }
        uniforms = frame
        for (i in 0 until traceCount) {
            traces[i * 4] = sim.userTrace.newestAmplitude(i)
            traces[i * 4 + 1] = sim.userTrace.newestHarmonic(i)
            traces[i * 4 + 2] = sim.agentTrace.newestAmplitude(i)
            traces[i * 4 + 3] = sim.agentTrace.newestHarmonic(i)
        }
        WispOrbCells.evaluate(frame.data, phosphor, traces, cells)
        return true
    }

    /**
     * The disc's centre and scale in the drawable. A bloom's circle is the lens (the glass around it
     * clips the shadow); otherwise the lens and its shadow bleed fill the view, as Wisp's window does.
     */
    private fun placement(width: Int, height: Int, scale: Float, tuning: WispOrbTuning): WispOrbPlacement {
        config.bloom?.let { bloom ->
            return WispOrbPlacement(bloom.center.x * scale, bloom.center.y * scale, max(bloom.radius * scale / (0.5f * tuning.diameter), 0.1f))
        }
        val box = tuning.diameter + 2 * WispOrb.bleed
        return WispOrbPlacement(width / 2f, height / 2f, max(min(width, height) / box, 0.1f))
    }

    private fun voice(time: Double): Pair<Float, Float> {
        val scene = config.scene
        var levels: Pair<Float, Float> = if (scene != null) {
            val virtual = AnimationTimeScale.shared.now(time)
            val you = LivingOrbVoiceSignal.sample(virtual, seed = 0.4).level.toFloat()
            val agent = LivingOrbVoiceSignal.sample(virtual, seed = 1.9).level.toFloat()
            when (scene) {
                FloatingCallScene.listening -> you to 0f
                FloatingCallScene.agentSpeaking -> 0f to agent
                FloatingCallScene.bothSpeaking -> you to agent
                FloatingCallScene.idle, FloatingCallScene.thinking, FloatingCallScene.needsInput -> 0f to 0f
            }
        } else {
            val live = levels.snapshot()
            live.user to live.assistant
        }
        if (config.isMuted) levels = 0f to levels.second
        return levels
    }

    companion object {
        /** `WISP_TRACE`. */
        const val traceCount = 64
    }
}
