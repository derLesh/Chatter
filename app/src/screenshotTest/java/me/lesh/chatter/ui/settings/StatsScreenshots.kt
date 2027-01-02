package me.lesh.chatter.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.android.tools.screenshot.PreviewTest
import me.lesh.chatter.R
import me.lesh.chatter.settings.ThemeMode
import me.lesh.chatter.ui.recap.Headline
import me.lesh.chatter.ui.recap.Lime
import me.lesh.chatter.ui.recap.Violet
import me.lesh.chatter.ui.theme.ChatterTheme

/* The tiles on top of the stats and a headline of the year in review: nothing may be cut off with large text. */

@Composable
private fun Numbers(hour: String = "10:00 PM") = ChatterTheme(themeMode = ThemeMode.Light, dynamicColor = false) {
    Column {
        Column(Modifier.padding(16.dp)) {
            StatGrid(
                listOf(
                    R.string.settings_stats_sent to "123,456",
                    R.string.settings_stats_mentions to "1,204",
                    R.string.settings_stats_active_days_short to "102",
                    R.string.settings_stats_streak to "1,002 days",
                ),
            )
        }
        Column(Modifier.background(Violet).padding(horizontal = 24.dp)) {
            Headline(stringResource(R.string.recap_rhythm_peak, hour), Lime, maxSize = 52.sp)
        }
    }
}

@PreviewTest @Preview(widthDp = 360)
@Composable fun NumbersNormalText() = Numbers()

@PreviewTest @Preview(widthDp = 360, fontScale = 1.5f)
@Composable fun NumbersLargeText() = Numbers()

@PreviewTest @Preview(widthDp = 360, fontScale = 2f)
@Composable fun NumbersLargestText() = Numbers()

@PreviewTest @Preview(widthDp = 360, fontScale = 2f, locale = "de")
@Composable fun NumbersLargestTextGerman() = Numbers("22:00")
