package com.pulsedeck.hud.engine

import android.app.Activity
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateIntOffsetAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.IntOffset
import androidx.palette.graphics.Palette
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random

enum class OledMode {
    ACTIVE,
    PASSIVE
}

class OledPreservationEngine(
    private val scope: CoroutineScope,
    var activeCooldownSec: Int = 30,
    var driftIntervalSec: Int = 60,
    driftRadiusPx: Float = 64f
) {
    private val _mode = MutableStateFlow(OledMode.ACTIVE)
    val mode: StateFlow<OledMode> = _mode.asStateFlow()

    private val _driftOffset = MutableStateFlow(IntOffset.Zero)
    val driftOffset: StateFlow<IntOffset> = _driftOffset.asStateFlow()

    private val _topEdgeDriftOffset = MutableStateFlow(IntOffset.Zero)
    val topEdgeDriftOffset: StateFlow<IntOffset> = _topEdgeDriftOffset.asStateFlow()

    private val _bottomEdgeDriftOffset = MutableStateFlow(IntOffset.Zero)
    val bottomEdgeDriftOffset: StateFlow<IntOffset> = _bottomEdgeDriftOffset.asStateFlow()

    private val _ambientColor = MutableStateFlow<Color?>(null)
    val ambientColor: StateFlow<Color?> = _ambientColor.asStateFlow()

    private val lastInteractionTime = AtomicLong(System.currentTimeMillis())
    private val passiveModeLocked = AtomicBoolean(false)
    private var lastArtBase64: String? = null

    var driftRadiusPx: Float = driftRadiusPx
        set(value) {
            field = value
            updateBounds()
        }

    private var currentWidthPx: Int = 1920
    private var currentHeightPx: Int = 1080

    var maxDriftX: Int = 36
        private set
    var maxDriftY: Int = 24
        private set

    init {
        updateBounds()
        startLifecycleLoop()
        startDriftLoop()
    }

    private fun resetDriftOffsets() {
        _driftOffset.value = IntOffset.Zero
        _topEdgeDriftOffset.value = IntOffset.Zero
        _bottomEdgeDriftOffset.value = IntOffset.Zero
    }

    fun setPassiveModeLocked(locked: Boolean) {
        passiveModeLocked.set(locked)
        lastInteractionTime.set(System.currentTimeMillis())
        if (locked && _mode.value != OledMode.ACTIVE) {
            _mode.value = OledMode.ACTIVE
            resetDriftOffsets()
        }
    }

    fun onUserInteraction() {
        lastInteractionTime.set(System.currentTimeMillis())
        if (_mode.value == OledMode.PASSIVE) {
            _mode.value = OledMode.ACTIVE
            resetDriftOffsets()
        }
    }

    fun updateAlbumArt(artBase64: String?) {
        if (artBase64 == lastArtBase64) return
        lastArtBase64 = artBase64

        if (artBase64.isNullOrEmpty()) {
            _ambientColor.value = null
            return
        }

        scope.launch(Dispatchers.Default) {
            try {
                val bytes = Base64.decode(artBase64, Base64.DEFAULT)
                val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                if (bitmap != null) {
                    val palette = Palette.from(bitmap).generate()
                    val swatch = palette.vibrantSwatch
                        ?: palette.lightVibrantSwatch
                        ?: palette.darkVibrantSwatch
                        ?: palette.dominantSwatch
                        ?: palette.mutedSwatch

                    if (swatch != null) {
                        val hsl = swatch.hsl
                        val boostedSat = hsl[1].coerceAtLeast(0.45f)
                        val boostedLight = hsl[2].coerceIn(0.28f, 0.55f)
                        _ambientColor.value = Color.hsl(hsl[0], boostedSat, boostedLight)
                    } else {
                        _ambientColor.value = null
                    }
                } else {
                    _ambientColor.value = null
                }
            } catch (_: Exception) {
                _ambientColor.value = null
            }
        }
    }

    private fun startLifecycleLoop() {
        scope.launch(Dispatchers.Default) {
            while (isActive) {
                delay(1000)
                val now = System.currentTimeMillis()
                val idle = !passiveModeLocked.get() && (now - lastInteractionTime.get()) > (activeCooldownSec * 1000L)

                if (idle) {
                    if (_mode.value != OledMode.PASSIVE) {
                        _mode.value = OledMode.PASSIVE
                        generateNextDrift()
                    }
                } else {
                    if (_mode.value != OledMode.ACTIVE) {
                        _mode.value = OledMode.ACTIVE
                        resetDriftOffsets()
                    }
                }
            }
        }
    }

    private fun startDriftLoop() {
        scope.launch(Dispatchers.Default) {
            while (isActive) {
                delay((driftIntervalSec * 1000L).coerceAtLeast(10_000L))
                if (_mode.value == OledMode.PASSIVE) {
                    generateNextDrift()
                }
            }
        }
    }

    fun setDynamicBounds(widthPx: Int, heightPx: Int) {
        currentWidthPx = widthPx
        currentHeightPx = heightPx
        updateBounds()
    }

    private fun updateBounds() {
        val radius = driftRadiusPx.toInt().coerceAtLeast(10)
        maxDriftX = radius.coerceAtMost((currentWidthPx * 0.12f).toInt().coerceAtLeast(20))
        maxDriftY = (radius * 0.65f).toInt().coerceAtMost((currentHeightPx * 0.12f).toInt().coerceAtLeast(15))
    }

    private fun pickRandomOffset(
        prev: IntOffset,
        minX: Int,
        maxX: Int,
        minY: Int,
        maxY: Int,
        minJump: Int
    ): IntOffset {
        var bestDx = 0
        var bestDy = 0
        var maxDist = -1.0

        for (attempt in 0 until 16) {
            val candidateX = Random.nextInt(minX, maxX + 1)
            val candidateY = Random.nextInt(minY, maxY + 1)
            val dist = kotlin.math.hypot(
                (candidateX - prev.x).toDouble(),
                (candidateY - prev.y).toDouble()
            )
            if (dist > maxDist) {
                maxDist = dist
                bestDx = candidateX
                bestDy = candidateY
            }
            if (dist >= minJump) {
                bestDx = candidateX
                bestDy = candidateY
                break
            }
        }

        return IntOffset(bestDx, bestDy)
    }

    private fun generateNextDrift() {
        val minJump = (maxDriftX * 0.4f).toInt().coerceAtLeast(15)
        _driftOffset.value = pickRandomOffset(
            prev = _driftOffset.value,
            minX = -maxDriftX,
            maxX = maxDriftX,
            minY = -maxDriftY,
            maxY = maxDriftY,
            minJump = minJump
        )

        val edgeMaxX = (maxDriftX * 1.5f).toInt().coerceAtMost((currentWidthPx * 0.18f).toInt().coerceAtLeast(24))
        val edgeMaxY = (maxDriftY * 0.45f).toInt().coerceIn(6, 22)
        val edgeMinJump = (edgeMaxX * 0.35f).toInt().coerceAtLeast(12)

        _topEdgeDriftOffset.value = pickRandomOffset(
            prev = _topEdgeDriftOffset.value,
            minX = -edgeMaxX,
            maxX = edgeMaxX,
            minY = 0,
            maxY = edgeMaxY,
            minJump = edgeMinJump
        )

        _bottomEdgeDriftOffset.value = pickRandomOffset(
            prev = _bottomEdgeDriftOffset.value,
            minX = -edgeMaxX,
            maxX = edgeMaxX,
            minY = -edgeMaxY,
            maxY = 0,
            minJump = edgeMinJump
        )
    }

    fun applyRefreshRateLock(activity: Activity, force120Hz: Boolean) {
        try {
            val window = activity.window
            val targetHz = if (force120Hz) 120f else 60f
            val params = window.attributes
            params.preferredRefreshRate = targetHz
            window.attributes = params
        } catch (_: Exception) {
            // Ignore if display mode switching is not supported
        }
    }
}

@Composable
private fun Modifier.animatedDrift(offsetFlow: StateFlow<IntOffset>, label: String): Modifier {
    val currentOffset by offsetFlow.collectAsState()
    val animatedOffset by animateIntOffsetAsState(
        targetValue = currentOffset,
        animationSpec = tween(durationMillis = 2400, easing = FastOutSlowInEasing),
        label = label
    )

    return this.offset { animatedOffset }
}

@Composable
fun Modifier.burnInDrift(engine: OledPreservationEngine): Modifier =
    animatedDrift(engine.driftOffset, "OledBurnInDrift")

@Composable
fun Modifier.topEdgeBurnInDrift(engine: OledPreservationEngine): Modifier =
    animatedDrift(engine.topEdgeDriftOffset, "OledTopEdgeBurnInDrift")

@Composable
fun Modifier.bottomEdgeBurnInDrift(engine: OledPreservationEngine): Modifier =
    animatedDrift(engine.bottomEdgeDriftOffset, "OledBottomEdgeBurnInDrift")
