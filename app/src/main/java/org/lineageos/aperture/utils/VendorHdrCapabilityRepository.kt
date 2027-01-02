/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.utils

import android.content.Context
import org.lineageos.aperture.models.VendorHdrCapability
import org.lineageos.opcamera.client.HdrCapabilityClient

internal interface VendorHdrCapabilityRepository {
    /**
     * Returns the single qualified capability for [cameraId], or null when
     * vendor HDR must remain unavailable. Call off the main thread.
     */
    fun query(cameraId: String): VendorHdrCapability?
}

internal class AndroidVendorHdrCapabilityRepository(
    context: Context,
) : VendorHdrCapabilityRepository {
    private val context = context.applicationContext ?: context

    override fun query(cameraId: String): VendorHdrCapability? {
        val result = try {
            HdrCapabilityClient(context).use { client ->
                client.query(QUERY_TIMEOUT_MS)
            }
        } catch (_: RuntimeException) {
            return null
        }
        if (result !is HdrCapabilityClient.Result.Available) {
            return null
        }
        val matches = result.capabilities.filter { it.cameraId == cameraId }
        if (matches.size != 1) {
            return null
        }
        val capability = matches.single()
        return VendorHdrCapability(
            feature = capability.feature,
            cameraId = capability.cameraId,
            width = capability.width,
            height = capability.height,
            format = capability.format,
            blobSha256 = capability.digestSha256,
        )
    }

    private companion object {
        const val QUERY_TIMEOUT_MS = 5_000L
    }
}
