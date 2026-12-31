/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.utils

import android.content.Context
import android.util.Log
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
    ) = provider.bindToLifecycle(lifecycleOwner, cameraSelector, config)

    fun unbind(provider: ProcessCameraProvider) {
        provider.unbind(config)
    }

    fun prepareRecording(
        context: Context,
        outputOptions: MediaStoreOutputOptions,
    ): PendingRecording = recorder.prepareRecording(context, outputOptions)

    companion object {
        private val LOG_TAG = SlowMotionSession::class.java.simpleName

        fun create(
            cameraInfo: CameraInfo,
            profiles: List<SlowMotionProfile>,
            targetRotation: Int,
        ): SlowMotionSession? {
            for (profile in profiles) {
                try {
                    val session = createCandidate(profile, targetRotation)
                    val supportedFrameRateRanges =
                        cameraInfo.getSupportedFrameRateRanges(session.config)
                    if (supportedFrameRateRanges.any { it == profile.frameRateRange } &&
                        cameraInfo.isSessionConfigSupported(session.config)
                    ) {
                        return session
                    }
                } catch (e: IllegalArgumentException) {
                    logCandidateFailure(profile, e)
                } catch (e: IllegalStateException) {
                    logCandidateFailure(profile, e)
                }
            }
            return null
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
