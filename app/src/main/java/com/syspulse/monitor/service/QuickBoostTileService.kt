package com.syspulse.monitor.service

import android.app.ActivityManager
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.syspulse.monitor.SysPulseApp
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

class QuickBoostTileService : TileService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onStartListening() {
        super.onStartListening()
        val tile = qsTile ?: return
        val freeMb = readFreeRamMb()
        tile.label = "Clean RAM"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) tile.subtitle = "Free: $freeMb MB"
        tile.state = Tile.STATE_INACTIVE
        tile.updateTile()
    }

    override fun onClick() {
        super.onClick()
        val tile = qsTile ?: return
        val app = application as SysPulseApp
        tile.state = Tile.STATE_ACTIVE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) tile.subtitle = "Cleaning..."
        tile.updateTile()

        scope.launch {
            val mode = app.preferences.executionMode.first()
            val result = app.cleanupGameRepo.quickBoost(mode)
            val freeMb = readFreeRamMb()
            qsTile?.let { updated ->
                updated.state = Tile.STATE_INACTIVE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    updated.subtitle = "Freed ${result.reclaimedMb} MB (${freeMb}M free)"
                }
                updated.updateTile()
            }
        }
    }

    private fun readFreeRamMb(): Long {
        val am = getSystemService(ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        return mi.availMem / (1024L * 1024L)
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
