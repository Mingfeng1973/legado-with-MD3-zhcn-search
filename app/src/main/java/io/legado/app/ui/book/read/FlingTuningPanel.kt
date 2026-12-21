package io.legado.app.ui.book.read

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import io.legado.app.feature.reader.core.model.FlingTuning
import io.legado.app.ui.widget.components.AppSlider
import io.legado.app.ui.widget.components.text.AppText
import kotlin.math.roundToInt

/**
 * 仅测试期使用的滑动惯性参数面板。
 *
 * 小圆钮可拖动；点击展开后调整初速度倍率 / 最低 / 最高速度，三项同时作用于 PDF
 * 连续画布与电子书滚动。改动写入测试专用 SharedPreferences，重启后继续生效。
 * 定稿后应固定默认值、把 [FlingTuning.TEST_PANEL_ENABLED] 设为 false 并移除本文件。
 */
@Composable
fun FlingTuningPanel() {
    if (!FlingTuning.TEST_PANEL_ENABLED || !FlingTuning.panelVisible) return
    var expanded by remember { mutableStateOf(false) }
    var gainDraft by remember { mutableFloatStateOf(FlingTuning.gain) }
    var minDraft by remember { mutableFloatStateOf(FlingTuning.minSpeed) }
    var maxDraft by remember { mutableFloatStateOf(FlingTuning.maxSpeed) }
    var decayDraft by remember { mutableIntStateOf(FlingTuning.decayMode) }
    var frictionDraft by remember { mutableFloatStateOf(FlingTuning.frictionMultiplier) }
    var thresholdDraft by remember { mutableFloatStateOf(FlingTuning.absVelocityThreshold) }
    var enabledDraft by remember { mutableStateOf(FlingTuning.enabled) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val maxWidth = constraints.maxWidth.toFloat()
        val maxHeight = constraints.maxHeight.toFloat()
        val density = LocalDensity.current
        val buttonSize = with(density) { 48.dp.toPx() }
        var position by remember {
            mutableStateOf(Offset(maxWidth - buttonSize - 8f, maxHeight * 0.55f))
        }
        if (expanded) {
            Column(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 72.dp, end = 10.dp)
                    .width(286.dp)
                    .background(Color(0xFFFFF8E8), RoundedCornerShape(12.dp))
                    .padding(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AppText("滑动参数（测试）", color = Color(0xFF2A2A2A), fontSize = 14.sp)
                    Box(Modifier.weight(1f))
                    AppText(
                        "关闭",
                        color = Color(0xFF2F6FA3),
                        modifier = Modifier.clickable { expanded = false }.padding(6.dp),
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AppText("启用到电子书", color = Color(0xFF2A2A2A), fontSize = 12.sp)
                    Box(Modifier.weight(1f))
                    AppText(
                        if (enabledDraft) "已开启" else "关闭（v11 手感）",
                        color = Color(0xFF2F6FA3),
                        fontSize = 12.sp,
                        modifier = Modifier
                            .clickable {
                                val next = !enabledDraft
                                enabledDraft = next
                                FlingTuning.enabled = next
                            }
                            .padding(4.dp),
                    )
                }
                AppText(
                    "PDF 始终使用下面参数；电子书仅在开启时使用",
                    color = Color(0xFF6B6B6B),
                    fontSize = 10.sp,
                )
                ParameterSlider(
                    label = "初速度倍率",
                    value = gainDraft,
                    range = FlingTuning.MIN_GAIN..FlingTuning.MAX_GAIN,
                    display = "${"%.2f".format(gainDraft)}×",
                    onValueChange = { gainDraft = it },
                    onFinished = { FlingTuning.gain = gainDraft },
                )
                ParameterSlider(
                    label = "最低初速度",
                    value = minDraft,
                    range = FlingTuning.MIN_FLOOR..FlingTuning.MAX_FLOOR,
                    display = "${minDraft.roundToInt()} px/s",
                    onValueChange = { minDraft = it },
                    onFinished = { FlingTuning.minSpeed = minDraft },
                )
                ParameterSlider(
                    label = "最高初速度",
                    value = maxDraft,
                    range = FlingTuning.MIN_CEIL..FlingTuning.MAX_CEIL,
                    display = "${maxDraft.roundToInt()} px/s",
                    onValueChange = { maxDraft = it },
                    onFinished = { FlingTuning.maxSpeed = maxDraft },
                )
                Row(
                    modifier = Modifier.padding(top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AppText("衰减方式", color = Color(0xFF2A2A2A), fontSize = 12.sp)
                    Box(Modifier.weight(1f))
                    AppText(
                        if (decayDraft == FlingTuning.DECAY_EXPONENTIAL) "指数（可调摩擦）" else "系统",
                        color = Color(0xFF2F6FA3),
                        fontSize = 12.sp,
                        modifier = Modifier
                            .clickable {
                                val next = if (decayDraft == FlingTuning.DECAY_EXPONENTIAL) {
                                    FlingTuning.DECAY_SPLINE
                                } else {
                                    FlingTuning.DECAY_EXPONENTIAL
                                }
                                decayDraft = next
                                FlingTuning.decayMode = next
                            }
                            .padding(4.dp),
                    )
                }
                if (decayDraft == FlingTuning.DECAY_EXPONENTIAL) {
                    ParameterSlider(
                        label = "指数摩擦",
                        value = frictionDraft,
                        range = FlingTuning.MIN_FRICTION..FlingTuning.MAX_FRICTION,
                        display = "%.2f".format(frictionDraft),
                        onValueChange = { frictionDraft = it },
                        onFinished = { FlingTuning.frictionMultiplier = frictionDraft },
                    )
                    ParameterSlider(
                        label = "停止阈值",
                        value = thresholdDraft,
                        range = FlingTuning.MIN_THRESHOLD..FlingTuning.MAX_THRESHOLD,
                        display = "%.1f px/s".format(thresholdDraft),
                        onValueChange = { thresholdDraft = it },
                        onFinished = { FlingTuning.absVelocityThreshold = thresholdDraft },
                    )
                }
                AppText(
                    "恢复默认",
                    color = Color(0xFF9A6120),
                    modifier = Modifier
                        .clickable {
                            FlingTuning.resetDefaults()
                            gainDraft = FlingTuning.gain
                            minDraft = FlingTuning.minSpeed
                            maxDraft = FlingTuning.maxSpeed
                            decayDraft = FlingTuning.decayMode
                            frictionDraft = FlingTuning.frictionMultiplier
                            thresholdDraft = FlingTuning.absVelocityThreshold
                        }
                        .padding(top = 6.dp, bottom = 2.dp),
                )
            }
        }
        Box(
            modifier = Modifier
                .offset { IntOffset(position.x.roundToInt(), position.y.roundToInt()) }
                .background(Color(0xFF2F6FA3), RoundedCornerShape(50))
                .clickable { expanded = !expanded }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        var travelled = 0f
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull() ?: break
                            val delta = change.positionChange()
                            travelled += delta.getDistance()
                            if (travelled > 8f) {
                                position = Offset(
                                    (position.x + delta.x).coerceIn(0f, maxWidth - buttonSize),
                                    (position.y + delta.y).coerceIn(0f, maxHeight - buttonSize),
                                )
                                change.consume()
                            }
                            if (!change.pressed) break
                        }
                    }
                }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            AppText("调", color = Color.White, fontSize = 14.sp)
        }
    }
}

@Composable
private fun ParameterSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    display: String,
    onValueChange: (Float) -> Unit,
    onFinished: () -> Unit,
) {
    Column(Modifier.padding(top = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppText(label, color = Color(0xFF2A2A2A), fontSize = 12.sp)
            Box(Modifier.weight(1f))
            AppText(display, color = Color(0xFF3B3B3B), fontSize = 12.sp)
        }
        AppSlider(
            value = value,
            onValueChange = onValueChange,
            onValueChangeFinished = onFinished,
            valueRange = range,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
