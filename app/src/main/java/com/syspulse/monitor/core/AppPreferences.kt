package com.syspulse.monitor.core

import android.content.Context
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

enum class AppThemeStyle(val label: String) {
    MATERIAL_YOU("Material You"),
    AMOLED_DARK("AMOLED Dark")
}

private val Context.dataStore by preferencesDataStore("syspulse_prefs")

class AppPreferences(private val context: Context) {
    private object Keys {
        val ONBOARDED = booleanPreferencesKey("onboarded")
        val MODE = stringPreferencesKey("execution_mode")
        val POLL_MS = longPreferencesKey("poll_interval_ms")
        val USE_FAHRENHEIT = booleanPreferencesKey("use_fahrenheit")
        val USE_MBPS = booleanPreferencesKey("use_mbps")
        val THEME_STYLE = stringPreferencesKey("theme_style")
        val WHITELIST_PKGS = stringSetPreferencesKey("whitelist_packages")
        val GAME_TARGET_PKG = stringPreferencesKey("game_target_package")
        val GAME_HEAVY_PRESET = stringSetPreferencesKey("game_heavy_preset_packages")
        val FROZEN_BY_BOOST = stringSetPreferencesKey("frozen_by_boost_packages")
        val GAME_AUTO_HUD = booleanPreferencesKey("game_auto_hud")
        val GAME_FREEZE_PRESET = booleanPreferencesKey("game_freeze_preset")
        val CLUSTER_LABELS = stringPreferencesKey("core_cluster_labels")
        val HUD_X = intPreferencesKey("hud_x")
        val HUD_Y = intPreferencesKey("hud_y")
        val HUD_OPACITY = floatPreferencesKey("hud_opacity")
        val GAME_LIBRARY = stringSetPreferencesKey("game_library_packages")
        val MANUAL_FROZEN = stringSetPreferencesKey("manually_frozen_packages")
    }

    val onboardingCompleted: Flow<Boolean> = context.dataStore.data.map { it[Keys.ONBOARDED] ?: false }
    val executionMode: Flow<ExecutionMode> = context.dataStore.data.map {
        runCatching { ExecutionMode.valueOf(it[Keys.MODE] ?: ExecutionMode.NATIVE_LIMITED.name) }
            .getOrDefault(ExecutionMode.NATIVE_LIMITED)
    }
    val pollIntervalMs: Flow<Long> = context.dataStore.data.map { it[Keys.POLL_MS] ?: 1000L }
    val useFahrenheit: Flow<Boolean> = context.dataStore.data.map { it[Keys.USE_FAHRENHEIT] ?: false }
    val useMbps: Flow<Boolean> = context.dataStore.data.map { it[Keys.USE_MBPS] ?: false }
    val themeStyle: Flow<AppThemeStyle> = context.dataStore.data.map {
        runCatching { AppThemeStyle.valueOf(it[Keys.THEME_STYLE] ?: AppThemeStyle.MATERIAL_YOU.name) }
            .getOrDefault(AppThemeStyle.MATERIAL_YOU)
    }
    val whitelistPackages: Flow<Set<String>> = context.dataStore.data.map { it[Keys.WHITELIST_PKGS] ?: emptySet() }
    val gameTargetPackage: Flow<String> = context.dataStore.data.map { it[Keys.GAME_TARGET_PKG] ?: "" }
    val gameHeavyPreset: Flow<Set<String>> = context.dataStore.data.map { it[Keys.GAME_HEAVY_PRESET] ?: emptySet() }
    val frozenByBoost: Flow<Set<String>> = context.dataStore.data.map { it[Keys.FROZEN_BY_BOOST] ?: emptySet() }
    val gameAutoHud: Flow<Boolean> = context.dataStore.data.map { it[Keys.GAME_AUTO_HUD] ?: true }
    val gameFreezePreset: Flow<Boolean> = context.dataStore.data.map { it[Keys.GAME_FREEZE_PRESET] ?: false }
    val clusterLabels: Flow<Map<String, String>> = context.dataStore.data.map { raw ->
        (raw[Keys.CLUSTER_LABELS] ?: "").split(';').mapNotNull { entry ->
            val parts = entry.split('=', limit = 2)
            if (parts.size == 2) parts[0] to parts[1] else null
        }.toMap()
    }
    val hudPosition: Flow<Pair<Int, Int>> = context.dataStore.data.map {
        (it[Keys.HUD_X] ?: 36) to (it[Keys.HUD_Y] ?: 140)
    }
    val hudOpacity: Flow<Float> = context.dataStore.data.map { (it[Keys.HUD_OPACITY] ?: 0.6f).coerceIn(0.25f, 1f) }
    val gameLibraryPackages: Flow<Set<String>> = context.dataStore.data.map { it[Keys.GAME_LIBRARY] ?: emptySet() }
    val manuallyFrozenPackages: Flow<Set<String>> = context.dataStore.data.map { it[Keys.MANUAL_FROZEN] ?: emptySet() }

    suspend fun setOnboarded(done: Boolean) = context.dataStore.edit { it[Keys.ONBOARDED] = done }
    suspend fun setExecutionMode(mode: ExecutionMode) = context.dataStore.edit { it[Keys.MODE] = mode.name }
    suspend fun setPollIntervalMs(ms: Long) = context.dataStore.edit { it[Keys.POLL_MS] = ms }
    suspend fun setUseFahrenheit(enabled: Boolean) = context.dataStore.edit { it[Keys.USE_FAHRENHEIT] = enabled }
    suspend fun setUseMbps(enabled: Boolean) = context.dataStore.edit { it[Keys.USE_MBPS] = enabled }
    suspend fun setThemeStyle(style: AppThemeStyle) = context.dataStore.edit { it[Keys.THEME_STYLE] = style.name }

    suspend fun toggleWhitelist(pkg: String): Boolean {
        var added = false
        context.dataStore.edit { prefs ->
            val set = prefs[Keys.WHITELIST_PKGS]?.toMutableSet() ?: mutableSetOf()
            added = if (set.contains(pkg)) { set.remove(pkg); false } else { set.add(pkg); true }
            prefs[Keys.WHITELIST_PKGS] = set
        }
        return added
    }

    suspend fun setGameTargetPackage(pkg: String) = context.dataStore.edit { it[Keys.GAME_TARGET_PKG] = pkg }
    suspend fun setGameAutoHud(enabled: Boolean) = context.dataStore.edit { it[Keys.GAME_AUTO_HUD] = enabled }
    suspend fun setGameFreezePreset(enabled: Boolean) = context.dataStore.edit { it[Keys.GAME_FREEZE_PRESET] = enabled }

    suspend fun toggleHeavyPresetPackage(pkg: String) {
        context.dataStore.edit { prefs ->
            val set = prefs[Keys.GAME_HEAVY_PRESET]?.toMutableSet() ?: mutableSetOf()
            if (!set.add(pkg)) set.remove(pkg)
            prefs[Keys.GAME_HEAVY_PRESET] = set
        }
    }

    suspend fun setFrozenByBoost(pkgs: Set<String>) = context.dataStore.edit { it[Keys.FROZEN_BY_BOOST] = pkgs }

    suspend fun setClusterLabel(id: String, label: String) {
        context.dataStore.edit { prefs ->
            val current = (prefs[Keys.CLUSTER_LABELS] ?: "").split(';').mapNotNull { entry ->
                val parts = entry.split('=', limit = 2)
                if (parts.size == 2) parts[0] to parts[1] else null
            }.toMap().toMutableMap()
            if (label.isBlank()) current.remove(id) else current[id] = label.trim()
            prefs[Keys.CLUSTER_LABELS] = current.map { "${it.key}=${it.value}" }.joinToString(";")
        }
    }

    suspend fun setHudPosition(x: Int, y: Int) = context.dataStore.edit { prefs ->
        prefs[Keys.HUD_X] = x
        prefs[Keys.HUD_Y] = y
    }

    suspend fun setHudOpacity(opacity: Float) = context.dataStore.edit {
        it[Keys.HUD_OPACITY] = opacity.coerceIn(0.25f, 1f)
    }

    suspend fun toggleGameLibraryPackage(pkg: String) {
        context.dataStore.edit { prefs ->
            val set = prefs[Keys.GAME_LIBRARY]?.toMutableSet() ?: mutableSetOf()
            if (!set.add(pkg)) set.remove(pkg)
            prefs[Keys.GAME_LIBRARY] = set
        }
    }

    suspend fun setManuallyFrozenPackages(pkgs: Set<String>) = context.dataStore.edit {
        it[Keys.MANUAL_FROZEN] = pkgs
    }

    suspend fun addManuallyFrozen(pkg: String) {
        context.dataStore.edit { prefs ->
            val set = prefs[Keys.MANUAL_FROZEN]?.toMutableSet() ?: mutableSetOf()
            set.add(pkg)
            prefs[Keys.MANUAL_FROZEN] = set
        }
    }

    suspend fun removeManuallyFrozen(pkg: String) {
        context.dataStore.edit { prefs ->
            val set = prefs[Keys.MANUAL_FROZEN]?.toMutableSet() ?: mutableSetOf()
            set.remove(pkg)
            prefs[Keys.MANUAL_FROZEN] = set
        }
    }
}
