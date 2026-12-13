package dev.brain.widgets

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle

/** Home screen widget: capture a thought, open today's note, or search. */
class QuickWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        provideContent { GlanceTheme { Content(context) } }
    }

    @Composable
    private fun Content(context: Context) {
        val ground = ColorProvider(day = Color(0xFFFFFFFF), night = Color(0xFF16161D))
        val pill = ColorProvider(day = Color(0xFFECEEF4), night = Color(0xFF1E1E27))
        val accent = ColorProvider(day = Color(0xFF6E5BEA), night = Color(0xFF7C6AF2))
        val text = ColorProvider(day = Color(0xFF1D1D27), night = Color(0xFFE4E4EC))
        val muted = ColorProvider(day = Color(0xFF5F6070), night = Color(0xFF9C9CAD))
        Column(
            GlanceModifier.fillMaxSize().background(ground).cornerRadius(24.dp).padding(14.dp),
            verticalAlignment = Alignment.Vertical.CenterVertically,
        ) {
            Row(
                GlanceModifier.fillMaxWidth().background(accent).cornerRadius(18.dp).padding(horizontal = 14.dp, vertical = 12.dp)
                    .clickable(actionStartActivity(Links.intent(context, Links.CAPTURE))),
                verticalAlignment = Alignment.Vertical.CenterVertically,
            ) {
                Image(ImageProvider(R.drawable.ic_widget_add), contentDescription = null, colorFilter = ColorFilter.tint(ColorProvider(day = Color.White, night = Color.White)), modifier = GlanceModifier.size(18.dp))
                Spacer(GlanceModifier.width(8.dp))
                Text("Capture a thought", style = TextStyle(color = ColorProvider(day = Color.White, night = Color.White), fontWeight = FontWeight.Medium, fontSize = 15.sp))
            }
            Spacer(GlanceModifier.height(8.dp))
            Row(GlanceModifier.fillMaxWidth()) {
                Pill("Today", Links.DAILY, context, pill, text, GlanceModifier.defaultWeight())
                Spacer(GlanceModifier.width(8.dp))
                Pill("Search", Links.SEARCH, context, pill, text, GlanceModifier.defaultWeight())
            }
            Spacer(GlanceModifier.height(6.dp))
            Text("Brain", style = TextStyle(color = muted, fontSize = 11.sp))
        }
    }

    @Composable
    private fun Pill(label: String, link: String, context: Context, bg: androidx.glance.unit.ColorProvider, fg: androidx.glance.unit.ColorProvider, modifier: GlanceModifier) {
        Row(
            modifier.background(bg).cornerRadius(16.dp).padding(vertical = 10.dp).clickable(actionStartActivity(Links.intent(context, link))),
            horizontalAlignment = Alignment.Horizontal.CenterHorizontally,
        ) { Text(label, style = TextStyle(color = fg, fontWeight = FontWeight.Medium, fontSize = 14.sp)) }
    }
}

class QuickWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = QuickWidget()
}
