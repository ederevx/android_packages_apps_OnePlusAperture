/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture

import org.junit.runner.Description
import org.junit.runner.JUnitCore
import org.junit.runner.notification.Failure
import org.junit.runner.notification.RunListener
import java.io.File
import kotlin.system.exitProcess

object ProgressTestRunner {
    @JvmStatic
    fun main(args: Array<String>) {
        val progressPath = System.getenv("APERTURE_HDR_PROGRESS_FILE")
        val core = JUnitCore()
        core.addListener(object : RunListener() {
            override fun testFinished(description: Description) {
                if (!progressPath.isNullOrEmpty()) {
                    File(progressPath).appendText("test ${description.displayName}\n")
                }
            }

            override fun testFailure(failure: Failure) {
                System.err.println(
                    "FAIL ${failure.description.displayName}: ${failure.message}"
                )
            }
        })
        val classes = args.map { className -> Class.forName(className) }
        val result = core.run(*classes.toTypedArray())
        println("Tests run: ${result.runCount}, failures: ${result.failureCount}")
        result.failures.forEach { failure ->
            System.err.println(failure.trace)
        }
        if (!result.wasSuccessful()) {
            exitProcess(1)
        }
    }
}
