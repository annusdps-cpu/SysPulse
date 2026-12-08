package com.syspulse.monitor.core

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import com.syspulse.monitor.data.BatteryRepository
import com.syspulse.monitor.data.SystemMetricsCollector
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

class TelemetryEngine(
    private val preferences: AppPreferences,
    private val collector: SystemMetricsCollector,
    private val selfMonitor: SelfFootprintMonitor,
    private val batteryRepo: BatteryRepository
) {
    companion object {
        private const val MAX_RING_SECONDS = 300
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var pollingJob: Job? = null
    private var lastBatteryDbLogMs = 0L

    private val _isForeground = MutableStateFlow(true)
    private val _isFloatingHudActive = MutableStateFlow(false)
    val isFloatingHudActive: StateFlow<Boolean> = _isFloatingHudActive.asStateFlow()

    private val _selectedTimeframe = MutableStateFlow(Timeframe.S30)
    val selectedTimeframe: StateFlow<Timeframe> = _selectedTimeframe.asStateFlow()

    private val _samples = MutableStateFlow<List<TelemetrySample>>(emptyList())
    val allSamples: StateFlow<List<TelemetrySample>> = _samples.asStateFlow()

    val windowedSamples: StateFlow<List<TelemetrySample>> = combine(_samples, _selectedTimeframe) { list, tf ->
        if (list.isEmpty()) emptyList()
        else {
            val cutoff = System.currentTimeMillis() - (tf.seconds * 1000L)
            list.filter { it.timestampMs >= cutoff }.ifEmpty { list.takeLast(1) }
        }
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    private val _selfFootprint = MutableStateFlow(SelfFootprint())
    val selfFootprint: StateFlow<SelfFootprint> = _selfFootprint.asStateFlow()

    init {
        ProcessLifecycleOwner.get().lifecycle.addObserver(LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> { _isForeground.value = true; evaluatePollingState() }
                Lifecycle.Event.ON_STOP -> { _isForeground.value = false; evaluatePollingState() }
                else -> Unit
            }
        })
        evaluatePollingState()
    }

    fun setTimeframe(tf: Timeframe) { _selectedTimeframe.value = tf }

    fun setFloatingHudActive(active: Boolean) {
        _isFloatingHudActive.value = active
        evaluatePollingState()
    }

    private fun evaluatePollingState() {
        val shouldPoll = _isForeground.value || _isFloatingHudActive.value
        if (shouldPoll && pollingJob?.isActive != true) startPolling()
        else if (!shouldPoll) { pollingJob?.cancel(); pollingJob = null }
    }

    private fun startPolling() {
        pollingJob = scope.launch {
            while (isActive) {
                val mode = preferences.executionMode.first()
                val interval = preferences.pollIntervalMs.first().coerceIn(1000L, 5000L)
                runCatching { collector.collect(mode) }.getOrNull()?.let { sample ->
                    _samples.update { (it + sample).takeLast(MAX_RING_SECONDS * 2) }
                }
                _selfFootprint.value = selfMonitor.sample()
                val now = System.currentTimeMillis()
                if (now - lastBatteryDbLogMs >= 60_000L) {
                    lastBatteryDbLogMs = now
                    runCatching { batteryRepo.recordSample() }
                }
                delay(interval)
            }
        }
    }

    suspend fun collectOnceNow() {
        val mode = preferences.executionMode.first()
        val sample = runCatching { collector.collect(mode) }.getOrNull() ?: return
        _samples.update { (it + sample).takeLast(MAX_RING_SECONDS * 2) }
        _selfFootprint.value = selfMonitor.sample()
    }
}
