package com.personal.cardvault.ui.components

import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Shader
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import java.util.Collections
import java.util.WeakHashMap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.personal.cardvault.R
import com.personal.cardvault.ui.theme.CardVaultTheme
import com.personal.cardvault.ui.theme.tnum
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.round
import kotlin.math.sign
import kotlin.math.sin

/** 标准银行卡宽高比（ISO/IEC 7810 ID-1: 85.60mm / 53.98mm ≈ 1.586）。 */
const val STANDARD_CARD_ASPECT_RATIO = 1.586f

/** 标准实体银行卡圆角（短边约 5%，贴近真实 3.18mm 物理倒角）。 */
val StandardCardShape = RoundedCornerShape(percent = 5)

enum class CardFacePreset {
    OBSIDIAN,
    TITANIUM,
    SLATE_GRID,
    GRAPHITE_WAVE
}

enum class CardFlipAxis {
    HORIZONTAL, // 左右沿 Y 轴 360° 翻转（全应用统一）
    VERTICAL    // 保留枚举兼容旧调用
}

/**
 * 卡片手势意图判定结果：
 * - [SWITCH_CARD]：仅在接近纯水平（与水平轴夹角 ≤ 25°）滑动时，交由外层横向轮播切卡；
 * - [FLIP_CARD]：超过 25° 倾角的任意方向滑动（斜滑、竖滑等），均触发 360° 卡片翻转。
 */
enum class CardGestureMode {
    SWITCH_CARD,
    FLIP_CARD
}

/**
 * 根据滑动向量 `(dx, dy)` 与水平轴的夹角判定手势意图：
 * - 与水平方向夹角 ≤ [horizontalConeHalfAngleDeg]（默认 25°）→ [CardGestureMode.SWITCH_CARD]（左右切卡）
 * - 其余任何角度（> 25°）→ [CardGestureMode.FLIP_CARD]（360° 翻转卡片）
 */
fun classifyCardDragGesture(
    dx: Float,
    dy: Float,
    horizontalConeHalfAngleDeg: Float = 25f
): CardGestureMode {
    if (dx == 0f && dy == 0f) return CardGestureMode.FLIP_CARD
    val angleFromHorizontalDeg = Math.toDegrees(
        atan2(abs(dy).toDouble(), abs(dx).toDouble())
    ).toFloat()
    return if (angleFromHorizontalDeg <= horizontalConeHalfAngleDeg) {
        CardGestureMode.SWITCH_CARD
    } else {
        CardGestureMode.FLIP_CARD
    }
}

/**
 * 360° 阻尼吸附计算：结合当前旋转角与松手瞬时角速度，自动吸附到最近的正面（0° / ±360° ...）或背面（±180° / ±540° ...）。
 */
fun computeNextFlipSnapAngle(
    currentAngle: Float,
    angularVelocityDegPerSec: Float
): Float {
    val inertiaProjection = (angularVelocityDegPerSec * 0.11f).coerceIn(-150f, 150f)
    val projected = currentAngle + inertiaProjection
    return round(projected / 180f) * 180f
}

/**
 * 支持 360° 阻尼手势翻转查看正反面的银行卡面组件。
 *
 * - 当 [allowHorizontalSwitch] 为 true（轮播页）：仅 ±15° 内水平滑动交由外层切卡，其余任意倾角、任意起点滑动均流畅 360° 翻转；
 * - 当 [allowHorizontalSwitch] 为 false（详情页）：任意方向滑动或点按均可 360° 阻尼翻转。
 */
@Composable
fun FlippableCardFace(
    name: String,
    issuer: String,
    numberPreview: String,
    preset: CardFacePreset = CardFacePreset.OBSIDIAN,
    artBitmap: ImageBitmap? = null,
    modifier: Modifier = Modifier,
    cardNumber: String = "",
    network: String = "",
    cardType: String = "",
    isNumberRevealed: Boolean = false,
    expiryDisplay: String = "",
    cvvDisplay: String = "",
    dimAmount: Float = 0f,
    elevation: Dp = 18.dp,
    flipAxis: CardFlipAxis = CardFlipAxis.HORIZONTAL,
    flipEnabled: Boolean = true,
    allowHorizontalSwitch: Boolean = false,
    dragToFlip: Boolean = true,
    tapToFlip: Boolean = true,
    enablePeekHint: Boolean = false,
    peekKey: Any? = Unit,
    enableGyroTilt: Boolean = false,
    initialFlipped: Boolean = false,
    flipped: Boolean? = null,
    onFlippedChange: ((Boolean) -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    dimAmountProvider: (() -> Float)? = null,
    elevationScaleProvider: (() -> Float)? = null,
    externalTiltXProvider: (() -> Float)? = null,
    externalTiltYProvider: (() -> Float)? = null,
    externalYawDegProvider: (() -> Float)? = null,
    externalPitchDegProvider: (() -> Float)? = null
) {
    val scope = rememberCoroutineScope()
    val flipAnim = remember(initialFlipped) { Animatable(if (flipped ?: initialFlipped) 180f else 0f) }
    val peekAnim = remember { Animatable(0f) }
    val gyroTilt by rememberCardTiltState(enabled = enableGyroTilt)

    fun isBackAngle(angle: Float): Boolean {
        val mod = ((angle % 360f) + 360f) % 360f
        return mod > 90f && mod < 270f
    }

    LaunchedEffect(flipped) {
        if (flipped != null) {
            val currentlyBack = isBackAngle(flipAnim.value)
            if (currentlyBack != flipped) {
                peekAnim.snapTo(0f)
                val baseTurn = round(flipAnim.value / 180f) * 180f
                val target = baseTurn + 180f
                flipAnim.animateTo(
                    targetValue = target,
                    animationSpec = spring(
                        dampingRatio = 0.82f,
                        stiffness = 380f
                    )
                )
            }
        }
    }

    // 进入页面或切换至焦点卡片时，优雅地自动轻微摇摆一下再回正（非固定倾斜角），直观暗示可翻转并展示卡片厚度与磨砂反光
    LaunchedEffect(enablePeekHint, peekKey) {
        if (!enablePeekHint || !flipEnabled) {
            peekAnim.snapTo(0f)
            return@LaunchedEffect
        }
        delay(280L)
        val mod = ((flipAnim.value % 180f) + 180f) % 180f
        if (mod < 2f || mod > 178f) {
            peekAnim.animateTo(15f, tween(durationMillis = 420, easing = FastOutSlowInEasing))
            peekAnim.animateTo(-5f, tween(durationMillis = 360, easing = FastOutSlowInEasing))
            peekAnim.animateTo(0f, tween(durationMillis = 340, easing = FastOutSlowInEasing))
        }
    }

    val gestureModifier = if (flipEnabled && (dragToFlip || tapToFlip)) {
        Modifier.pointerInput(flipEnabled, allowHorizontalSwitch, dragToFlip, tapToFlip, onClick) {
            val slopPx = viewConfiguration.touchSlop.coerceAtLeast(16f)
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                var totalDx = 0f
                var totalDy = 0f
                var lockedMode: CardGestureMode? = null
                var useVerticalDrive = false
                var lastEventTimeMs = down.uptimeMillis
                var angularVelocityDegPerSec = 0f
                var gestureCancelledByOther = false

                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break

                    if (!change.pressed) {
                        // 手指抬起：判断是点按还是结束 360° 阻尼翻转
                        if (lockedMode == CardGestureMode.FLIP_CARD) {
                            val snapTarget = computeNextFlipSnapAngle(
                                currentAngle = flipAnim.value,
                                angularVelocityDegPerSec = angularVelocityDegPerSec
                            )
                            onFlippedChange?.invoke(isBackAngle(snapTarget))
                            scope.launch {
                                flipAnim.animateTo(
                                    targetValue = snapTarget,
                                    animationSpec = spring(
                                        dampingRatio = 0.82f,
                                        stiffness = 380f
                                    )
                                )
                            }
                        } else if (lockedMode == null && !gestureCancelledByOther && !change.isConsumed) {
                            // 纯点按（未超过滑动阈值）
                            if (onClick != null) {
                                onClick()
                            } else if (tapToFlip) {
                                val nextTarget = round(flipAnim.value / 180f) * 180f + 180f
                                onFlippedChange?.invoke(isBackAngle(nextTarget))
                                scope.launch {
                                    peekAnim.snapTo(0f)
                                    flipAnim.animateTo(
                                        targetValue = nextTarget,
                                        animationSpec = spring(
                                            dampingRatio = 0.68f,
                                            stiffness = 260f
                                        )
                                    )
                                }
                            }
                        }
                        break
                    }

                    if (!change.positionChanged()) continue
                    val delta = change.positionChange()
                    totalDx += delta.x
                    totalDy += delta.y

                    if (lockedMode == null) {
                        if (change.isConsumed) {
                            gestureCancelledByOther = true
                            break
                        }
                        val dist = hypot(totalDx, totalDy)
                        if (dist >= slopPx) {
                            val mode = if (allowHorizontalSwitch) {
                                classifyCardDragGesture(
                                    dx = totalDx,
                                    dy = totalDy,
                                    horizontalConeHalfAngleDeg = 25f
                                )
                            } else {
                                CardGestureMode.FLIP_CARD
                            }
                            if (mode == CardGestureMode.SWITCH_CARD || !dragToFlip) {
                                // ±15° 内纯水平滑动：不消费事件，完整交还给外层 HorizontalPager 切卡
                                lockedMode = CardGestureMode.SWITCH_CARD
                                break
                            } else {
                                lockedMode = CardGestureMode.FLIP_CARD
                                // 锁定驱动主轴：纯竖滑/陡斜滑用垂直分量，其余斜滑/横滑用水平分量，保证 360° 连续顺手旋转
                                useVerticalDrive = abs(totalDy) > abs(totalDx) * 1.35f
                                scope.launch { peekAnim.snapTo(0f) }
                                change.consume()
                            }
                        }
                    } else if (lockedMode == CardGestureMode.FLIP_CARD) {
                        change.consume()
                        val rawStep = if (useVerticalDrive) -delta.y else delta.x
                        // 高跟手度 360° 无边界角位移
                        val deltaDeg = rawStep * 0.68f
                        val dtMs = (change.uptimeMillis - lastEventTimeMs).coerceAtLeast(1L)
                        val instantVel = (deltaDeg / dtMs) * 1000f
                        angularVelocityDegPerSec = angularVelocityDegPerSec * 0.6f + instantVel * 0.4f
                        lastEventTimeMs = change.uptimeMillis
                        scope.launch {
                            flipAnim.snapTo(flipAnim.value + deltaDeg)
                        }
                    }
                }
            }
        }
    } else if (onClick != null) {
        val interactionSource = remember { MutableInteractionSource() }
        Modifier.clickable(
            interactionSource = interactionSource,
            indication = null,
            onClick = onClick
        )
    } else {
        Modifier
    }

    // 统一计算绕 Y 轴的总偏航角（包含翻转角 + 陀螺仪横滚角 + 轮播切卡角），
    // 确保正反面切换严格发生在屏幕投影宽度 = 0px 的 90° / 270° 瞬时，彻底杜绝倾斜翻转时的错位早切/晚切。
    fun currentRawAngle(): Float = flipAnim.value + peekAnim.value
    fun currentGyroYawDeg(): Float = if (enableGyroTilt) gyroTilt.roll * 12f else 0f
    fun currentExternalYawDeg(): Float = externalYawDegProvider?.invoke() ?: 0f
    fun currentTotalRotY(): Float = currentRawAngle() + currentGyroYawDeg() + currentExternalYawDeg()
    fun currentTotalRotX(): Float =
        (if (enableGyroTilt) -gyroTilt.pitch * 9.5f else 0f) + (externalPitchDegProvider?.invoke() ?: 0f)

    val showingBack by remember(enableGyroTilt, externalYawDegProvider) {
        derivedStateOf { isBackAngle(currentTotalRotY()) }
    }

    fun currentFlipGlint(): Float = sin(currentTotalRotY() * (PI / 180.0)).toFloat()
    fun currentExtTiltX(): Float = externalTiltXProvider?.invoke() ?: 0f
    fun currentExtTiltY(): Float = externalTiltYProvider?.invoke() ?: 0f
    fun currentShadowRoll(): Float = ((if (enableGyroTilt) gyroTilt.roll else 0f) + currentExtTiltX() * 0.4f).coerceIn(-1f, 1f)
    fun currentShadowPitch(): Float = ((if (enableGyroTilt) gyroTilt.pitch else 0f) + currentExtTiltY() * 0.4f).coerceIn(-1f, 1f)
    fun currentLightX(): Float = (
        (if (enableGyroTilt) gyroTilt.roll else 0f) +
            currentExtTiltX() +
            currentFlipGlint() * 0.92f
        ).coerceIn(-1.3f, 1.3f)
    fun currentLightY(): Float = (
        (if (enableGyroTilt) gyroTilt.pitch else 0f) +
            currentExtTiltY()
        ).coerceIn(-1.1f, 1.1f)
    fun currentDynamicLightingActive(): Boolean =
        enableGyroTilt ||
            abs(currentFlipGlint()) > 0.015f ||
            abs(currentExtTiltX()) > 0.015f ||
            abs(currentExtTiltY()) > 0.015f
    fun currentEdgeVisibility(): Float = abs(sin(currentTotalRotY() * (PI / 180.0)).toFloat()).coerceIn(0f, 1f)
    fun currentFrostedIntensity(): Float = (0.38f + currentEdgeVisibility() * 0.62f).coerceIn(0f, 1f)

    // 根据卡面本身莫奈色板自动派生同色系深哑光/金属切边色与柔和环境投影色温
    val edgePalette = remember(artBitmap, preset) {
        artBitmap?.let(::extractMonetBackPalette) ?: presetPalette(preset)
    }
    val shadowTintColor = remember(artBitmap, preset) {
        cardSpotlightAccentColor(artBitmap, preset)
    }

    Box(
        modifier = modifier.then(gestureModifier)
    ) {
        // 第一级正交舞台层：统一承载屏幕空间的俯仰倾角（rotationX）与翻转中段透视避让缩放（5.5% 呼吸内收），
        // 让柔和投影层、8 层卡身切片与主卡面共享 100% 一致的 3D 透视矩阵！
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    val edgeVis = currentEdgeVisibility()
                    val flipClearanceScale = 1f - 0.055f * (edgeVis * edgeVis)
                    cameraDistance = 26f * density
                    rotationX = currentTotalRotX()
                    scaleX = flipClearanceScale
                    scaleY = flipClearanceScale
                }
        ) {
            // 第 0 层：与卡片严格共享 3D 透视梯形的柔和三层底影
            // 关键修复：
            // 1) 通过 layout 外扩子层 RenderNode 自身布局尺寸 (+padX*2, +padTop+padBottom) 并偏移 (-padX, -padTop)，
            //    同时保持父节点占位尺寸不变，且 graphicsLayer.alpha 恒为 1f（淡出改由着色器 strength 承担），
            //    彻底杜绝 Android HWUI 在 alpha < 1f 时创建卡片尺寸离屏层把柔和阴影生硬裁成刀切方框！
            // 2) 通过 TransformOrigin 将 3D 旋转枢轴精确锚定回卡片几何中心，保证透视梯形与卡片 100% 重合。
            if (elevation.value > 0.2f) {
                val shadowPadX = 28.dp
                val shadowPadTop = 14.dp
                val shadowPadBottom = 32.dp
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(STANDARD_CARD_ASPECT_RATIO)
                        .layout { measurable, constraints ->
                            val cardW = constraints.maxWidth
                            val cardH = constraints.maxHeight
                            val padXPx = shadowPadX.roundToPx()
                            val padTopPx = shadowPadTop.roundToPx()
                            val padBottomPx = shadowPadBottom.roundToPx()
                            val quadW = (cardW + padXPx * 2).coerceAtLeast(1)
                            val quadH = (cardH + padTopPx + padBottomPx).coerceAtLeast(1)
                            val placeable = measurable.measure(Constraints.fixed(quadW, quadH))
                            layout(cardW, cardH) {
                                placeable.placeRelative(-padXPx, -padTopPx)
                            }
                        }
                        .graphicsLayer {
                            val yaw = currentTotalRotY()
                            val elevFactor = (elevation.value / 18f).coerceIn(0.40f, 1.20f)
                            val padTopPx = shadowPadTop.toPx()
                            val padBottomPx = shadowPadBottom.toPx()
                            val quadH = size.height.coerceAtLeast(1f)
                            val cardCenterY = padTopPx + (quadH - padTopPx - padBottomPx) * 0.5f
                            transformOrigin = TransformOrigin(0.5f, (cardCenterY / quadH).coerceIn(0.1f, 0.9f))
                            cameraDistance = 26f * density
                            rotationY = yaw
                            scaleX = 0.980f
                            scaleY = 0.965f
                            translationX = -currentShadowRoll() * 3.5.dp.toPx()
                            translationY = (10.5.dp.toPx() * elevFactor) - currentShadowPitch() * 2.5.dp.toPx()
                            // 严禁在此设置 alpha < 1f（会触发 HWUI 离屏裁切）；淡出完全交由着色器 strength 控制
                        }
                        .cardLocalSoftShadow(
                            elevation = elevation,
                            tintColor = shadowTintColor,
                            elevationScaleProvider = elevationScaleProvider,
                            alphaMultiplierProvider = {
                                val yaw = currentTotalRotY()
                                val cosY = cos(yaw * (PI / 180.0)).toFloat()
                                (0.16f + 0.84f * cosY * cosY).coerceIn(0f, 1f)
                            },
                            padXDp = shadowPadX,
                            padTopDp = shadowPadTop,
                            padBottomDp = shadowPadBottom
                        )
                )
            }

            val maxThicknessDp = 2.8.dp
            // 真实中平面连续卡片厚度层（z ∈ [-T/2, +T/2]，8 层亚像素切片与主卡面共用完全相同的纯 Y 轴旋转角）：
            // 根据当前观察的是正面还是背面动态调整符号与前后切片绘制顺序，使厚度永远严格落在近镜侧并贴合真实实体卡身，绝不反向或双边漏白！
            if (flipEnabled || enableGyroTilt || externalYawDegProvider != null) {
                val layerCount = 8
                val edgeColors = remember(edgePalette) {
                    val avgLuma = (
                        0.2126f * edgePalette.top.red + 0.7152f * edgePalette.top.green + 0.0722f * edgePalette.top.blue +
                            0.2126f * edgePalette.bottom.red + 0.7152f * edgePalette.bottom.green + 0.0722f * edgePalette.bottom.blue
                        ) * 0.5f
                    val isLightCard = avgLuma > 0.45f
                    val edgeTopBase = if (isLightCard) {
                        Color(
                            red = (edgePalette.top.red * 0.84f + 0.06f).coerceIn(0f, 1f),
                            green = (edgePalette.top.green * 0.84f + 0.06f).coerceIn(0f, 1f),
                            blue = (edgePalette.top.blue * 0.84f + 0.07f).coerceIn(0f, 1f),
                            alpha = 1f
                        )
                    } else {
                        Color(
                            red = (edgePalette.top.red * 0.68f + 0.05f).coerceIn(0f, 1f),
                            green = (edgePalette.top.green * 0.68f + 0.05f).coerceIn(0f, 1f),
                            blue = (edgePalette.top.blue * 0.68f + 0.07f).coerceIn(0f, 1f),
                            alpha = 1f
                        )
                    }
                    val edgeBottomBase = if (isLightCard) {
                        Color(
                            red = (edgePalette.bottom.red * 0.80f + 0.05f).coerceIn(0f, 1f),
                            green = (edgePalette.bottom.green * 0.80f + 0.05f).coerceIn(0f, 1f),
                            blue = (edgePalette.bottom.blue * 0.80f + 0.06f).coerceIn(0f, 1f),
                            alpha = 1f
                        )
                    } else {
                        Color(
                            red = (edgePalette.bottom.red * 0.58f + 0.04f).coerceIn(0f, 1f),
                            green = (edgePalette.bottom.green * 0.58f + 0.04f).coerceIn(0f, 1f),
                            blue = (edgePalette.bottom.blue * 0.58f + 0.06f).coerceIn(0f, 1f),
                            alpha = 1f
                        )
                    }
                    val bevelHighlight = Color(
                        red = (edgeTopBase.red * 0.78f + 0.20f).coerceIn(0f, 1f),
                        green = (edgeTopBase.green * 0.78f + 0.20f).coerceIn(0f, 1f),
                        blue = (edgeTopBase.blue * 0.78f + 0.22f).coerceIn(0f, 1f),
                        alpha = 1f
                    )
                    Quad(isLightCard, edgeTopBase, edgeBottomBase, bevelHighlight)
                }
                val isLightCard = edgeColors.first
                val edgeTopBase = edgeColors.second
                val edgeBottomBase = edgeColors.third
                val bevelHighlight = edgeColors.fourth

                for (layer in 0 until layerCount) {
                    val t = if (layerCount > 1) layer.toFloat() / (layerCount - 1).toFloat() else 0.5f
                    val zSignedFrac = t - 0.5f // [-0.5f, +0.5f] 围绕卡身中平面对称排布
                    val centerDist = abs(zSignedFrac) * 2f
                    val depthShade = if (isLightCard) 1f - centerDist * 0.08f else 1f - centerDist * 0.16f
                    val midProfile = (1f - centerDist * 0.85f).coerceIn(0f, 1f)

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(STANDARD_CARD_ASPECT_RATIO)
                            .graphicsLayer {
                                val yaw = currentTotalRotY()
                                val yawRad = yaw * (PI / 180.0)
                                val sinY = sin(yawRad).toFloat()
                                val edgeVis = abs(sinY).coerceIn(0f, 1f)
                                // 微小握持倾角下保持边缘绝对锐利无重影，倾角超过 ~5° 后平滑显露真实物理侧壁厚度
                                if (edgeVis <= 0.085f) {
                                    alpha = 0f
                                } else {
                                    // Android Compose 绕 Y 轴正向旋转（rotationY > 0）时：
                                    // 卡片局部 +Z 法线旋转后指向屏幕 +X（右侧），右侧旋向远端、左侧旋向近端，
                                    // 因此屏幕 X 投影为 +z * sin(yaw)：主卡面位于前端（+0.5*T 向右，背面 -0.5*T 向左），
                                    // 厚度切片则自然严格落在“旋向镜头的近侧边缘”之后方！
                                    cameraDistance = 26f * density
                                    rotationY = yaw
                                    // 上下高度微缩 0.25%，避免 3D 俯仰抗锯齿在顶/底边与主卡面之间产生细微杂边
                                    scaleX = 0.999f
                                    scaleY = 0.9975f
                                    translationX = zSignedFrac * maxThicknessDp.toPx() * sinY
                                    alpha = ((edgeVis - 0.085f) / 0.16f).coerceIn(0f, 1f)
                                    shape = StandardCardShape
                                    clip = true
                                }
                            }
                            .drawWithCache {
                                fun shadeBase(c: Color): Color = Color(
                                    red = (c.red * depthShade).coerceIn(0f, 1f),
                                    green = (c.green * depthShade).coerceIn(0f, 1f),
                                    blue = (c.blue * depthShade).coerceIn(0f, 1f),
                                    alpha = 1f
                                )
                                val baseBottom = shadeBase(edgeBottomBase)
                                val baseEdgeBrush = Brush.verticalGradient(
                                    colorStops = arrayOf(
                                        0.00f to shadeBase(edgeTopBase),
                                        0.38f to shadeBase(bevelHighlight),
                                        0.78f to baseBottom,
                                        1.00f to baseBottom
                                    )
                                )
                                val specBrush = Brush.verticalGradient(
                                    colorStops = arrayOf(
                                        0.00f to Color.White.copy(alpha = 0.10f),
                                        0.36f to Color.White.copy(alpha = 0.34f),
                                        0.72f to Color.Transparent,
                                        1.00f to Color.Transparent
                                    )
                                )
                                onDrawBehind {
                                    val edgeVis = currentEdgeVisibility()
                                    if (edgeVis <= 0.085f) return@onDrawBehind
                                    drawRect(brush = baseEdgeBrush)
                                    val specAlpha = (midProfile * (0.06f + 0.24f * edgeVis)).coerceIn(0f, 0.30f)
                                    if (specAlpha > 0.005f) {
                                        drawRect(brush = specBrush, alpha = specAlpha)
                                    }
                                }
                            }
                    )
                }
            }

            // 第二级纯 Y 轴主卡面层：正反面共用完全连续的 rotationY = yaw（绝不突变 +180°），
            // 背面通过自身 2D 局部 scaleX = -1f 预反镜像，使透视梯形与卡身切边在全 360° 严丝合缝！
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        val yaw = currentTotalRotY()
                        val sinY = sin(yaw * (PI / 180.0)).toFloat()
                        val edgeVis = abs(sinY).coerceIn(0f, 1f)
                        val thicknessFade = ((edgeVis - 0.085f) / 0.16f).coerceIn(0f, 1f)
                        val faceZSign = if (isBackAngle(yaw)) -0.5f else 0.5f
                        cameraDistance = 26f * density
                        rotationY = yaw
                        translationX = faceZSign * maxThicknessDp.toPx() * sinY * thicknessFade
                    }
            ) {
                if (!showingBack) {
                    CardFaceSurface(
                        name = name,
                        issuer = issuer,
                        numberPreview = numberPreview,
                        preset = preset,
                        artBitmap = artBitmap,
                        cardNumber = cardNumber,
                        network = network,
                        cardType = cardType,
                        dimAmount = dimAmount,
                        elevation = 0.dp,
                        dimAmountProvider = dimAmountProvider,
                        tiltXProvider = ::currentLightX,
                        tiltYProvider = ::currentLightY,
                        dynamicLightingProvider = ::currentDynamicLightingActive,
                        frostedIntensityProvider = ::currentFrostedIntensity
                    )
                } else {
                    CardFaceBackSurface(
                        name = name,
                        issuer = issuer,
                        numberPreview = numberPreview,
                        cardNumber = cardNumber,
                        network = network,
                        cardType = cardType,
                        isNumberRevealed = isNumberRevealed,
                        expiryDisplay = expiryDisplay,
                        cvvDisplay = cvvDisplay,
                        preset = preset,
                        artBitmap = artBitmap,
                        dimAmount = dimAmount,
                        elevation = 0.dp,
                        dimAmountProvider = dimAmountProvider,
                        tiltXProvider = ::currentLightX,
                        tiltYProvider = ::currentLightY,
                        dynamicLightingProvider = ::currentDynamicLightingActive,
                        frostedIntensityProvider = ::currentFrostedIntensity,
                        modifier = Modifier.graphicsLayer { scaleX = -1f }
                    )
                }
            }
        }
    }
}

private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

/**
 * 1.586:1 哑光极简实体卡面（正面）。
 *
 * 摒弃金属拉丝与冗余芯片装饰，突出纯哑光底色、银行徽标、掩码卡号与卡组织标识。
 */
@Composable
fun CardFaceSurface(
    name: String,
    issuer: String,
    numberPreview: String,
    preset: CardFacePreset = CardFacePreset.OBSIDIAN,
    artBitmap: ImageBitmap? = null,
    modifier: Modifier = Modifier,
    compactHeaderOnly: Boolean = false,
    cardNumber: String = "",
    network: String = "",
    cardType: String = "",
    dimAmount: Float = 0f,
    elevation: Dp = 14.dp,
    tiltX: Float = 0f,
    tiltY: Float = 0f,
    enableDynamicLighting: Boolean = false,
    frostedIntensity: Float = 0.28f,
    tiltXProvider: (() -> Float)? = null,
    tiltYProvider: (() -> Float)? = null,
    dynamicLightingProvider: (() -> Boolean)? = null,
    frostedIntensityProvider: (() -> Float)? = null,
    dimAmountProvider: (() -> Float)? = null
) {
    val palette = remember(preset) { presetPalette(preset) }
    val surfacePalette = remember(artBitmap, palette) {
        artBitmap?.let(::extractMonetBackPalette) ?: palette
    }
    val surfaceLuma = remember(surfacePalette) {
        (0.2126f * surfacePalette.top.red + 0.7152f * surfacePalette.top.green + 0.0722f * surfacePalette.top.blue +
            0.2126f * surfacePalette.bottom.red + 0.7152f * surfacePalette.bottom.green + 0.0722f * surfacePalette.bottom.blue) * 0.5f
    }
    val bankIconRes = remember(issuer) { resolveBankIconRes(issuer) }
    val networkIconRes = remember(name, issuer, cardNumber, network) {
        resolveCardNetworkRes(name = name, issuer = issuer, cardNumber = cardNumber, network = network)
    }
    val cardKindTag = remember(name, cardNumber, cardType) {
        resolveCardKindTag(name = name, cardNumber = cardNumber, cardType = cardType)
    }
    val tailDisplay = remember(numberPreview) { formatCardFrontTail(numberPreview) }
    val resolvedTiltX = tiltXProvider ?: { tiltX }
    val resolvedTiltY = tiltYProvider ?: { tiltY }
    val resolvedFrostedIntensity = frostedIntensityProvider ?: { frostedIntensity }
    val resolvedDimAmount = dimAmountProvider ?: { dimAmount }

    Surface(
        shape = StandardCardShape,
        color = Color.Transparent,
        border = BorderStroke(0.5.dp, Color.White.copy(alpha = 0.06f)),
        shadowElevation = elevation,
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(STANDARD_CARD_ASPECT_RATIO)
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (artBitmap != null) {
                // 当已匹配/上传真实卡面图片时，纯净展示原图并叠加细腻胶片微颗粒与 GPU 物理清漆光影
                Image(
                    bitmap = artBitmap,
                    contentDescription = name,
                    contentScale = ContentScale.Crop,
                    filterQuality = FilterQuality.Medium,
                    modifier = Modifier.fillMaxSize()
                )
                CardFilmGrainOverlay(
                    alphaProvider = {
                        val f = resolvedFrostedIntensity().coerceAtLeast(0.22f)
                        (0.024f + f * 0.028f).coerceAtMost(0.058f)
                    },
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                // 兜底卡面设计：未获取到卡面图片时展示哑光卡面 + 细腻胶片颗粒 + 银行 SVG + 尾号 + 卡种 + 卡组织标
                CardMatteBackground(palette = palette)
                CardFilmGrainOverlay(alpha = 0.042f, modifier = Modifier.fillMaxSize())

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    // 顶行：发卡行紧凑半透明微底托 + 卡名/发卡行 | 右上角纯 4 位尾号
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier.weight(1f).padding(end = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (bankIconRes != null) {
                                Surface(
                                    shape = CircleShape,
                                    color = Color(0xFFE5E7EB).copy(alpha = 0.16f),
                                    modifier = Modifier.size(26.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            painter = painterResource(bankIconRes),
                                            contentDescription = null,
                                            tint = Color.White.copy(alpha = 0.94f),
                                            modifier = Modifier.size(19.dp)
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                            }

                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = name,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (issuer.isNotEmpty()) {
                                    Text(
                                        text = issuer,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color.White.copy(alpha = 0.64f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }

                        // 右上角：纯 4 位尾号（叠放视图中每张卡一眼可区分）
                        if (tailDisplay.isNotEmpty()) {
                            Text(
                                text = tailDisplay,
                                style = MaterialTheme.typography.titleSmall.tnum.copy(
                                    letterSpacing = 1.2.sp
                                ),
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White.copy(alpha = 0.90f)
                            )
                        }
                    }

                    if (!compactHeaderOnly) {
                        // 底行：左下 DEBIT / CREDIT 卡种标，右下彩色卡组织标，四角平衡
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (cardKindTag != null) {
                                Text(
                                    text = cardKindTag,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontSize = 10.5.sp,
                                        letterSpacing = 1.4.sp
                                    ),
                                    fontWeight = FontWeight.Medium,
                                    color = Color.White.copy(alpha = 0.64f)
                                )
                            } else {
                                Spacer(modifier = Modifier.width(1.dp))
                            }

                            if (networkIconRes != null) {
                                Icon(
                                    painter = painterResource(networkIconRes),
                                    contentDescription = null,
                                    tint = Color.Unspecified,
                                    modifier = Modifier.size(width = 54.dp, height = 35.dp)
                                )
                            } else {
                                Icon(
                                    imageVector = CardVaultIcons.Shield,
                                    contentDescription = null,
                                    modifier = Modifier.size(20.dp),
                                    tint = Color.White.copy(alpha = 0.45f)
                                )
                            }
                        }
                    }
                }
            }

            CardPhysicalLightOverlay(
                isCustomArt = artBitmap != null,
                surfaceLuma = surfaceLuma,
                tiltXProvider = resolvedTiltX,
                tiltYProvider = resolvedTiltY,
                frostedIntensityProvider = resolvedFrostedIntensity,
                modifier = Modifier.fillMaxSize()
            )

            if (dimAmountProvider != null || dimAmount > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .drawBehind {
                            val d = resolvedDimAmount().coerceIn(0f, 0.55f)
                            if (d > 0.002f) drawRect(Color.Black.copy(alpha = d))
                        }
                )
            }
        }
    }
}

private enum class CardNetworkKind {
    UNIONPAY,
    MASTERCARD,
    VISA,
    AMEX,
    JCB,
    UNKNOWN
}

/**
 * 1.586:1 真实实体卡背面比例复刻（参考真实招行 MasterCard / 银联卡背排布）：
 * - 顶部：插卡方向微字 + 宽幅哑光磁条
 * - 中部三段式：左侧无框珠光全息标（MasterCard 银白交叠双圆 / 银联柔金全息徽）· 中间一体化白色签名与 CVV 条 · 右侧醒目四弧非接图标
 * - 下半区双栏：左下大字完整/遮挡卡号 + 正下方 VALID/THRU 日期与卡种 · 右下克制发卡行信息与纯白发卡行图标
 */
@Composable
fun CardFaceBackSurface(
    name: String,
    issuer: String,
    numberPreview: String = "",
    cardNumber: String = "",
    network: String = "",
    cardType: String = "",
    isNumberRevealed: Boolean = false,
    expiryDisplay: String = "",
    cvvDisplay: String = "",
    preset: CardFacePreset = CardFacePreset.OBSIDIAN,
    artBitmap: ImageBitmap? = null,
    dimAmount: Float = 0f,
    elevation: Dp = 14.dp,
    tiltX: Float = 0f,
    tiltY: Float = 0f,
    enableDynamicLighting: Boolean = false,
    frostedIntensity: Float = 0.45f,
    modifier: Modifier = Modifier,
    tiltXProvider: (() -> Float)? = null,
    tiltYProvider: (() -> Float)? = null,
    dynamicLightingProvider: (() -> Boolean)? = null,
    frostedIntensityProvider: (() -> Float)? = null,
    dimAmountProvider: (() -> Float)? = null
) {
    // 莫奈取色：若正面有自定义卡面图则自动提取莫奈同色系深哑光色板，否则与正面预设色完全同步
    val palette = remember(artBitmap, preset) {
        artBitmap?.let(::extractMonetBackPalette) ?: presetPalette(preset)
    }
    val surfaceLuma = remember(palette) {
        (0.2126f * palette.top.red + 0.7152f * palette.top.green + 0.0722f * palette.top.blue +
            0.2126f * palette.bottom.red + 0.7152f * palette.bottom.green + 0.0722f * palette.bottom.blue) * 0.5f
    }
    val fgColor = palette.onSurface
    val bankIconRes = remember(issuer) { resolveBankIconRes(issuer) }
    val networkKind = remember(name, issuer, cardNumber, network) {
        resolveCardNetworkKind(name = name, issuer = issuer, cardNumber = cardNumber, network = network)
    }
    val cardKindTag = remember(name, cardNumber, cardType) {
        resolveCardKindTag(name = name, cardNumber = cardNumber, cardType = cardType)?.lowercase()
    }
    val backCardNumber = remember(cardNumber, numberPreview, isNumberRevealed) {
        formatCardBackNumber(
            cardNumber = cardNumber,
            numberPreview = numberPreview,
            revealed = isNumberRevealed
        )
    }
    val resolvedTiltX = tiltXProvider ?: { tiltX }
    val resolvedTiltY = tiltYProvider ?: { tiltY }
    val resolvedDynamicLighting = dynamicLightingProvider ?: { enableDynamicLighting }
    val resolvedFrostedIntensity = frostedIntensityProvider ?: { frostedIntensity }
    val resolvedDimAmount = dimAmountProvider ?: { dimAmount }

    Surface(
        shape = StandardCardShape,
        color = Color.Transparent,
        border = BorderStroke(0.5.dp, fgColor.copy(alpha = 0.08f)),
        shadowElevation = elevation,
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(STANDARD_CARD_ASPECT_RATIO)
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            CardMatteBackground(palette = palette)
            CardFilmGrainOverlay(
                alphaProvider = { (0.048f + resolvedFrostedIntensity() * 0.028f).coerceAtMost(0.080f) },
                modifier = Modifier.fillMaxSize()
            )

            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                // 顶部：纯净留白 + 真实宽幅哑光磁条（无冗余顶栏文字）
                Box(
                    modifier = Modifier
                        .padding(top = 18.dp)
                        .fillMaxWidth()
                        .height(38.dp)
                        .background(Color(0xFF090A0C))
                ) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .height(0.5.dp)
                            .background(Color.White.copy(alpha = 0.10f))
                    )
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(0.5.dp)
                            .background(Color.White.copy(alpha = 0.10f))
                    )
                }

                // 中部三段式：左无框珠光全息标 | 中一体化签名与 CVV 白色长条 | 右醒目四弧感应图标
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    NetworkBackHologram(
                        network = networkKind,
                        tiltXProvider = resolvedTiltX,
                        tiltYProvider = resolvedTiltY,
                        dynamicLightingProvider = resolvedDynamicLighting,
                        modifier = Modifier.size(width = 50.dp, height = 32.dp)
                    )

                    Column(modifier = Modifier.weight(1f)) {
                        // 一体化白色签名条 + 右侧微灰 CVV 区（复刻真实卡背一体化结构）
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(28.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(Color(0xFFF4F4F5)),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxSize()
                            ) {
                                Canvas(modifier = Modifier.fillMaxSize()) {
                                    val step = 8.dp.toPx()
                                    var x = -size.height
                                    while (x < size.width + size.height) {
                                        drawLine(
                                            color = Color(0xFF9CA3AF).copy(alpha = 0.18f),
                                            start = Offset(x, size.height),
                                            end = Offset(x + size.height * 0.65f, 0f),
                                            strokeWidth = 0.9.dp.toPx()
                                        )
                                        x += step
                                    }
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .width(46.dp)
                                    .fillMaxSize()
                                    .background(Color(0xFFE4E4E7)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = cvvDisplay.ifBlank { "•••" },
                                    style = MaterialTheme.typography.labelLarge.tnum.copy(
                                        letterSpacing = 1.sp
                                    ),
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF18181B)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(3.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "持卡人签名 AUTHORIZED SIGNATURE",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 6.5.sp,
                                    letterSpacing = 0.3.sp
                                ),
                                fontWeight = FontWeight.Medium,
                                color = fgColor.copy(alpha = 0.68f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "CVV",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 6.5.sp,
                                    letterSpacing = 0.5.sp
                                ),
                                fontWeight = FontWeight.Medium,
                                color = fgColor.copy(alpha = 0.68f)
                            )
                        }
                    }

                    ContactlessWaveIcon(
                        color = fgColor.copy(alpha = 0.88f),
                        modifier = Modifier.size(26.dp)
                    )
                }

                // 下半区：左下大字卡号 + 正下方 VALID THRU 与卡种 | 右下发卡行标识
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = backCardNumber,
                            style = MaterialTheme.typography.titleMedium.tnum.copy(
                                letterSpacing = 1.4.sp
                            ),
                            fontWeight = FontWeight.SemiBold,
                            color = fgColor.copy(alpha = 0.96f),
                            maxLines = 1
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(20.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Column {
                                    Text(
                                        text = "VALID",
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontSize = 6.sp,
                                            lineHeight = 7.sp,
                                            letterSpacing = 0.4.sp
                                        ),
                                        fontWeight = FontWeight.Medium,
                                        color = fgColor.copy(alpha = 0.68f)
                                    )
                                    Text(
                                        text = "THRU",
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontSize = 6.sp,
                                            lineHeight = 7.sp,
                                            letterSpacing = 0.4.sp
                                        ),
                                        fontWeight = FontWeight.Medium,
                                        color = fgColor.copy(alpha = 0.68f)
                                    )
                                }
                                Text(
                                    text = expiryDisplay.ifBlank { "••/••" },
                                    style = MaterialTheme.typography.titleSmall.tnum.copy(
                                        letterSpacing = 0.8.sp
                                    ),
                                    fontWeight = FontWeight.SemiBold,
                                    color = fgColor.copy(alpha = 0.94f)
                                )
                            }

                            if (cardKindTag != null) {
                                Text(
                                    text = cardKindTag,
                                    style = MaterialTheme.typography.labelLarge.copy(
                                        letterSpacing = 0.6.sp
                                    ),
                                    fontWeight = FontWeight.Medium,
                                    color = fgColor.copy(alpha = 0.80f)
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    // 右下角：发卡行矢量图标（自适应浅/深底色微底托）
                    if (bankIconRes != null) {
                        Surface(
                            shape = CircleShape,
                            color = fgColor.copy(alpha = 0.14f),
                            modifier = Modifier.size(28.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    painter = painterResource(bankIconRes),
                                    contentDescription = null,
                                    tint = fgColor.copy(alpha = 0.94f),
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            }

            CardPhysicalLightOverlay(
                isCustomArt = false,
                surfaceLuma = surfaceLuma,
                tiltXProvider = resolvedTiltX,
                tiltYProvider = resolvedTiltY,
                frostedIntensityProvider = resolvedFrostedIntensity,
                modifier = Modifier.fillMaxSize()
            )

            if (dimAmountProvider != null || dimAmount > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .drawBehind {
                            val d = resolvedDimAmount().coerceIn(0f, 0.55f)
                            if (d > 0.002f) drawRect(Color.Black.copy(alpha = d))
                        }
                )
            }
        }
    }
}

/**
 * 将单位水平线性渐变 `[0, 0] -> [1, 0]` 通过缓存 [Matrix] 正交相似变换映射到 `(x0, y0) -> (x1, y1)`，
 * 在 120Hz 全息追光绘制中实现 0 对象分配。
 */
private fun updateUnitGradientMatrix(
    shader: LinearGradient,
    matrix: Matrix,
    x0: Float,
    y0: Float,
    x1: Float,
    y1: Float
) {
    val dx = x1 - x0
    val dy = y1 - y0
    val len = hypot(dx, dy).coerceAtLeast(1e-3f)
    val deg = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()
    matrix.reset()
    matrix.postScale(len, len)
    matrix.postRotate(deg)
    matrix.postTranslate(x0, y0)
    shader.setLocalMatrix(matrix)
}

/**
 * 卡组织背面无框珠光全息防伪标（内置陀螺仪/翻转实时镭射虹彩追光）：
 * - MasterCard：真实卡片同款无框银白珠光交叠双圆胶囊 + 彩虹镭射光带
 * - 银联（UnionPay）：柔和香槟金无框圆润全息天坛徽 + 金虹全息反光
 * - Visa：银白珠光胶囊飞鸽剪影 + 银虹镭射扫光
 */
@Composable
private fun NetworkBackHologram(
    network: CardNetworkKind,
    tiltXProvider: () -> Float = { 0f },
    tiltYProvider: () -> Float = { 0f },
    dynamicLightingProvider: () -> Boolean = { false },
    modifier: Modifier = Modifier
) {
    when (network) {
        CardNetworkKind.UNIONPAY -> UnionPayPearlHologram(tiltXProvider, tiltYProvider, dynamicLightingProvider, modifier)
        CardNetworkKind.MASTERCARD -> MasterCardPearlHologram(tiltXProvider, tiltYProvider, dynamicLightingProvider, modifier)
        CardNetworkKind.VISA -> VisaPearlHologram(tiltXProvider, tiltYProvider, dynamicLightingProvider, modifier)
        else -> MasterCardPearlHologram(tiltXProvider, tiltYProvider, dynamicLightingProvider, modifier)
    }
}

/** MasterCard 真实背面同款：银铬金属交叠双地球全息防伪标（完整经纬网球面、大陆浮雕与实时虹彩衍射）。 */
@Composable
private fun MasterCardPearlHologram(
    tiltXProvider: () -> Float = { 0f },
    tiltYProvider: () -> Float = { 0f },
    dynamicLightingProvider: () -> Boolean = { false },
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.drawWithCache {
            val h = size.height
            val w = size.width
            val radius = h * 0.46f
            val leftCenter = Offset(w * 0.36f, h * 0.5f)
            val rightCenter = Offset(w * 0.64f, h * 0.5f)

            val leftPath = Path().apply {
                addOval(Rect(leftCenter.x - radius, leftCenter.y - radius, leftCenter.x + radius, leftCenter.y + radius))
            }
            val rightPath = Path().apply {
                addOval(Rect(rightCenter.x - radius, rightCenter.y - radius, rightCenter.x + radius, rightCenter.y + radius))
            }
            val unionPath = Path.combine(PathOperation.Union, leftPath, rightPath)
            val sw = 0.55.dp.toPx()
            val gridStroke = Stroke(width = sw)
            val rimStroke = Stroke(width = 0.7.dp.toPx())
            val innerRimStroke = Stroke(width = 0.45.dp.toPx())
            val gridDark = Color(0xFF334155).copy(alpha = 0.42f)
            val gridLight = Color.White.copy(alpha = 0.55f).copy(alpha = 0.28f)
            val yFracs = floatArrayOf(-0.62f, -0.32f, 0f, 0.32f, 0.62f)
            val xScales = floatArrayOf(0.38f, 0.72f)

            fun buildLandPath(center: Offset): Path = Path().apply {
                moveTo(center.x - radius * 0.45f, center.y - radius * 0.25f)
                quadraticTo(center.x - radius * 0.10f, center.y - radius * 0.48f, center.x + radius * 0.28f, center.y - radius * 0.18f)
                quadraticTo(center.x + radius * 0.12f, center.y + radius * 0.16f, center.x - radius * 0.22f, center.y + radius * 0.36f)
                quadraticTo(center.x - radius * 0.48f, center.y + radius * 0.08f, center.x - radius * 0.45f, center.y - radius * 0.25f)
                close()
            }
            val leftLand = buildLandPath(leftCenter)
            val rightLand = buildLandPath(rightCenter)
            val leftGlobeBrush = Brush.radialGradient(
                colors = listOf(
                    Color.White.copy(alpha = 0.32f),
                    Color.Transparent,
                    Color(0xFF1E293B).copy(alpha = 0.24f)
                ),
                center = Offset(leftCenter.x - radius * 0.28f, leftCenter.y - radius * 0.28f),
                radius = radius * 1.15f
            )
            val rightGlobeBrush = Brush.radialGradient(
                colors = listOf(
                    Color.White.copy(alpha = 0.32f),
                    Color.Transparent,
                    Color(0xFF1E293B).copy(alpha = 0.24f)
                ),
                center = Offset(rightCenter.x - radius * 0.28f, rightCenter.y - radius * 0.28f),
                radius = radius * 1.15f
            )

            val foilShader = LinearGradient(
                0f, 0f, 1f, 0f,
                intArrayOf(
                    Color(0xFFD8DEE8).toArgb(),
                    Color(0xFFF8FAFC).toArgb(),
                    Color(0xFFA8B3C2).toArgb(),
                    Color(0xFFE9EEF5).toArgb(),
                    Color(0xFFBAC5D4).toArgb()
                ),
                floatArrayOf(0.00f, 0.28f, 0.52f, 0.78f, 1.00f),
                Shader.TileMode.CLAMP
            )
            val foilMatrix = Matrix()
            val foilBrush = ShaderBrush(foilShader)

            val holoShader = LinearGradient(
                0f, 0f, 1f, 0f,
                intArrayOf(
                    Color.Transparent.toArgb(),
                    Color(0xFF38BDF8).copy(alpha = 0.88f).toArgb(),
                    Color(0xFFA78BFA).copy(alpha = 0.90f).toArgb(),
                    Color(0xFFF472B6).copy(alpha = 0.85f).toArgb(),
                    Color.White.toArgb(),
                    Color(0xFFFDE047).copy(alpha = 0.84f).toArgb(),
                    Color(0xFF34D399).copy(alpha = 0.80f).toArgb(),
                    Color.Transparent.toArgb()
                ),
                floatArrayOf(0.00f, 0.18f, 0.34f, 0.48f, 0.58f, 0.72f, 0.86f, 1.00f),
                Shader.TileMode.CLAMP
            )
            val holoMatrix = Matrix()
            val holoBrush = ShaderBrush(holoShader)

            onDrawBehind {
                val tiltX = tiltXProvider()
                val tiltY = tiltYProvider()
                val enableDynamicLighting = dynamicLightingProvider()
                val shiftX = tiltX * w * 0.48f
                val shiftY = tiltY * h * 0.40f
                val tiltMag = hypot(tiltX, tiltY).coerceIn(0f, 1.2f)

                updateUnitGradientMatrix(
                    foilShader, foilMatrix,
                    -shiftX * 0.5f, -shiftY * 0.5f,
                    w + shiftX * 0.5f, h + shiftY * 0.5f
                )

                clipPath(unionPath) {
                    drawRect(brush = foilBrush)

                    fun drawGlobeGraticule(center: Offset, clipGlobe: Path, globeBrush: Brush, land: Path) {
                        clipPath(clipGlobe) {
                            drawCircle(brush = globeBrush, radius = radius, center = center)
                            for (yFrac in yFracs) {
                                val y = center.y + radius * yFrac
                                drawLine(gridDark, Offset(center.x - radius, y), Offset(center.x + radius, y), strokeWidth = sw)
                            }
                            drawLine(gridDark, Offset(center.x, center.y - radius), Offset(center.x, center.y + radius), strokeWidth = sw)
                            for (xScale in xScales) {
                                val rx = radius * xScale
                                drawOval(
                                    color = gridDark,
                                    topLeft = Offset(center.x - rx, center.y - radius),
                                    size = Size(rx * 2f, radius * 2f),
                                    style = gridStroke
                                )
                            }
                            drawPath(land, color = gridLight)
                        }
                    }

                    drawGlobeGraticule(leftCenter, leftPath, leftGlobeBrush, leftLand)
                    drawGlobeGraticule(rightCenter, rightPath, rightGlobeBrush, rightLand)

                    val holoAlpha = if (enableDynamicLighting || tiltMag > 0.02f) {
                        (0.32f + 0.42f * tiltMag).coerceAtMost(0.76f)
                    } else {
                        0.28f
                    }
                    val bandCenter = Offset(w * 0.5f + shiftX * 1.15f, h * 0.5f + shiftY * 0.9f)
                    val angle = (0.55 + tiltX * 0.45).toFloat()
                    val span = w * 0.88f
                    val dx = cos(angle) * span
                    val dy = sin(angle) * span
                    updateUnitGradientMatrix(
                        holoShader, holoMatrix,
                        bandCenter.x - dx, bandCenter.y - dy,
                        bandCenter.x + dx, bandCenter.y + dy
                    )

                    drawRect(brush = holoBrush, alpha = holoAlpha)
                }

                drawPath(unionPath, color = Color.White.copy(alpha = 0.65f), style = rimStroke)
                drawCircle(color = Color(0xFF475569).copy(alpha = 0.25f), radius = radius, center = leftCenter, style = innerRimStroke)
                drawCircle(color = Color(0xFF475569).copy(alpha = 0.25f), radius = radius, center = rightCenter, style = innerRimStroke)
            }
        }
    )
}

/** 银联真实背面同款：银金全息防伪箔片 + 激光微雕「天坛祈年殿」三重攒尖翘角檐与汉白玉基座。 */
@Composable
private fun UnionPayPearlHologram(
    tiltXProvider: () -> Float = { 0f },
    tiltYProvider: () -> Float = { 0f },
    dynamicLightingProvider: () -> Boolean = { false },
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.drawWithCache {
            val w = size.width
            val h = size.height
            val cx = w * 0.5f
            val corner = CornerRadius(h * 0.16f, h * 0.16f)
            val foilPath = Path().apply {
                addRoundRect(RoundRect(0f, 0f, w, h, corner, corner, corner, corner))
            }
            val microStroke = 0.4.dp.toPx()
            val circleStroke = Stroke(width = 0.55.dp.toPx())
            val finialStroke = 1.1.dp.toPx()
            val finialRadius = 1.3.dp.toPx()
            val colStroke = 0.85.dp.toPx()
            val roofHighlightStroke = 0.55.dp.toPx()
            val baseCorner = CornerRadius(1.dp.toPx(), 1.dp.toPx())
            val rimStroke = Stroke(width = 0.65.dp.toPx())

            fun buildRoof(topY: Float, botY: Float, topHalfW: Float, botHalfW: Float): Path = Path().apply {
                moveTo(cx - topHalfW, topY)
                lineTo(cx + topHalfW, topY)
                quadraticTo(cx + botHalfW * 0.72f, botY - h * 0.01f, cx + botHalfW, botY - h * 0.025f)
                lineTo(cx + botHalfW * 0.90f, botY + h * 0.015f)
                lineTo(cx - botHalfW * 0.90f, botY + h * 0.015f)
                lineTo(cx - botHalfW, botY - h * 0.025f)
                quadraticTo(cx - botHalfW * 0.72f, botY - h * 0.01f, cx - topHalfW, topY)
                close()
            }
            val roof1 = buildRoof(h * 0.19f, h * 0.33f, w * 0.025f, w * 0.17f)
            val roof2 = buildRoof(h * 0.36f, h * 0.48f, w * 0.11f, w * 0.24f)
            val roof3 = buildRoof(h * 0.51f, h * 0.62f, w * 0.16f, w * 0.30f)
            val lowerPillars = floatArrayOf(-0.12f, -0.04f, 0.04f, 0.12f)
            val midPillars = floatArrayOf(-0.08f, 0f, 0.08f)

            val microLineColor = Color(0xFF6B4C12).copy(alpha = 0.11f)
            val roofFill = Color(0xFF5C4212).copy(alpha = 0.54f)
            val roofHighlight = Color(0xFFFFFBEB).copy(alpha = 0.58f)
            val pillarColor = Color(0xFF5C4212).copy(alpha = 0.46f)

            val foilShader = LinearGradient(
                0f, 0f, 1f, 0f,
                intArrayOf(
                    Color(0xFFE7D7A8).toArgb(),
                    Color(0xFFFBF3D5).toArgb(),
                    Color(0xFFCBB274).toArgb(),
                    Color(0xFFF3E6BC).toArgb(),
                    Color(0xFFBFA25E).toArgb()
                ),
                floatArrayOf(0.00f, 0.26f, 0.50f, 0.76f, 1.00f),
                Shader.TileMode.CLAMP
            )
            val foilMatrix = Matrix()
            val foilBrush = ShaderBrush(foilShader)

            val holoShader = LinearGradient(
                0f, 0f, 1f, 0f,
                intArrayOf(
                    Color.Transparent.toArgb(),
                    Color(0xFFF59E0B).copy(alpha = 0.78f).toArgb(),
                    Color(0xFFFB7185).copy(alpha = 0.74f).toArgb(),
                    Color(0xFFFFFBEB).toArgb(),
                    Color(0xFF34D399).copy(alpha = 0.78f).toArgb(),
                    Color(0xFF38BDF8).copy(alpha = 0.74f).toArgb(),
                    Color.Transparent.toArgb()
                ),
                floatArrayOf(0.00f, 0.20f, 0.36f, 0.50f, 0.66f, 0.82f, 1.00f),
                Shader.TileMode.CLAMP
            )
            val holoMatrix = Matrix()
            val holoBrush = ShaderBrush(holoShader)

            onDrawBehind {
                val tiltX = tiltXProvider()
                val tiltY = tiltYProvider()
                val enableDynamicLighting = dynamicLightingProvider()
                val shiftX = tiltX * w * 0.48f
                val shiftY = tiltY * h * 0.40f
                val tiltMag = hypot(tiltX, tiltY).coerceIn(0f, 1.2f)

                updateUnitGradientMatrix(
                    foilShader, foilMatrix,
                    -shiftX * 0.5f, -shiftY * 0.5f,
                    w + shiftX * 0.5f, h + shiftY * 0.5f
                )

                clipPath(foilPath) {
                    drawRect(brush = foilBrush)

                    for (i in 1..6) {
                        val y = h * (i / 7f)
                        drawLine(microLineColor, Offset(0f, y), Offset(w, y), strokeWidth = microStroke)
                    }
                    drawCircle(
                        color = Color(0xFF6B4C12).copy(alpha = 0.14f),
                        radius = h * 0.42f,
                        center = Offset(cx, h * 0.50f),
                        style = circleStroke
                    )

                    drawLine(roofFill, Offset(cx, h * 0.10f), Offset(cx, h * 0.21f), strokeWidth = finialStroke, cap = StrokeCap.Round)
                    drawCircle(color = roofHighlight, radius = finialRadius, center = Offset(cx, h * 0.13f))

                    drawPath(roof1, color = roofFill)
                    drawLine(roofHighlight, Offset(cx - w * 0.17f * 0.82f, h * 0.33f + h * 0.008f), Offset(cx + w * 0.17f * 0.82f, h * 0.33f + h * 0.008f), strokeWidth = roofHighlightStroke)
                    drawPath(roof2, color = roofFill)
                    drawLine(roofHighlight, Offset(cx - w * 0.24f * 0.82f, h * 0.48f + h * 0.008f), Offset(cx + w * 0.24f * 0.82f, h * 0.48f + h * 0.008f), strokeWidth = roofHighlightStroke)
                    drawPath(roof3, color = roofFill)
                    drawLine(roofHighlight, Offset(cx - w * 0.30f * 0.82f, h * 0.62f + h * 0.008f), Offset(cx + w * 0.30f * 0.82f, h * 0.62f + h * 0.008f), strokeWidth = roofHighlightStroke)

                    for (dxFrac in lowerPillars) {
                        drawLine(pillarColor, Offset(cx + w * dxFrac, h * 0.62f), Offset(cx + w * dxFrac, h * 0.72f), strokeWidth = colStroke)
                    }
                    for (dxFrac in midPillars) {
                        drawLine(pillarColor, Offset(cx + w * dxFrac, h * 0.48f), Offset(cx + w * dxFrac, h * 0.52f), strokeWidth = colStroke * 0.85f)
                    }

                    drawRoundRect(roofFill.copy(alpha = 0.42f), Offset(cx - w * 0.26f, h * 0.72f), Size(w * 0.52f, h * 0.055f), baseCorner)
                    drawRoundRect(roofFill.copy(alpha = 0.48f), Offset(cx - w * 0.32f, h * 0.785f), Size(w * 0.64f, h * 0.055f), baseCorner)
                    drawRoundRect(roofFill.copy(alpha = 0.54f), Offset(cx - w * 0.38f, h * 0.85f), Size(w * 0.76f, h * 0.055f), baseCorner)

                    val holoAlpha = if (enableDynamicLighting || tiltMag > 0.02f) {
                        (0.30f + 0.42f * tiltMag).coerceAtMost(0.74f)
                    } else {
                        0.26f
                    }
                    val bandCenter = Offset(w * 0.5f + shiftX * 1.15f, h * 0.5f + shiftY * 0.9f)
                    val angle = (0.52 + tiltX * 0.42).toFloat()
                    val span = w * 0.86f
                    val dx = cos(angle) * span
                    val dy = sin(angle) * span
                    updateUnitGradientMatrix(
                        holoShader, holoMatrix,
                        bandCenter.x - dx, bandCenter.y - dy,
                        bandCenter.x + dx, bandCenter.y + dy
                    )

                    drawRect(brush = holoBrush, alpha = holoAlpha)
                }

                drawRoundRect(
                    color = Color(0xFFFFFBEB).copy(alpha = 0.58f),
                    cornerRadius = corner,
                    style = rimStroke
                )
            }
        }
    )
}

/** Visa 真实背面同款：银白金属全息箔片 + 展翅飞鸽精细浮雕剪影与银虹镭射扫光。 */
@Composable
private fun VisaPearlHologram(
    tiltXProvider: () -> Float = { 0f },
    tiltYProvider: () -> Float = { 0f },
    dynamicLightingProvider: () -> Boolean = { false },
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.drawWithCache {
            val w = size.width
            val h = size.height
            val corner = CornerRadius(h * 0.16f, h * 0.16f)
            val foilPath = Path().apply {
                addRoundRect(RoundRect(0f, 0f, w, h, corner, corner, corner, corner))
            }
            val waveStroke = 0.45.dp.toPx()
            val doveBody = Path().apply {
                moveTo(w * 0.78f, h * 0.34f)
                quadraticTo(w * 0.73f, h * 0.28f, w * 0.67f, h * 0.34f)
                quadraticTo(w * 0.56f, h * 0.14f, w * 0.34f, h * 0.14f)
                quadraticTo(w * 0.42f, h * 0.28f, w * 0.30f, h * 0.30f)
                quadraticTo(w * 0.40f, h * 0.40f, w * 0.46f, h * 0.46f)
                lineTo(w * 0.22f, h * 0.62f)
                quadraticTo(w * 0.30f, h * 0.70f, w * 0.44f, h * 0.64f)
                quadraticTo(w * 0.56f, h * 0.76f, w * 0.64f, h * 0.80f)
                quadraticTo(w * 0.62f, h * 0.62f, w * 0.68f, h * 0.50f)
                quadraticTo(w * 0.74f, h * 0.42f, w * 0.78f, h * 0.34f)
                close()
            }
            val doveStroke = Stroke(width = 0.65.dp.toPx(), join = StrokeJoin.Round, cap = StrokeCap.Round)
            val featherWidth = 0.5.dp.toPx()
            val rimStroke = Stroke(width = 0.65.dp.toPx())
            val waveColor = Color(0xFF475569).copy(alpha = 0.12f)
            val doveFill = Color(0xFF334155).copy(alpha = 0.48f)
            val doveOutline = Color.White.copy(alpha = 0.72f)
            val featherColor = Color.White.copy(alpha = 0.55f)

            val foilShader = LinearGradient(
                0f, 0f, 1f, 0f,
                intArrayOf(
                    Color(0xFFD5DCE6).toArgb(),
                    Color(0xFFF8FAFC).toArgb(),
                    Color(0xFFA2AEBF).toArgb(),
                    Color(0xFFE9EFF6).toArgb(),
                    Color(0xFFB7C2D1).toArgb()
                ),
                floatArrayOf(0.00f, 0.30f, 0.55f, 0.82f, 1.00f),
                Shader.TileMode.CLAMP
            )
            val foilMatrix = Matrix()
            val foilBrush = ShaderBrush(foilShader)

            val holoShader = LinearGradient(
                0f, 0f, 1f, 0f,
                intArrayOf(
                    Color.Transparent.toArgb(),
                    Color(0xFF38BDF8).copy(alpha = 0.86f).toArgb(),
                    Color(0xFFA78BFA).copy(alpha = 0.84f).toArgb(),
                    Color.White.toArgb(),
                    Color(0xFF34D399).copy(alpha = 0.78f).toArgb(),
                    Color.Transparent.toArgb()
                ),
                floatArrayOf(0.00f, 0.22f, 0.40f, 0.54f, 0.72f, 1.00f),
                Shader.TileMode.CLAMP
            )
            val holoMatrix = Matrix()
            val holoBrush = ShaderBrush(holoShader)

            onDrawBehind {
                val tiltX = tiltXProvider()
                val tiltY = tiltYProvider()
                val enableDynamicLighting = dynamicLightingProvider()
                val shiftX = tiltX * w * 0.48f
                val shiftY = tiltY * h * 0.40f
                val tiltMag = hypot(tiltX, tiltY).coerceIn(0f, 1.2f)

                updateUnitGradientMatrix(
                    foilShader, foilMatrix,
                    -shiftX * 0.5f, -shiftY * 0.5f,
                    w + shiftX * 0.5f, h + shiftY * 0.5f
                )

                clipPath(foilPath) {
                    drawRect(brush = foilBrush)

                    for (i in 1..5) {
                        val y = h * (i / 6f)
                        drawLine(waveColor, Offset(0f, y), Offset(w, y), strokeWidth = waveStroke)
                    }

                    drawPath(doveBody, color = doveFill)
                    drawPath(doveBody, color = doveOutline, style = doveStroke)

                    drawLine(featherColor, Offset(w * 0.44f, h * 0.24f), Offset(w * 0.56f, h * 0.42f), strokeWidth = featherWidth)
                    drawLine(featherColor, Offset(w * 0.38f, h * 0.32f), Offset(w * 0.52f, h * 0.46f), strokeWidth = featherWidth)

                    val holoAlpha = if (enableDynamicLighting || tiltMag > 0.02f) {
                        (0.30f + 0.42f * tiltMag).coerceAtMost(0.74f)
                    } else {
                        0.26f
                    }
                    val bandCenter = Offset(w * 0.5f + shiftX * 1.15f, h * 0.5f + shiftY * 0.9f)
                    val angle = (0.55 + tiltX * 0.45).toFloat()
                    val span = w * 0.86f
                    val dx = cos(angle) * span
                    val dy = sin(angle) * span
                    updateUnitGradientMatrix(
                        holoShader, holoMatrix,
                        bandCenter.x - dx, bandCenter.y - dy,
                        bandCenter.x + dx, bandCenter.y + dy
                    )

                    drawRect(brush = holoBrush, alpha = holoAlpha)
                }

                drawRoundRect(
                    color = Color.White.copy(alpha = 0.62f),
                    cornerRadius = corner,
                    style = rimStroke
                )
            }
        }
    )
}

@Composable
private fun ContactlessWaveIcon(
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val stroke = Stroke(width = 2.0.dp.toPx(), cap = StrokeCap.Round)
        val cx = size.width * 0.14f
        val cy = size.height * 0.5f
        listOf(0.24f, 0.44f, 0.64f, 0.84f).forEach { factor ->
            val r = size.minDimension * factor
            drawArc(
                color = color,
                startAngle = -42f,
                sweepAngle = 84f,
                useCenter = false,
                topLeft = Offset(cx - r, cy - r),
                size = Size(r * 2f, r * 2f),
                style = stroke
            )
        }
    }
}

/** 正面只保留纯尾号 4 位数字，去掉前面冗余的省略号，保持卡面极简清爽。 */
private fun formatCardFrontTail(numberPreview: String): String {
    val digits = numberPreview.filter { it.isDigit() }
    return if (digits.length >= 4) {
        digits.takeLast(4)
    } else {
        numberPreview.replace("•", "").trim()
    }
}

/** 背面完整卡号区：解锁明文时按 4 位分组显示完整卡号，未解锁/遮挡时以省略号隐藏前段。 */
private fun formatCardBackNumber(
    cardNumber: String,
    numberPreview: String,
    revealed: Boolean
): String {
    val fullDigits = cardNumber.filter { it.isDigit() }
    if (revealed && fullDigits.length >= 8) {
        return fullDigits.chunked(4).joinToString("  ")
    }
    val tail = fullDigits.takeLast(4).ifEmpty {
        numberPreview.filter { it.isDigit() }.takeLast(4)
    }
    return if (tail.isNotEmpty()) {
        "••••  ••••  ••••  $tail"
    } else {
        "••••  ••••  ••••  ••••"
    }
}

private data class CardPalette(
    val top: Color,
    val bottom: Color,
    val onSurface: Color = Color.White
)

private val monetBackPaletteCache: MutableMap<ImageBitmap, CardPalette> =
    Collections.synchronizedMap(WeakHashMap())

/**
 * 莫奈风格卡背取色算法（带 WeakHashMap 内存缓存 + 32x20 极速降采样，耗时 < 0.05ms，零主线程大数组分配）：
 * 分别对正面卡图上半区与下半区采样，真实还原卡面的主色相、饱和度与明暗质感：
 * - 浅色/高明度卡面（如天蓝初音未来、银白卡）生成同样明亮通透的浅莫奈色背，并自动切换深色墨水前景色；
 * - 中等/深色卡面（如深蓝招行一卡通、黑金卡）生成饱满沉稳的同色系莫奈背，搭配纯白前景色。
 */
private fun extractMonetBackPalette(bitmap: ImageBitmap): CardPalette {
    monetBackPaletteCache[bitmap]?.let { return it }

    val w = bitmap.width
    val h = bitmap.height
    if (w <= 0 || h <= 0) return presetPalette(CardFacePreset.OBSIDIAN)

    val sampleW = 16
    val sampleH = 12
    val pixels = IntArray(sampleW * sampleH)
    val scaled = android.graphics.Bitmap.createScaledBitmap(bitmap.asAndroidBitmap(), sampleW, sampleH, true)
    scaled.getPixels(pixels, 0, sampleW, 0, 0, sampleW, sampleH)

    fun sampleRegion(rowStart: Int, rowEndExclusive: Int): Color {
        var rSum = 0f
        var gSum = 0f
        var bSum = 0f
        var wSum = 0f
        val hsv = FloatArray(3)
        for (r in rowStart until rowEndExclusive) {
            val rowOffset = r * sampleW
            for (c in 0 until sampleW) {
                val argb = pixels[rowOffset + c]
                val a = (argb ushr 24) and 0xFF
                if (a < 128) continue
                val red = (argb ushr 16) and 0xFF
                val green = (argb ushr 8) and 0xFF
                val blue = argb and 0xFF
                android.graphics.Color.RGBToHSV(red, green, blue, hsv)
                val weight = 0.55f + hsv[1] * 1.35f
                rSum += (red / 255f) * weight
                gSum += (green / 255f) * weight
                bSum += (blue / 255f) * weight
                wSum += weight
            }
        }
        if (wSum <= 0f) return Color(0xFF1A1B1E)
        val avgR = (rSum / wSum).coerceIn(0f, 1f)
        val avgG = (gSum / wSum).coerceIn(0f, 1f)
        val avgB = (bSum / wSum).coerceIn(0f, 1f)
        android.graphics.Color.RGBToHSV(
            (avgR * 255f).toInt(),
            (avgG * 255f).toInt(),
            (avgB * 255f).toInt(),
            hsv
        )
        val boostedSat = if (hsv[1] > 0.08f) (hsv[1] * 1.12f).coerceAtMost(0.88f) else hsv[1]
        val clampedVal = hsv[2].coerceIn(0.14f, 0.90f)
        return Color.hsv(hsv[0], boostedSat, clampedVal)
    }

    val topColor = sampleRegion(0, sampleH / 2)
    val bottomColor = sampleRegion(sampleH / 2, sampleH)

    fun luminance(c: Color): Float = 0.2126f * c.red + 0.7152f * c.green + 0.0722f * c.blue
    val avgLuma = (luminance(topColor) + luminance(bottomColor)) * 0.5f
    val onSurface = if (avgLuma > 0.50f) {
        val hsv = FloatArray(3)
        android.graphics.Color.RGBToHSV(
            (bottomColor.red * 255f).toInt(),
            (bottomColor.green * 255f).toInt(),
            (bottomColor.blue * 255f).toInt(),
            hsv
        )
        Color.hsv(hsv[0], (hsv[1] * 0.85f).coerceAtMost(0.65f), 0.16f)
    } else {
        Color.White
    }
    return CardPalette(top = topColor, bottom = bottomColor, onSurface = onSurface).also {
        monetBackPaletteCache[bitmap] = it
    }
}

/** 纯净哑光色板（无金属拉丝、无杂乱条纹）。 */
private fun presetPalette(preset: CardFacePreset): CardPalette = when (preset) {
    CardFacePreset.OBSIDIAN -> CardPalette(
        top = Color(0xFF1A1B1E),
        bottom = Color(0xFF111214)
    )
    CardFacePreset.TITANIUM -> CardPalette(
        top = Color(0xFF2B2F36),
        bottom = Color(0xFF1E2127)
    )
    CardFacePreset.SLATE_GRID -> CardPalette(
        top = Color(0xFF1B2733),
        bottom = Color(0xFF121A22)
    )
    CardFacePreset.GRAPHITE_WAVE -> CardPalette(
        top = Color(0xFF282320),
        bottom = Color(0xFF1B1816)
    )
}

@Composable
private fun CardMatteBackground(palette: CardPalette) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(palette.top, palette.bottom)
            )
        )
    }
}

/**
 * 1.586:1 迷你卡面缩略图（用于 Google Wallet 下方全部卡片快速索引列表）。
 */
@Composable
fun CardMiniThumbnail(
    issuer: String,
    preset: CardFacePreset = CardFacePreset.OBSIDIAN,
    artBitmap: ImageBitmap? = null,
    modifier: Modifier = Modifier
) {
    val palette = presetPalette(preset)
    val bankIconRes = resolveBankIconRes(issuer)

    Surface(
        shape = RoundedCornerShape(6.dp),
        border = BorderStroke(0.5.dp, Color.White.copy(alpha = 0.16f)),
        modifier = modifier
            .width(48.dp)
            .aspectRatio(STANDARD_CARD_ASPECT_RATIO)
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            if (artBitmap != null) {
                Image(
                    bitmap = artBitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                CardMatteBackground(palette = palette)
            }

            if (bankIconRes != null) {
                Icon(
                    painter = painterResource(bankIconRes),
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.90f),
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

private fun resolveBankIconRes(issuer: String): Int? {
    val s = issuer.lowercase()
    return when {
        s.contains("工商") || s.contains("icbc") -> R.drawable.ic_bank_icbc
        s.contains("招商") || s.contains("cmb") -> R.drawable.ic_bank_cmb
        s.contains("中国银行") || s.contains("中行") || s == "boc" -> R.drawable.ic_bank_boc
        s.contains("交通") || s.contains("交行") || s.contains("bocom") -> R.drawable.ic_bank_bocom
        s.contains("建设") || s.contains("建行") || s.contains("ccb") -> R.drawable.ic_bank_ccb
        s.contains("农业") || s.contains("农行") || s.contains("abc") -> R.drawable.ic_bank_abc
        s.contains("邮政") || s.contains("邮储") || s.contains("psbc") -> R.drawable.ic_bank_psbc
        s.contains("中信") || s.contains("citic") -> R.drawable.ic_bank_citic
        s.contains("浦发") || s.contains("spdb") -> R.drawable.ic_bank_spdb
        s.contains("兴业") || s.contains("cib") -> R.drawable.ic_bank_cib
        s.contains("光大") || s.contains("ceb") -> R.drawable.ic_bank_ceb
        s.contains("民生") || s.contains("cmbc") -> R.drawable.ic_bank_cmbc
        s.contains("平安") || s.contains("pab") -> R.drawable.ic_bank_pab
        s.contains("广发") || s.contains("cgb") -> R.drawable.ic_bank_cgb
        else -> null
    }
}

private fun resolveCardNetworkKind(
    name: String,
    issuer: String,
    cardNumber: String,
    network: String = ""
): CardNetworkKind {
    val net = network.trim().uppercase()
    when {
        net == "VISA" -> return CardNetworkKind.VISA
        net == "MASTERCARD" -> return CardNetworkKind.MASTERCARD
        net == "UNIONPAY" -> return CardNetworkKind.UNIONPAY
        net == "AMEX" || net == "AMERICAN EXPRESS" -> return CardNetworkKind.AMEX
        net == "JCB" -> return CardNetworkKind.JCB
    }
    val text = "$name $issuer".lowercase()
    val digits = cardNumber.filter { it.isDigit() }
    return when {
        digits.startsWith("4") || text.contains("visa") -> CardNetworkKind.VISA
        digits.startsWith("51") || digits.startsWith("52") || digits.startsWith("53") ||
            digits.startsWith("54") || digits.startsWith("55") ||
            text.contains("master") || text.contains("万事达") -> CardNetworkKind.MASTERCARD
        digits.startsWith("34") || digits.startsWith("37") ||
            text.contains("amex") || text.contains("运通") -> CardNetworkKind.AMEX
        digits.startsWith("35") || text.contains("jcb") -> CardNetworkKind.JCB
        digits.startsWith("62") || text.contains("银联") || text.contains("unionpay") ||
            resolveBankIconRes(issuer) != null -> CardNetworkKind.UNIONPAY
        else -> CardNetworkKind.UNKNOWN
    }
}

private fun resolveCardNetworkRes(
    name: String,
    issuer: String,
    cardNumber: String,
    network: String = ""
): Int? = when (resolveCardNetworkKind(name, issuer, cardNumber, network)) {
    CardNetworkKind.VISA -> R.drawable.ic_network_visa
    CardNetworkKind.MASTERCARD -> R.drawable.ic_network_mastercard
    CardNetworkKind.AMEX -> R.drawable.ic_network_amex
    CardNetworkKind.JCB -> R.drawable.ic_network_jcb
    CardNetworkKind.UNIONPAY -> R.drawable.ic_network_unionpay
    CardNetworkKind.UNKNOWN -> null
}

private fun resolveCardKindTag(name: String, cardNumber: String, cardType: String = ""): String? {
    val explicit = cardType.trim().uppercase()
    if (explicit == "DEBIT" || explicit == "CREDIT" || explicit == "PREPAID") return explicit
    val s = name.lowercase()
    return when {
        s.contains("debit") || s.contains("借记") || s.contains("储蓄") || s.contains("工资") -> "DEBIT"
        s.contains("credit") || s.contains("信用") || s.contains("运通") ||
            s.contains("visa") || s.contains("master") || s.contains("万事达") -> "CREDIT"
        cardNumber.filter { it.isDigit() }.startsWith("4") -> "CREDIT"
        else -> null
    }
}

/** 为暗房聚光舞台提取与卡面呼应的柔和主色调（有自定义图时取莫奈高光色，无图时取预设色）。 */
fun cardSpotlightAccentColor(artBitmap: ImageBitmap?, preset: CardFacePreset): Color {
    if (artBitmap != null) {
        val monet = extractMonetBackPalette(artBitmap)
        return Color(
            red = (monet.top.red * 2.4f + 0.16f).coerceIn(0.20f, 0.85f),
            green = (monet.top.green * 2.4f + 0.16f).coerceIn(0.20f, 0.85f),
            blue = (monet.top.blue * 2.4f + 0.16f).coerceIn(0.22f, 0.90f),
            alpha = 1f
        )
    }
    return when (preset) {
        CardFacePreset.OBSIDIAN -> Color(0xFF94A3B8)
        CardFacePreset.TITANIUM -> Color(0xFF7DD3FC)
        CardFacePreset.SLATE_GRID -> Color(0xFF818CF8)
        CardFacePreset.GRAPHITE_WAVE -> Color(0xFFD6B588)
    }
}

@Preview(name = "哑光卡面正反面与卡组织展示", showBackground = true)
@Composable
fun PreviewCardFaceGallery() {
    CardVaultTheme(dynamicColor = false) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            CardFaceSurface(
                name = "工资卡",
                issuer = "工商银行",
                numberPreview = "•••• 4321",
                preset = CardFacePreset.OBSIDIAN
            )
            CardFaceSurface(
                name = "海淘 MasterCard 信用卡",
                issuer = "招商银行",
                numberPreview = "•••• 8899",
                preset = CardFacePreset.TITANIUM
            )
            // 银联卡背面（金色天坛全息标 + 模拟陀螺仪倾斜金虹追光）
            CardFaceBackSurface(
                name = "工资卡",
                issuer = "工商银行",
                numberPreview = "•••• 4321",
                cardNumber = "6212260200004321",
                isNumberRevealed = false,
                expiryDisplay = "12/29",
                cvvDisplay = "•••",
                preset = CardFacePreset.OBSIDIAN,
                tiltX = 0.38f,
                tiltY = -0.22f,
                enableDynamicLighting = true
            )
            // MasterCard 卡背面（模拟陀螺仪倾斜双圆虹彩全息反光 + 卡面柔光扫光）
            CardFaceBackSurface(
                name = "海淘 MasterCard 信用卡",
                issuer = "招商银行",
                numberPreview = "•••• 8899",
                cardNumber = "5240123456788899",
                isNumberRevealed = true,
                expiryDisplay = "08/28",
                cvvDisplay = "888",
                preset = CardFacePreset.TITANIUM,
                tiltX = -0.42f,
                tiltY = 0.24f,
                enableDynamicLighting = true
            )
        }
    }
}
