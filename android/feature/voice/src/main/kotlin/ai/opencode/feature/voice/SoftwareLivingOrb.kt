package ai.opencode.feature.voice

import ai.opencode.core.motion.rememberReduceMotion
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import kotlin.math.max
import kotlin.math.min

/**
 * The Living Orb's software renderer: the same simulation and cells as [WispOrbRenderer], drawn
 * with Compose circles instead of an AGSL `RuntimeShader`. Used on devices below API 33 (or when
 * the shader cannot be created), where the shader renderer has nothing to draw and the call orb
 * would otherwise be a blank disc.
 */
internal class WispOrbSoftwareRenderer {
    private val stepper = WispOrbStepper()

    var config: LivingOrbConfig
        get() = stepper.config
        set(value) { stepper.config = value }
    var tuning: WispOrbTuning
        get() = stepper.tuning
        set(value) { stepper.tuning = value }
    var isStill: Boolean
        get() = stepper.isStill
        set(value) { stepper.isStill = value }

    val cells: FloatArray get() = stepper.cells
    val columns: Int get() = stepper.columns
    val uniforms: WispOrbUniforms get() = stepper.uniforms

    fun resetClock() {
        stepper.resetClock()
    }

    fun render(nowSeconds: Double, pixelWidth: Int, pixelHeight: Int, scale: Float): Boolean =
        stepper.step(nowSeconds, pixelWidth, pixelHeight, scale)
}

/** The AGSL-less fallback for [LivingOrbView] on API < 33 or when AGSL creation fails. */
@Composable
internal fun SoftwareLivingOrbView(
    config: LivingOrbConfig,
    modifier: Modifier = Modifier,
    isHidden: Boolean = false,
    bloom: (() -> LivingOrbBloom?)? = null,
) {
    LaunchedEffect(Unit) { WispOrbTunables.register() }
    val reduceMotion = rememberReduceMotion()
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val renderer = remember { WispOrbSoftwareRenderer() }
    val density = LocalDensity.current.density
    var size by remember { mutableStateOf(IntSize.Zero) }
    var frame by remember { mutableIntStateOf(0) }
    val currentConfig by rememberUpdatedState(config)
    val currentBloom by rememberUpdatedState(bloom)

    fun configure() {
        val bloomNow = currentBloom
        renderer.config = if (bloomNow != null) currentConfig.copy(bloom = bloomNow()) else currentConfig
        // Fewer, larger dots than the shader path: the same orb at a fraction of the draw calls.
        renderer.tuning = WispOrbTuning.current.software()
        renderer.isStill = reduceMotion
    }

    val isPaused = isHidden || !lifecycle.isAtLeast(Lifecycle.State.RESUMED)
    LaunchedEffect(renderer, isPaused, reduceMotion, size, density, if (reduceMotion) config else Unit) {
        if (size.width <= 0 || size.height <= 0) return@LaunchedEffect
        renderer.resetClock()
        if (isPaused) return@LaunchedEffect
        if (reduceMotion) {
            configure()
            if (renderer.render(System.nanoTime() / 1e9, size.width, size.height, density)) frame++
            return@LaunchedEffect
        }
        while (true) {
            withFrameNanos { nanos ->
                configure()
                if (renderer.render(nanos / 1e9, size.width, size.height, density)) frame++
            }
        }
    }

    Canvas(
        modifier
            .onSizeChanged { size = it }
            .clearAndSetSemantics {},
    ) {
        @Suppress("UNUSED_EXPRESSION") frame
        if (renderer.columns < 1 || renderer.uniforms.data.isEmpty()) return@Canvas
        drawSoftwareWispOrb(renderer.cells, renderer.columns, renderer.uniforms)
    }
}

private const val SOFTWARE_COLUMNS = 28

internal fun WispOrbTuning.software(): WispOrbTuning {
    // Keep the orb's diameter and state curves, but spread the dots over a smaller lattice.
    val pitch = diameter / SOFTWARE_COLUMNS
    return copy(dotPitch = pitch.coerceIn(1.2f, 6f)).clamped()
}

private fun DrawScope.drawSoftwareWispOrb(cells: FloatArray, columns: Int, uniforms: WispOrbUniforms) {
    val count = columns * columns
    if (columns < 1 || cells.size < count * WispOrbCells.floatsPerCell) return
    val d = uniforms.data
    val centerX = d[WispOrbUniforms.view * 4]
    val centerY = d[WispOrbUniforms.view * 4 + 1]
    val ppp = d[WispOrbUniforms.view * 4 + 2]
    if (ppp <= 0f) return
    val pitch = d[WispOrbUniforms.grid * 4 + 1]
    val radiusPx = d[WispOrbUniforms.grid * 4 + 2] * ppp
    if (radiusPx <= 0.5f) return
    val center = Offset(centerX, centerY)

    val mixConfirm = d[WispOrbUniforms.mixB * 4].coerceIn(0f, 1f)
    val mixMuted = d[WispOrbUniforms.mixB * 4 + 1].coerceIn(0f, 1f)
    val tintBase = Color(
        d[WispOrbUniforms.tintBase * 4].coerceIn(0f, 1f),
        d[WispOrbUniforms.tintBase * 4 + 1].coerceIn(0f, 1f),
        d[WispOrbUniforms.tintBase * 4 + 2].coerceIn(0f, 1f),
    )
    val tintCore = Color(
        d[WispOrbUniforms.tintCore * 4].coerceIn(0f, 1f),
        d[WispOrbUniforms.tintCore * 4 + 1].coerceIn(0f, 1f),
        d[WispOrbUniforms.tintCore * 4 + 2].coerceIn(0f, 1f),
    )
    val glowStrength = d[WispOrbUniforms.glow * 4]
    val glowReach = d[WispOrbUniforms.glow * 4 + 1] * ppp
    val clipCorner = d[WispOrbUniforms.clipShape * 4]
    val clipBottom = d[WispOrbUniforms.clipShape * 4 + 2]
    val clipFade = d[WispOrbUniforms.clipShape * 4 + 3].coerceAtLeast(1e-3f)

    fun fadeAt(y: Float): Float =
        if (clipBottom >= 1e8f) 1f else ((clipBottom - y) / clipFade).coerceIn(0f, 1f)

    fun drawBody() {
        val plateBase = lerp(
            Color(15f / 255f, 16f / 255f, 20f / 255f),
            Color(44f / 255f, 16f / 255f, 18f / 255f),
            mixConfirm * 0.65f,
        )
        val plate = lerp(plateBase, Color(26f / 255f, 14f / 255f, 16f / 255f), mixMuted)
        drawCircle(plate, radius = radiusPx, center = center, alpha = 0.94f * fadeAt(centerY))

        if (glowStrength > 0.004f && glowReach > 1f) {
            val mid = lerp(tintBase, tintCore, 0.5f)
            val brush = Brush.radialGradient(
                colors = listOf(mid.copy(alpha = glowStrength.coerceIn(0f, 1f)), tintBase.copy(alpha = 0f)),
                center = center,
                radius = min(glowReach, radiusPx),
            )
            drawCircle(brush, radius = min(glowReach, radiusPx), center = center)
        }

        val off = (columns - 1) * 0.5f
        for (gy in 0 until columns) {
            for (gx in 0 until columns) {
                val c8 = (gy * columns + gx) * WispOrbCells.floatsPerCell
                val dotA = cells[c8 + 2]
                val haloA = cells[c8 + 3]
                if (dotA <= 0.002f && haloA <= 0.002f) continue
                val x = centerX + (gx - off) * pitch * ppp
                val y = centerY + (gy - off) * pitch * ppp
                val fade = fadeAt(y)
                if (fade <= 0.001f) continue
                val color = Color(
                    cells[c8 + 4].coerceIn(0f, 1f),
                    cells[c8 + 5].coerceIn(0f, 1f),
                    cells[c8 + 6].coerceIn(0f, 1f),
                )
                val at = Offset(x, y)
                if (haloA > 0.002f) {
                    val haloR = cells[c8 + 1] * ppp
                    if (haloR > 0.05f) drawCircle(color, radius = haloR, center = at, alpha = (haloA * fade).coerceIn(0f, 1f))
                }
                val dotR = cells[c8] * ppp
                if (dotA > 0.002f && dotR > 0.05f) {
                    drawCircle(color, radius = dotR, center = at, alpha = (dotA * fade).coerceIn(0f, 1f))
                }
            }
        }

        if (mixMuted > 1e-3f) {
            drawCircle(
                Color(248f / 255f, 113f / 255f, 113f / 255f),
                radius = radiusPx,
                center = center,
                alpha = 0.55f * mixMuted,
                style = Stroke(width = max(1f, 1.5f * ppp)),
            )
        }
    }

    if (clipCorner >= 0f) {
        val l = d[WispOrbUniforms.clipRect * 4]
        val t = d[WispOrbUniforms.clipRect * 4 + 1]
        val r = d[WispOrbUniforms.clipRect * 4 + 2]
        val b = d[WispOrbUniforms.clipRect * 4 + 3]
        clipRect(l, t, r, b) { drawBody() }
    } else {
        drawBody()
    }
}
