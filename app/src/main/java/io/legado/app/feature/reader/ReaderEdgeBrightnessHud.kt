package io.legado.app.feature.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import kotlinx.coroutines.delay

/**
 * Small transient brightness indicator shown while the edge swipe is active. It observes a
 * state holder in its own composition scope so updating the value never recomposes the whole
 * reading canvas.
 */
@Composable
fun ReaderEdgeBrightnessHud(
    value: MutableState<Int?>,
    modifier: Modifier = Modifier,
) {
    val brightness = value.value ?: return
    LaunchedEffect(brightness) {
        delay(900)
        if (value.value == brightness) value.value = null
    }
    Box(
        modifier = modifier
            .background(Color(0xB3000000), RoundedCornerShape(18.dp))
            .padding(horizontal = 18.dp, vertical = 10.dp),
    ) {
        Text(
            text = stringResource(R.string.edge_brightness_hud, brightness),
            color = Color.White,
            fontSize = 16.sp,
        )
    }
}
