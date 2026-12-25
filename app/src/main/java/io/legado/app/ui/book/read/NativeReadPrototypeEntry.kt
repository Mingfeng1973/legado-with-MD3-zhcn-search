package io.legado.app.ui.book.read

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.ui.widget.components.text.AppText

/**
 * 原生连续滚动验证版的临时入口。验证完成后，由阅读设置/菜单里的正式入口替代。
 */
@Composable
fun NativeReadPrototypeEntry() {
    val context = LocalContext.current
    Box(Modifier.fillMaxSize()) {
        AppText(
            text = "原生",
            color = Color.White,
            fontSize = 11.sp,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(top = 10.dp, end = 8.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0x99000000))
                .clickable {
                    val activity = context.findActivity() ?: return@clickable
                    activity.startActivity(
                        Intent(activity, NativeReadPrototypeActivity::class.java),
                    )
                }
                .padding(horizontal = 8.dp, vertical = 6.dp),
        )
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
