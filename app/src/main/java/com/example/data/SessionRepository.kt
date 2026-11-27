package com.example.data

import android.content.Context
import com.example.R
import com.example.model.AiMasteringSuggestion
import com.example.model.BufferPerformanceMode
import com.example.model.CaptureRoutingMode
import com.example.model.DistributionRelease
import com.example.model.FreestyleSession
import com.example.model.ReleaseStatus
import com.example.model.SessionStatus
import com.example.model.StudioProfile
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.firestoreSettings
import com.google.firebase.firestore.persistentCacheSettings
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class SessionRepository(private val db: FirebaseFirestore) {

    constructor(context: Context) : this(
        createConfiguredFirestore(context.applicationContext)
    )

    private val auth = Firebase.auth

    private fun requireUserId(): String {
        return auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")
    }

    fun observeProfile(userId: String): Flow<StudioProfile?> = flow {
        val uid = requireUserId()
        check(uid == userId) { "Refusing cross-user profile observation." }
        val path = "users/$uid"
        emitAll(
            db.collection("users").document(uid)
                .snapshots()
                .map { snapshot ->
                    if (snapshot.exists()) {
                        snapshot.toObject(StudioProfile::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    } else null
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    suspend fun ensureProfile(defaultAlias: String): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}"
        return try {
            val uid = requireUserId()
            val docRef = db.collection("users").document(uid)
            docPath = docRef.path
            val existing = docRef.get().await()
            if (!existing.exists()) {
                val safeAlias = defaultAlias.trim().ifBlank { "Studio Artist" }.take(60)
                val payload = mapOf(
                    "userId" to uid,
                    "artistAlias" to safeAlias,
                    "preferredBufferMode" to BufferPerformanceMode.LOW_LATENCY.name,
                    "defaultTargetLufs" to -14.0,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                docRef.set(payload).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateProfile(
        artistAlias: String,
        bufferMode: BufferPerformanceMode,
        defaultTargetLufs: Double
    ): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}"
        return try {
            val uid = requireUserId()
            val docRef = db.collection("users").document(uid)
            docPath = docRef.path
            val safeAlias = artistAlias.trim().ifBlank { "Studio Artist" }.take(60)
            val safeLufs = defaultTargetLufs.coerceIn(-24.0, -6.0)
            docRef.update(
                mapOf(
                    "artistAlias" to safeAlias,
                    "preferredBufferMode" to bufferMode.name,
                    "defaultTargetLufs" to safeLufs,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    fun observeSessions(userId: String): Flow<List<FreestyleSession>> = flow {
        val uid = requireUserId()
        check(uid == userId) { "Refusing cross-user session observation." }
        val path = "users/$uid/sessions"
        emitAll(
            db.collection("users").document(uid).collection("sessions")
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(FreestyleSession::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun createSession(sessionId: String, session: FreestyleSession): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/sessions/$sessionId"
        return try {
            val uid = requireUserId()
            require(sessionId.isNotBlank() && sessionId.matches(Regex("^[a-zA-Z0-9_\\-]+$"))) {
                "Invalid session ID format"
            }
            val docRef = db.collection("users").document(uid).collection("sessions").document(sessionId)
            docPath = docRef.path
            val safeTitle = session.title.trim().ifBlank { "Untitled Freestyle" }.take(100)
            val safeBeat = session.beatName.trim().ifBlank { "Custom Beat" }.take(120)
            val payload = mapOf(
                "userId" to uid,
                "title" to safeTitle,
                "beatName" to safeBeat,
                "beatBpm" to session.beatBpm.coerceIn(40L, 240L),
                "routingMode" to CaptureRoutingMode.fromName(session.routingMode).name,
                "durationMs" to session.durationMs.coerceIn(0L, 86400000L),
                "sampleRate" to if (session.sampleRate == 48000L) 48000L else 44100L,
                "noiseFloorDb" to session.noiseFloorDb.coerceIn(-120.0, 0.0),
                "peakDb" to session.peakDb.coerceIn(-120.0, 0.0),
                "vocalGainDb" to session.vocalGainDb.coerceIn(-24.0, 24.0),
                "beatGainDb" to session.beatGainDb.coerceIn(-24.0, 24.0),
                "latencyOffsetMs" to session.latencyOffsetMs.coerceIn(-500L, 500L),
                "noiseGateDb" to session.noiseGateDb.coerceIn(-80.0, -10.0),
                "highPassHz" to session.highPassHz.coerceIn(20L, 300L),
                "eqLowDb" to session.eqLowDb.coerceIn(-12.0, 12.0),
                "eqMidDb" to session.eqMidDb.coerceIn(-12.0, 12.0),
                "eqHighDb" to session.eqHighDb.coerceIn(-12.0, 12.0),
                "compThresholdDb" to session.compThresholdDb.coerceIn(-40.0, 0.0),
                "compRatio" to session.compRatio.coerceIn(1.0, 12.0),
                "targetLufs" to session.targetLufs.coerceIn(-24.0, -6.0),
                "autoNormalizeEnabled" to session.autoNormalizeEnabled,
                "aiCleanedApplied" to session.aiCleanedApplied,
                "aiSummary" to session.aiSummary?.take(1500),
                "status" to SessionStatus.fromName(session.status).name,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }
            docRef.set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateMixSettings(session: FreestyleSession): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/sessions/${session.id}"
        return try {
            val uid = requireUserId()
            require(session.id.isNotBlank()) { "Session ID must not be blank" }
            val docRef = db.collection("users").document(uid).collection("sessions").document(session.id)
            docPath = docRef.path
            val safeStatus = if (SessionStatus.fromName(session.status) == SessionStatus.RAW) {
                SessionStatus.MIXED.name
            } else {
                SessionStatus.fromName(session.status).name
            }
            docRef.update(
                mapOf(
                    "title" to session.title.trim().ifBlank { "Untitled Freestyle" }.take(100),
                    "vocalGainDb" to session.vocalGainDb.coerceIn(-24.0, 24.0),
                    "beatGainDb" to session.beatGainDb.coerceIn(-24.0, 24.0),
                    "latencyOffsetMs" to session.latencyOffsetMs.coerceIn(-500L, 500L),
                    "noiseGateDb" to session.noiseGateDb.coerceIn(-80.0, -10.0),
                    "highPassHz" to session.highPassHz.coerceIn(20L, 300L),
                    "eqLowDb" to session.eqLowDb.coerceIn(-12.0, 12.0),
                    "eqMidDb" to session.eqMidDb.coerceIn(-12.0, 12.0),
                    "eqHighDb" to session.eqHighDb.coerceIn(-12.0, 12.0),
                    "compThresholdDb" to session.compThresholdDb.coerceIn(-40.0, 0.0),
                    "compRatio" to session.compRatio.coerceIn(1.0, 12.0),
                    "targetLufs" to session.targetLufs.coerceIn(-24.0, -6.0),
                    "autoNormalizeEnabled" to session.autoNormalizeEnabled,
                    "status" to safeStatus,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun applyAiCleanupPreset(
        sessionId: String,
        suggestion: AiMasteringSuggestion
    ): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/sessions/$sessionId"
        return try {
            val uid = requireUserId()
            require(sessionId.isNotBlank()) { "Session ID must not be blank" }
            val docRef = db.collection("users").document(uid).collection("sessions").document(sessionId)
            docPath = docRef.path
            val summaryText = "${suggestion.cleanupSummary}\n${suggestion.mixCritique}".trim().take(1500)
            docRef.update(
                mapOf(
                    "noiseGateDb" to suggestion.recommendedNoiseGateDb.coerceIn(-80.0, -10.0),
                    "highPassHz" to suggestion.recommendedHighPassHz.coerceIn(20L, 300L),
                    "eqLowDb" to suggestion.recommendedEqLowDb.coerceIn(-12.0, 12.0),
                    "eqMidDb" to suggestion.recommendedEqMidDb.coerceIn(-12.0, 12.0),
                    "eqHighDb" to suggestion.recommendedEqHighDb.coerceIn(-12.0, 12.0),
                    "compThresholdDb" to suggestion.recommendedCompThresholdDb.coerceIn(-40.0, 0.0),
                    "compRatio" to suggestion.recommendedCompRatio.coerceIn(1.0, 12.0),
                    "targetLufs" to suggestion.recommendedTargetLufs.coerceIn(-24.0, -6.0),
                    "autoNormalizeEnabled" to true,
                    "aiCleanedApplied" to true,
                    "aiSummary" to summaryText,
                    "status" to SessionStatus.MASTERED.name,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteSession(sessionId: String): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/sessions/$sessionId"
        return try {
            val uid = requireUserId()
            require(sessionId.isNotBlank()) { "Session ID must not be blank" }
            val docRef = db.collection("users").document(uid).collection("sessions").document(sessionId)
            docPath = docRef.path
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    fun observeReleases(userId: String): Flow<List<DistributionRelease>> = flow {
        val uid = requireUserId()
        check(uid == userId) { "Refusing cross-user release observation." }
        val path = "users/$uid/releases"
        emitAll(
            db.collection("users").document(uid).collection("releases")
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(DistributionRelease::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun createRelease(releaseId: String, release: DistributionRelease): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/releases/$releaseId"
        return try {
            val uid = requireUserId()
            require(releaseId.isNotBlank() && release.sessionId.isNotBlank()) { "Release & Session IDs required" }
            val docRef = db.collection("users").document(uid).collection("releases").document(releaseId)
            docPath = docRef.path
            val safeFormat = when (release.masteredFormat) {
                "WAV_16", "WAV_24", "M4A_256" -> release.masteredFormat
                else -> "WAV_24"
            }
            val payload = mapOf(
                "userId" to uid,
                "sessionId" to release.sessionId,
                "trackTitle" to release.trackTitle.trim().ifBlank { "Freestyle Single" }.take(100),
                "artistName" to release.artistName.trim().ifBlank { "Independent Artist" }.take(80),
                "genre" to release.genre.trim().ifBlank { "Hip-Hop / Rap" }.take(40),
                "moodTags" to release.moodTags?.trim()?.take(200),
                "bioPitch" to release.bioPitch?.trim()?.take(1000),
                "targetPlatform" to release.targetPlatform.trim().ifBlank { "SoundCloud" }.take(60),
                "masteredFormat" to safeFormat,
                "lufsVerified" to release.lufsVerified,
                "status" to ReleaseStatus.fromName(release.status).name,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }
            docRef.set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun markReleaseDispatched(releaseId: String): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/releases/$releaseId"
        return try {
            val uid = requireUserId()
            require(releaseId.isNotBlank()) { "Release ID required" }
            val docRef = db.collection("users").document(uid).collection("releases").document(releaseId)
            docPath = docRef.path
            docRef.update(
                mapOf(
                    "status" to ReleaseStatus.DISPATCHED.name,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    companion object {
        private fun createConfiguredFirestore(appContext: Context): FirebaseFirestore {
            val dbId = appContext.getString(R.string.firestore_database_id)
            val instance = FirebaseFirestore.getInstance(dbId)
            try {
                instance.firestoreSettings = firestoreSettings {
                    setLocalCacheSettings(persistentCacheSettings {})
                }
            } catch (_: IllegalStateException) {
                // Settings already initialized on this Firestore instance
            }
            return instance
        }
    }
}
