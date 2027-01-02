/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.utils

import android.content.Context
import android.util.Log
import androidx.camera.core.Camera
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.DynamicRange
import androidx.camera.core.MirrorMode
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.HighSpeedVideoSessionConfig
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.PendingRecording
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.VideoCapture
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.withTimeoutOrNull
import org.lineageos.aperture.models.SlowMotionProfile

/**
 * A validated high-speed video session, owning its use cases and configuration.
 */
class SlowMotionSession private constructor(
    val profile: SlowMotionProfile,
    private val preview: Preview,
    private val videoCapture: VideoCapture<Recorder>,
    private val config: HighSpeedVideoSessionConfig,
) {
    private val recorder: Recorder = videoCapture.output
    private var boundCamera: Camera? = null
    private var tearingDown = false

    var supportedProfiles: List<SlowMotionProfile> = emptyList()
        private set

    fun attachPreview(surfaceProvider: Preview.SurfaceProvider) {
        preview.setSurfaceProvider(surfaceProvider)
    }

    fun clearPreviewSurfaceProvider() {
        preview.setSurfaceProvider(null)
    }

    fun bind(
        provider: ProcessCameraProvider,
        lifecycleOwner: LifecycleOwner,
        cameraSelector: CameraSelector,
    ): Camera {
        val camera = provider.bindToLifecycle(lifecycleOwner, cameraSelector, config)
        boundCamera = camera
        return camera
    }

    suspend fun setTorchEnabled(enabled: Boolean): Boolean {
        if (tearingDown && enabled) {
            return false
        }
        val camera = boundCamera ?: return false

        return try {
            camera.cameraControl.enableTorch(enabled).await()
            boundCamera === camera
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(LOG_TAG, "Unable to change slow-motion torch state", e)
            false
        }
    }

    suspend fun unbind(provider: ProcessCameraProvider) {
        withContext(NonCancellable) {
            tearingDown = true
            try {
                if (boundCamera != null) {
                    val disabled = withTimeoutOrNull(TORCH_SHUTDOWN_TIMEOUT_MS) {
                        setTorchEnabled(false)
                    }
                    if (disabled != true) {
                        Log.w(
                            LOG_TAG,
                            "Slow-motion torch shutdown failed or timed out",
                        )
                    }
                }
            } finally {
                boundCamera = null
                provider.unbind(config)
            }
        }
    }

    fun prepareRecording(
        context: Context,
        outputOptions: MediaStoreOutputOptions,
    ): PendingRecording = recorder.prepareRecording(context, outputOptions)

    companion object {
        private val LOG_TAG = SlowMotionSession::class.java.simpleName
        private const val TORCH_SHUTDOWN_TIMEOUT_MS = 1000L

        fun create(
            cameraInfo: CameraInfo,
            profiles: List<SlowMotionProfile>,
            targetRotation: Int,
            requestedProfile: SlowMotionProfile? = null,
        ): SlowMotionSession? {
            val supportedProfiles = ArrayList<SlowMotionProfile>(profiles.size)
            var selectedSession: SlowMotionSession? = null

            for (profile in profiles.distinct()) {
                try {
                    val session = createCandidate(profile, targetRotation)
                    val supportedFrameRateRanges =
                        cameraInfo.getSupportedFrameRateRanges(session.config)

                    if (profile.frameRateRange !in supportedFrameRateRanges ||
                        !cameraInfo.isSessionConfigSupported(session.config)
                    ) {
                        continue
                    }

                    supportedProfiles.add(profile)

                    if (profile == requestedProfile ||
                        (requestedProfile == null && selectedSession == null)
                    ) {
                        selectedSession = session
                    }
                } catch (e: IllegalArgumentException) {
                    logCandidateFailure(profile, e)
                } catch (e: IllegalStateException) {
                    logCandidateFailure(profile, e)
                }
            }

            return selectedSession?.also {
                it.supportedProfiles = supportedProfiles.toList()
            }
        }

        private fun createCandidate(
            profile: SlowMotionProfile,
            targetRotation: Int,
        ): SlowMotionSession {
            val preview = Preview.Builder()
                .setTargetRotation(targetRotation)
                .build()
            val recorder = Recorder.Builder()
                .setQualitySelector(QualitySelector.from(profile.quality))
                .build()
            val videoCapture = VideoCapture.Builder(recorder)
                .setTargetRotation(targetRotation)
                .setDynamicRange(DynamicRange.SDR)
                .build()

            check(preview.resolutionSelector == null) {
                "Slow-motion preview must not set an explicit resolution"
            }
            check(videoCapture.mirrorMode == MirrorMode.MIRROR_MODE_OFF) {
                "Slow-motion video must disable mirroring"
            }

            val config = HighSpeedVideoSessionConfig.Builder(videoCapture)
                .setPreview(preview)
                .setSlowMotionEnabled(true)
                .setFrameRateRange(profile.frameRateRange)
                .build()

            return SlowMotionSession(
                profile = profile,
                preview = preview,
                videoCapture = videoCapture,
                config = config,
            )
        }

        private fun logCandidateFailure(
            profile: SlowMotionProfile,
            exception: Exception,
        ) {
            Log.w(
                LOG_TAG,
                "Slow-motion profile ${profile.quality} ${profile.size} is invalid",
                exception,
            )
        }
    }
}
