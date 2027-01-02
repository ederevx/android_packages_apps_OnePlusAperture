# SPDX-FileCopyrightText: The LineageOS Project
# SPDX-License-Identifier: Apache-2.0

override TEST_OUT := $(HOME)/.tmp/aperture-hdr-capture-test
override TEST_LOCK := $(TEST_OUT).harness.lock
COMPILE_TIMEOUT_SECONDS ?= 120
RUN_TIMEOUT_SECONDS ?= 120
LOCK_TIMEOUT_SECONDS ?= $(COMPILE_TIMEOUT_SECONDS)
HEARTBEAT_SECONDS ?= 15
TIMEOUT_KILL_AFTER_SECONDS ?= 10
ROM_ROOT ?=
KOTLIN_COROUTINES_JAR ?=

REPO_ROOT := $(abspath $(CURDIR)/../../../..)
KOTLIN_SRC := $(REPO_ROOT)/app/src/main/java/org/lineageos/aperture
KOTLIN_TEST := $(REPO_ROOT)/app/src/test/java/org/lineageos/aperture
HARNESS_HEARTBEAT := sh "$(CURDIR)/run_with_heartbeat.sh"
HARNESS_VALIDATE = for value in "$(COMPILE_TIMEOUT_SECONDS)" "$(RUN_TIMEOUT_SECONDS)" "$(LOCK_TIMEOUT_SECONDS)" "$(HEARTBEAT_SECONDS)" "$(TIMEOUT_KILL_AFTER_SECONDS)"; do case "$$value" in ''|*[!0-9]*) echo "timings must be positive whole seconds" >&2; exit 2;; esac; [ "$$value" -gt 0 ] || { echo "timings must be positive whole seconds" >&2; exit 2; }; done;
HARNESS_PREPARE = exec 9>"$(TEST_LOCK)"; flock -w "$(LOCK_TIMEOUT_SECONDS)" 9; rm -rf -- "$(TEST_OUT)";

.NOTPARALLEL:

.PHONY: test-kotlin test-heartbeat clean

test-heartbeat:
	sh "$(CURDIR)/heartbeat_harness_test.sh" \
	    "$(CURDIR)/run_with_heartbeat.sh"

test-kotlin clean:
	mkdir -p "$(HOME)/.tmp"
	@set -eu; \
	$(HARNESS_VALIDATE) \
	$(HARNESS_PREPARE) \
	if [ "$@" = clean ]; then \
	    exit 0; \
	fi; \
	mkdir -p "$(TEST_OUT)"; \
	PROGRESS_FILE="$(TEST_OUT)/progress"; \
	: > "$$PROGRESS_FILE"; \
	export APERTURE_HDR_PROGRESS_FILE="$$PROGRESS_FILE"; \
	[ -n "$(ROM_ROOT)" ] || { \
	    echo "ROM_ROOT is required" >&2; \
	    exit 2; \
	}; \
	[ -r "$(KOTLIN_COROUTINES_JAR)" ] || { \
	    echo "KOTLIN_COROUTINES_JAR must identify the coroutine runtime" >&2; \
	    exit 2; \
	}; \
	mkdir -p "$(TEST_OUT)/classes"; \
	ROOT="$(ROM_ROOT)"; \
	JAVA_HOME_DIR="$$ROOT/prebuilts/jdk/jdk21/linux-x86"; \
	KOTLINC="$$ROOT/external/kotlinc/bin/kotlinc"; \
	JAVA="$$JAVA_HOME_DIR/bin/java"; \
	ANDROID_JAR="$$ROOT/prebuilts/sdk/current/public/android.jar"; \
	JUNIT="$$ROOT/external/libphonenumber/lib/junit-4.13.1.jar"; \
	HAM="$$ROOT/prebuilts/devtools/tools/lib/hamcrest-core-1.3.jar"; \
	STDLIB="$$ROOT/external/kotlinc/lib/kotlin-stdlib.jar"; \
	COROUTINES="$(KOTLIN_COROUTINES_JAR)"; \
	FILES="$(KOTLIN_SRC)/models/CameraMode.kt \
	    $(KOTLIN_SRC)/models/CameraFacing.kt \
	    $(KOTLIN_SRC)/models/CameraType.kt \
	    $(KOTLIN_SRC)/models/FlashMode.kt \
	    $(KOTLIN_SRC)/models/HdrCapturePolicy.kt \
	    $(KOTLIN_SRC)/models/HdrCaptureState.kt \
	    $(KOTLIN_SRC)/models/PhotoHdrReadinessPolicy.kt \
	    $(KOTLIN_SRC)/models/ManualPhotoOwnership.kt \
	    $(KOTLIN_SRC)/models/ManualPhotoReleasePolicy.kt \
	    $(KOTLIN_SRC)/models/CaptureRequestSession.kt \
	    $(KOTLIN_SRC)/utils/HdrCaptureController.kt \
	    $(KOTLIN_SRC)/models/PhotoOutputFormat.kt \
	    $(KOTLIN_TEST)/ProgressTestRunner.kt \
	    $(KOTLIN_TEST)/models/HdrCapturePolicyTest.kt \
	    $(KOTLIN_TEST)/models/HdrCaptureStateTest.kt \
	    $(KOTLIN_TEST)/models/PhotoHdrReadinessPolicyTest.kt \
	    $(KOTLIN_TEST)/models/ManualPhotoOwnershipTest.kt \
	    $(KOTLIN_TEST)/models/ManualPhotoReleasePolicyTest.kt \
	    $(KOTLIN_TEST)/models/CaptureRequestSessionTest.kt \
	    $(KOTLIN_TEST)/utils/HdrCaptureControllerTest.kt"; \
	$(HARNESS_HEARTBEAT) "compile-kotlin" "$(HEARTBEAT_SECONDS)" \
	    "$$PROGRESS_FILE" \
	    timeout --kill-after="$(TIMEOUT_KILL_AFTER_SECONDS)" \
	    "$(COMPILE_TIMEOUT_SECONDS)" \
	    env JAVA_HOME="$$JAVA_HOME_DIR" PATH="$$JAVA_HOME_DIR/bin:$$PATH" \
	    "$$KOTLINC" -jvm-target 17 \
	    -classpath "$$ANDROID_JAR:$$JUNIT:$$HAM:$$COROUTINES" \
	    -d "$(TEST_OUT)/classes" $$FILES; \
	$(HARNESS_HEARTBEAT) "run-kotlin-tests" "$(HEARTBEAT_SECONDS)" \
	    "$$PROGRESS_FILE" \
	    timeout --kill-after="$(TIMEOUT_KILL_AFTER_SECONDS)" \
	    "$(RUN_TIMEOUT_SECONDS)" \
	    "$$JAVA" -Djava.io.tmpdir="$(TEST_OUT)" \
	    -cp "$(TEST_OUT)/classes:$$ANDROID_JAR:$$JUNIT:$$HAM:$$STDLIB:$$COROUTINES" \
	    org.lineageos.aperture.ProgressTestRunner \
	    org.lineageos.aperture.models.HdrCapturePolicyTest \
	    org.lineageos.aperture.models.HdrCaptureStateTest \
	    org.lineageos.aperture.models.PhotoHdrReadinessPolicyTest \
	    org.lineageos.aperture.models.ManualPhotoOwnershipTest \
	    org.lineageos.aperture.models.ManualPhotoReleasePolicyTest \
	    org.lineageos.aperture.models.CaptureRequestSessionTest \
	    org.lineageos.aperture.utils.HdrCaptureControllerTest
