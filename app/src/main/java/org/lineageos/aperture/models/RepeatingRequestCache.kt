/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

/**
 * Tracks the last repeating request accepted by the ordinary camera binding.
 */
internal class RepeatingRequestCache<Key> {
    private var appliedKey: Key? = null

    fun beginApply(key: Key): Boolean {
        if (appliedKey == key) {
            return false
        }
        appliedKey = null
        return true
    }

    fun markApplied(key: Key) {
        appliedKey = key
    }

    fun invalidate() {
        appliedKey = null
    }
}
