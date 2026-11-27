package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.BufferPerformanceMode
import com.example.model.CaptureRoutingMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.studioDataStore: DataStore<Preferences> by preferencesDataStore(name = "flowcut_studio_prefs")

data class StudioPreferences(
    val bufferMode: BufferPerformanceMode = BufferPerformanceMode.LOW_LATENCY,
    val routingMode: CaptureRoutingMode = CaptureRoutingMode.DUAL_STEM_INTERNAL,
    val hardwareNsEnabled: Boolean = true,
    val hardwareAecEnabled: Boolean = true,
    val defaultTargetLufs: Double = -14.0,
    val selectedBeatId: String = "beat_obsidian_trap",
    val importedBeatPath: String? = null,
    val importedBeatName: String? = null,
    val importedBeatBpm: Int = 120
)

class StudioPreferencesStore(private val context: Context) {
    private object Keys {
        val BUFFER_MODE = stringPreferencesKey("buffer_mode")
        val ROUTING_MODE = stringPreferencesKey("routing_mode")
        val HARDWARE_NS = booleanPreferencesKey("hardware_ns")
        val HARDWARE_AEC = booleanPreferencesKey("hardware_aec")
        val DEFAULT_LUFS = doublePreferencesKey("default_lufs")
        val SELECTED_BEAT_ID = stringPreferencesKey("selected_beat_id")
        val IMPORTED_BEAT_PATH = stringPreferencesKey("imported_beat_path")
        val IMPORTED_BEAT_NAME = stringPreferencesKey("imported_beat_name")
        val IMPORTED_BEAT_BPM = stringPreferencesKey("imported_beat_bpm")
    }

    val preferencesFlow: Flow<StudioPreferences> = context.studioDataStore.data.map { prefs ->
        StudioPreferences(
            bufferMode = BufferPerformanceMode.fromName(prefs[Keys.BUFFER_MODE]),
            routingMode = CaptureRoutingMode.fromName(prefs[Keys.ROUTING_MODE]),
            hardwareNsEnabled = prefs[Keys.HARDWARE_NS] ?: true,
            hardwareAecEnabled = prefs[Keys.HARDWARE_AEC] ?: true,
            defaultTargetLufs = prefs[Keys.DEFAULT_LUFS] ?: -14.0,
            selectedBeatId = prefs[Keys.SELECTED_BEAT_ID] ?: "beat_obsidian_trap",
            importedBeatPath = prefs[Keys.IMPORTED_BEAT_PATH],
            importedBeatName = prefs[Keys.IMPORTED_BEAT_NAME],
            importedBeatBpm = prefs[Keys.IMPORTED_BEAT_BPM]?.toIntOrNull() ?: 120
        )
    }

    suspend fun setBufferMode(mode: BufferPerformanceMode) {
        context.studioDataStore.edit { it[Keys.BUFFER_MODE] = mode.name }
    }

    suspend fun setRoutingMode(mode: CaptureRoutingMode) {
        context.studioDataStore.edit { it[Keys.ROUTING_MODE] = mode.name }
    }

    suspend fun setHardwareProcessing(nsEnabled: Boolean, aecEnabled: Boolean) {
        context.studioDataStore.edit {
            it[Keys.HARDWARE_NS] = nsEnabled
            it[Keys.HARDWARE_AEC] = aecEnabled
        }
    }

    suspend fun setDefaultTargetLufs(lufs: Double) {
        context.studioDataStore.edit { it[Keys.DEFAULT_LUFS] = lufs.coerceIn(-24.0, -6.0) }
    }

    suspend fun setSelectedBeat(beatId: String) {
        context.studioDataStore.edit { it[Keys.SELECTED_BEAT_ID] = beatId }
    }

    suspend fun setImportedBeat(path: String, name: String, bpm: Int) {
        context.studioDataStore.edit {
            it[Keys.SELECTED_BEAT_ID] = "beat_imported"
            it[Keys.IMPORTED_BEAT_PATH] = path
            it[Keys.IMPORTED_BEAT_NAME] = name
            it[Keys.IMPORTED_BEAT_BPM] = bpm.coerceIn(40, 240).toString()
        }
    }
}
