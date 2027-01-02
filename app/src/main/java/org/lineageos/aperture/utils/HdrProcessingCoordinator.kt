/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.utils

import android.content.Context
import android.net.Uri
import android.os.SharedMemory
import android.util.Log
import java.nio.ByteBuffer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.lineageos.opcamera.client.HdrProcessingRequestBuilder
import org.lineageos.opcamera.client.ProcessingSessionClient
import org.lineageos.opcamera.processing.PlaneProbe
import org.lineageos.opcamera.processing.ProcessingRequest
import org.lineageos.opcamera.processing.ProcessingStatus

internal enum class HdrProcessingPhase {
    IDLE,
    PACKING,
    PROCESSING,
    SAVING,
    DRAINING,
    COMPLETE,
    CANCELLED,
    FAILED,
}

internal data class HdrProcessingUiState(
    val phase: HdrProcessingPhase = HdrProcessingPhase.IDLE,
    val requestId: Long = 0L,
    val errorMessage: String? = null,
)

internal sealed interface HdrProcessingResult {
    data class Saved(val uri: Uri) : HdrProcessingResult
    data class Failed(val reason: String) : HdrProcessingResult
    data object Cancelled : HdrProcessingResult
}

/**
 * Application-scoped owner for submitted vendor HDR work and quarantined
 * shared memory. Submission is single-flight and a failed release blocks
 * further vendor submissions for the lifetime of the process.
 */
internal class HdrProcessingCoordinator private constructor(
    context: Context,
    private val scope: CoroutineScope,
) {
    companion object {
        private const val PROCESS_TIMEOUT_MS = 30_000L
        private const val RELEASE_TIMEOUT_MS = 10_000L
        private const val RELEASE_POLL_MS = 1_000L
        private const val TAG = "HdrProcessing"

        @Volatile
        private var instance: HdrProcessingCoordinator? = null

        fun getInstance(context: Context): HdrProcessingCoordinator =
            instance ?: synchronized(this) {
                instance ?: HdrProcessingCoordinator(
                    context.applicationContext ?: context,
                    CoroutineScope(SupervisorJob() + Dispatchers.IO),
                ).also { instance = it }
            }
    }

    private data class PendingRelease(
        val requestId: Long,
        val client: ProcessingSessionClient,
        val request: ProcessingRequest,
        val input: SharedMemory,
        val output: SharedMemory,
    )

    private val context = context.applicationContext ?: context
    private val lock = Any()
    private val _state = MutableStateFlow(HdrProcessingUiState())
    val state: StateFlow<HdrProcessingUiState> = _state.asStateFlow()

    private var busy = false
    private var blocked = false
    private var activeRequestId = 0L
    private var cancelled = false
    private var client: ProcessingSessionClient? = null
    private val quarantine = ArrayList<PendingRelease>()

    fun submit(
        requestId: Long,
        cameraId: Int,
        digestSha256: String,
        frames: List<HdrProcessingRequestBuilder.FrameInput>,
        saveMetadata: HdrSaveMetadata,
        onComplete: (HdrProcessingResult) -> Unit,
    ): Boolean {
        synchronized(lock) {
            if (busy || blocked) {
                Log.w(TAG, "submit rejected request=$requestId busy=$busy blocked=$blocked")
                return false
            }
            busy = true
            activeRequestId = requestId
            cancelled = false
        }
        Log.d(TAG, "submit accepted request=$requestId camera=$cameraId")
        scope.launch {
            runJob(requestId, cameraId, digestSha256, frames, saveMetadata, onComplete)
        }
        return true
    }

    fun cancel(requestId: Long) {
        val active: ProcessingSessionClient?
        synchronized(lock) {
            if (activeRequestId != requestId) return
            cancelled = true
            active = client
        }
        runCatching { active?.close() }
    }

    private fun runJob(
        requestId: Long,
        cameraId: Int,
        digestSha256: String,
        frames: List<HdrProcessingRequestBuilder.FrameInput>,
        saveMetadata: HdrSaveMetadata,
        onComplete: (HdrProcessingResult) -> Unit,
    ) {
        var input: SharedMemory? = null
        var output: SharedMemory? = null
        var sessionClient: ProcessingSessionClient? = null
        var retainMemories = false
        try {
            _state.value = HdrProcessingUiState(
                phase = HdrProcessingPhase.PACKING,
                requestId = requestId,
            )
            Log.d(TAG, "phase=PACKING request=$requestId")
            val request = HdrProcessingRequestBuilder.build(
                cameraId,
                digestSha256,
                frames,
            ) ?: return fail(requestId, "INVALID_REQUEST", onComplete)
            validateInputs(frames)?.let { reason ->
                return fail(requestId, reason, onComplete)
            }
            input = try {
                SharedMemory.create("hdr-in-$requestId", HdrProcessingRequestBuilder.INPUT_BYTES)
            } catch (error: Throwable) {
                Log.w(TAG, "input memory failed request=$requestId", error)
                return fail(requestId, "INPUT_MEMORY", onComplete)
            }
            output = try {
                SharedMemory.create("hdr-out-$requestId", HdrProcessingRequestBuilder.FRAME_BYTES)
            } catch (error: Throwable) {
                Log.w(TAG, "output memory failed request=$requestId", error)
                return fail(requestId, "OUTPUT_MEMORY", onComplete)
            }
            if (!packFrames(input, frames)) {
                Log.w(TAG, "pack failed request=$requestId")
                return fail(requestId, "PACK_FAILED", onComplete)
            }
            if (isCancelled(requestId)) {
                return finishCancelled(requestId, onComplete)
            }
            val createdClient = ProcessingSessionClient(context)
            sessionClient = createdClient
            synchronized(lock) {
                if (cancelled) {
                    runCatching { createdClient.close() }
                    return finishCancelled(requestId, onComplete)
                }
                client = createdClient
            }
            _state.value = HdrProcessingUiState(
                phase = HdrProcessingPhase.PROCESSING,
                requestId = requestId,
            )
            Log.d(TAG, "phase=PROCESSING request=$requestId binding session client")
            var outcome: ProcessingSessionClient.Outcome? = null
            var releaseConfirmed = false
            try {
                outcome = createdClient.process(
                    request,
                    input,
                    output,
                    PROCESS_TIMEOUT_MS,
                )
                Log.d(TAG, "process outcome request=$requestId outcome=$outcome")
            } finally {
                runCatching { createdClient.close() }
                releaseConfirmed = runCatching {
                    createdClient.awaitReleased(RELEASE_TIMEOUT_MS)
                }.getOrDefault(false)
                Log.d(
                    TAG,
                    "session release request=$requestId confirmed=$releaseConfirmed",
                )
                synchronized(lock) {
                    if (client === createdClient) {
                        client = null
                    }
                }
                if (!releaseConfirmed) {
                    retainMemories = true
                    val pending = PendingRelease(
                        requestId,
                        createdClient,
                        request,
                        input,
                        output,
                    )
                    synchronized(lock) {
                        quarantine.add(pending)
                        blocked = true
                    }
                    monitorRelease(pending)
                    _state.value = HdrProcessingUiState(
                        phase = HdrProcessingPhase.DRAINING,
                        requestId = requestId,
                        errorMessage = "RELEASE_UNCONFIRMED",
                    )
                }
            }
            if (!releaseConfirmed) {
                return fail(requestId, "RELEASE_UNCONFIRMED", onComplete)
            }
            if (isCancelled(requestId)) {
                return finishCancelled(requestId, onComplete)
            }
            if (outcome !is ProcessingSessionClient.Outcome.Completed ||
                outcome.statusCode != ProcessingStatus.OK.code
            ) {
                val reason = if (outcome is ProcessingSessionClient.Outcome.Completed) {
                    if (outcome.statusCode == ProcessingStatus.OUTPUT_INVALID.code) {
                        "OUTPUT_INVALID"
                    } else {
                        "PROCESSING_${outcome.statusCode}"
                    }
                } else {
                    "PROCESSING_FAILED"
                }
                return fail(requestId, reason, onComplete)
            }
            _state.value = HdrProcessingUiState(
                phase = HdrProcessingPhase.SAVING,
                requestId = requestId,
            )
            Log.d(TAG, "phase=SAVING request=$requestId")
            val planar = readOutput(output)
                ?: return fail(requestId, "OUTPUT_INVALID", onComplete)
            input.close()
            input = null
            output.close()
            output = null
            val pendingPhoto = try {
                HdrPhotoSaver(context).prepare(planar, saveMetadata)
            } catch (error: Throwable) {
                return fail(requestId, "SAVE_FAILED", onComplete)
            }
            val publish = synchronized(lock) {
                if (cancelled && activeRequestId == requestId) {
                    false
                } else {
                    true
                }
            }
            if (!publish) {
                pendingPhoto.discard()
                return finishCancelled(requestId, onComplete)
            }
            val uri = try {
                pendingPhoto.publish()
            } catch (error: Throwable) {
                pendingPhoto.discard()
                return fail(requestId, "SAVE_FAILED", onComplete)
            }
            _state.value = HdrProcessingUiState(
                phase = HdrProcessingPhase.COMPLETE,
                requestId = requestId,
            )
            onComplete(HdrProcessingResult.Saved(uri))
        } catch (error: Throwable) {
            Log.w(TAG, "processing exception request=$requestId", error)
            if (!retainMemories) {
                runCatching { sessionClient?.close() }
                fail(requestId, "PROCESSING_EXCEPTION", onComplete)
            } else {
                onComplete(HdrProcessingResult.Failed("RELEASE_UNCONFIRMED"))
            }
        } finally {
            if (!retainMemories) {
                runCatching { input?.close() }
                runCatching { output?.close() }
            }
            synchronized(lock) {
                if (activeRequestId == requestId) {
                    client = null
                    busy = false
                }
            }
        }
    }

    private fun monitorRelease(pending: PendingRelease) {
        scope.launch {
            while (true) {
                val released = runCatching {
                    pending.client.awaitReleased(RELEASE_POLL_MS)
                }.getOrDefault(false)
                if (released) {
                    runCatching { pending.input.close() }
                    runCatching { pending.output.close() }
                    synchronized(lock) {
                        quarantine.remove(pending)
                        val current = _state.value
                        if (current.phase == HdrProcessingPhase.DRAINING &&
                            current.requestId == pending.requestId
                        ) {
                            _state.value = HdrProcessingUiState(
                                phase = HdrProcessingPhase.FAILED,
                                requestId = pending.requestId,
                                errorMessage = "RELEASE_UNCONFIRMED",
                            )
                        }
                    }
                    return@launch
                }
                delay(RELEASE_POLL_MS)
            }
        }
    }

    private fun validateInputs(
        frames: List<HdrProcessingRequestBuilder.FrameInput>,
    ): String? {
        for ((index, frame) in frames.withIndex()) {
            val y = PlaneProbe.sample(frame.y, 0, frame.y.size)
            val u = PlaneProbe.sample(frame.u, 0, frame.u.size)
            val v = PlaneProbe.sample(frame.v, 0, frame.v.size)
            Log.i(
                TAG,
                "input[$index] role=${frame.role} y=[${y.describe()}] " +
                    "u=[${u.describe()}] v=[${v.describe()}]"
            )
            if (!PlaneProbe.hasEvidence(y)) {
                Log.w(
                    TAG,
                    "input[$index] Y invalid exactY=[" +
                        PlaneProbe.exact(frame.y, 0, frame.y.size)
                            .describe() + "]"
                )
                return "INPUT_INVALID"
            }
        }
        return null
    }

    private fun packFrames(
        memory: SharedMemory,
        frames: List<HdrProcessingRequestBuilder.FrameInput>,
    ): Boolean {
        var region: ByteBuffer? = null
        return try {
            region = memory.mapReadWrite()
            for ((index, frame) in frames.withIndex()) {
                val base = index * HdrProcessingRequestBuilder.FRAME_BYTES
                region.position(base)
                region.put(frame.y)
                region.put(frame.u)
                region.put(frame.v)
            }
            for (index in frames.indices) {
                val yStart = index * HdrProcessingRequestBuilder.FRAME_BYTES
                val stats = PlaneProbe.sample(
                    region,
                    yStart,
                    HdrProcessingRequestBuilder.Y_BYTES,
                )
                Log.i(TAG, "packed[$index] y=[${stats.describe()}]")
                if (!PlaneProbe.hasEvidence(stats)) {
                    Log.w(TAG, "packed[$index] Y invalid ${stats.describe()}")
                    return false
                }
            }
            true
        } catch (_: Throwable) {
            false
        } finally {
            region?.let { runCatching { SharedMemory.unmap(it) } }
        }
    }

    private fun readOutput(memory: SharedMemory): HdrPlanarOutput? {
        var region: ByteBuffer? = null
        return try {
            region = memory.mapReadOnly()
            val y = ByteArray(HdrProcessingRequestBuilder.Y_BYTES)
            val u = ByteArray(HdrProcessingRequestBuilder.UV_BYTES)
            val v = ByteArray(HdrProcessingRequestBuilder.UV_BYTES)
            region.position(0)
            region.get(y)
            region.get(u)
            region.get(v)
            val poison = 0xa5.toByte()
            val poisonCount = y.count { it == poison } +
                u.count { it == poison } +
                v.count { it == poison }
            val allZero = y.all { it == 0.toByte() } &&
                u.all { it == 0.toByte() } &&
                v.all { it == 0.toByte() }
            val yStats = PlaneProbe.sample(y, 0, y.size)
            val uStats = PlaneProbe.sample(u, 0, u.size)
            val vStats = PlaneProbe.sample(v, 0, v.size)
            Log.i(
                TAG,
                "output y=[${yStats.describe()}] u=[${uStats.describe()}] " +
                    "v=[${vStats.describe()}] allZero=$allZero " +
                    "poison=$poisonCount",
            )
            val total = y.size + u.size + v.size
            if (allZero || poisonCount > total / 4 ||
                !PlaneProbe.hasEvidence(yStats)
            ) {
                Log.w(
                    TAG,
                    "output rejected allZero=$allZero poison=$poisonCount " +
                        "exactY=[" + PlaneProbe.exact(y, 0, y.size)
                            .describe() + "]",
                )
                null
            } else {
                HdrPlanarOutput(
                    width = HdrProcessingRequestBuilder.WIDTH,
                    height = HdrProcessingRequestBuilder.HEIGHT,
                    y = y,
                    u = u,
                    v = v,
                )
            }
        } catch (_: Throwable) {
            null
        } finally {
            region?.let { runCatching { SharedMemory.unmap(it) } }
        }
    }

    private fun isCancelled(requestId: Long): Boolean =
        synchronized(lock) { cancelled && activeRequestId == requestId }

    private fun fail(
        requestId: Long,
        reason: String,
        onComplete: (HdrProcessingResult) -> Unit,
    ): Unit {
        Log.w(TAG, "fail request=$requestId reason=$reason")
        if (reason != "RELEASE_UNCONFIRMED") {
            _state.value = HdrProcessingUiState(
                phase = HdrProcessingPhase.FAILED,
                requestId = requestId,
                errorMessage = reason,
            )
        }
        onComplete(HdrProcessingResult.Failed(reason))
    }

    private fun finishCancelled(
        requestId: Long,
        onComplete: (HdrProcessingResult) -> Unit,
    ): Unit {
        _state.value = HdrProcessingUiState(
            phase = HdrProcessingPhase.CANCELLED,
            requestId = requestId,
        )
        onComplete(HdrProcessingResult.Cancelled)
    }
}
