package com.batteryhealth.ui.settings

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.batteryhealth.R
import com.batteryhealth.service.NotificationContent
import com.batteryhealth.service.willCrop

/** Must match the text size in values/styles.xml. */
private const val NOTIFICATION_TEXT_SP = 14

/**
 * Screen width that a notification does not give to our text: outer margins, icon column and end padding.
 * Measured on the GT 7T (realme UI, Android 17): text gets 257 dp of 366 dp.
 */
private const val RESERVED_DP = 109

/** Draws [content] at the real width and text size of the notification shade. */
@Composable
fun NotificationPreview(content: NotificationContent, cropWarning: String) {
    val width = (LocalConfiguration.current.screenWidthDp - RESERVED_DP).dp
    Row(
        Modifier
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(16.dp))
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_battery), null, Modifier.padding(end = 8.dp).size(24.dp))
        Column(Modifier.width(width)) {
            (listOf(content.header) + content.lines).forEachIndexed { index, line ->
                Text(
                    line,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = NOTIFICATION_TEXT_SP.sp,
                    // Material adds letter spacing that notifications do not have.
                    letterSpacing = 0.sp,
                    fontWeight = if (index == 0) FontWeight.Bold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
    val density = LocalDensity.current
    val paint = remember(density) { Paint().apply { textSize = with(density) { NOTIFICATION_TEXT_SP.sp.toPx() } } }
    val availablePx = with(density) { width.toPx() }
    val crops = (listOf(content.header) + content.lines).withIndex().any { (index, line) ->
        paint.typeface = if (index == 0) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        willCrop(line, availablePx, paint::measureText)
    }
    if (crops) Text(cropWarning, color = Amber, fontWeight = FontWeight.Medium)
}

val Amber = Color(0xFFFFA000)
