package com.syspulse.monitor.widget

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.*
import androidx.glance.action.ActionParameters
import androidx.glance.action.clickable
import androidx.glance.appwidget.*
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.layout.*
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.syspulse.monitor.SysPulseApp
import com.syspulse.monitor.ui.GameBoostLauncherActivity
import kotlinx.coroutines.flow.first

class GameBoostGlanceWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val freeMb = mi.availMem / (1024L * 1024L)
        val totalMb = mi.totalMem / (1024L * 1024L)

        provideContent {
            GlanceTheme {
                Row(
                    modifier = GlanceModifier.fillMaxSize().background(GlanceTheme.colors.surface).padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Column(modifier = GlanceModifier.defaultWeight().clickable(actionRunCallback<CleanRamWidgetAction>())) {
                        Text("SysPulse Boost", style = TextStyle(color = GlanceTheme.colors.onSurface, fontWeight = FontWeight.Bold, fontSize = 13.sp))
                        Text("Free: $freeMb / $totalMb MB", style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 11.sp))
                    }
                    Spacer(GlanceModifier.width(8.dp))
                    Button(
                        text = "Boost & Play",
                        onClick = actionStartActivity(Intent(context, GameBoostLauncherActivity::class.java))
                    )
                }
            }
        }
    }
}

class CleanRamWidgetAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val app = context.applicationContext as SysPulseApp
        app.cleanupGameRepo.quickBoost(app.preferences.executionMode.first())
        GameBoostGlanceWidget().update(context, glanceId)
    }
}

class GameBoostWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = GameBoostGlanceWidget()
}
