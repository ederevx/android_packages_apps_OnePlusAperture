/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

#include "hdr_fusion_core.h"

#include <jni.h>
#include <limits.h>
#include <stdint.h>
#include <stdlib.h>

namespace {

struct JniCancelContext {
    JNIEnv* env;
    jobject supplier;
    jmethodID method;
    bool failed;
};

bool JniIsCancelled(void* rawContext) {
    JniCancelContext* context = static_cast<JniCancelContext*>(rawContext);
    if (context == nullptr || context->env == nullptr ||
        context->supplier == nullptr || context->method == nullptr) {
        return false;
    }
    const jboolean cancelled = context->env->CallBooleanMethod(
            context->supplier, context->method);
    if (context->env->ExceptionCheck()) {
        context->failed = true;
        return true;
    }
    return cancelled == JNI_TRUE;
}

void ThrowByName(JNIEnv* env, const char* className, const char* message) {
    if (env == nullptr || env->ExceptionCheck()) {
        return;
    }
    jclass clazz = env->FindClass(className);
    if (clazz == nullptr) {
        return;
    }
    env->ThrowNew(clazz, message);
    env->DeleteLocalRef(clazz);
}

}  // namespace

extern "C" JNIEXPORT jintArray JNICALL
Java_org_lineageos_aperture_utils_HdrFusion_nativeFuse(
        JNIEnv* env, jobject /* thiz */, jobjectArray javaFrames,
        jint width, jint height, jobject javaSupplier) {
    if (env == nullptr) {
        return nullptr;
    }
    if (javaFrames == nullptr || width <= 0 || height <= 0) {
        ThrowByName(env, "java/lang/IllegalArgumentException",
                    "Invalid HDR fusion arguments");
        return nullptr;
    }
    const jint frameCount = env->GetArrayLength(javaFrames);
    if (frameCount < 1) {
        ThrowByName(env, "java/lang/IllegalArgumentException",
                    "At least one HDR frame is required");
        return nullptr;
    }
    const int64_t pixelCount64 =
            static_cast<int64_t>(width) * static_cast<int64_t>(height);
    if (pixelCount64 > INT32_MAX) {
        ThrowByName(env, "java/lang/IllegalArgumentException",
                    "HDR frame dimensions are too large");
        return nullptr;
    }
    const jint pixelCount = static_cast<jint>(pixelCount64);

    jclass intArrayClass = env->FindClass("[I");
    if (intArrayClass == nullptr) {
        return nullptr;
    }

    const uint64_t maxSize =
            static_cast<uint64_t>(static_cast<size_t>(-1));
    const uint64_t frameBytes =
            static_cast<uint64_t>(pixelCount) * sizeof(int32_t);
    if (frameBytes == 0 ||
        static_cast<uint64_t>(frameCount) > maxSize / frameBytes ||
        static_cast<uint64_t>(frameCount) >
                maxSize / sizeof(int32_t*)) {
        env->DeleteLocalRef(intArrayClass);
        ThrowByName(env, "java/lang/OutOfMemoryError",
                    "Unable to allocate HDR fusion buffers");
        return nullptr;
    }

    int32_t* storage = static_cast<int32_t*>(
            malloc(static_cast<size_t>(frameCount) * frameBytes));
    int32_t** framePointers = static_cast<int32_t**>(
            malloc(static_cast<size_t>(frameCount) * sizeof(int32_t*)));
    if (storage == nullptr || framePointers == nullptr) {
        free(storage);
        free(framePointers);
        env->DeleteLocalRef(intArrayClass);
        ThrowByName(env, "java/lang/OutOfMemoryError",
                    "Unable to allocate HDR fusion buffers");
        return nullptr;
    }

    for (jint i = 0; i < frameCount; ++i) {
        jobject element = env->GetObjectArrayElement(javaFrames, i);
        if (element == nullptr) {
            if (env->ExceptionCheck()) {
                free(storage);
                free(framePointers);
                return nullptr;
            }
            free(storage);
            free(framePointers);
            env->DeleteLocalRef(intArrayClass);
            ThrowByName(env, "java/lang/IllegalArgumentException",
                        "HDR frame is null");
            return nullptr;
        }
        if (env->IsInstanceOf(element, intArrayClass) != JNI_TRUE) {
            env->DeleteLocalRef(element);
            free(storage);
            free(framePointers);
            env->DeleteLocalRef(intArrayClass);
            ThrowByName(env, "java/lang/IllegalArgumentException",
                        "HDR frame is not an int array");
            return nullptr;
        }
        jintArray array = static_cast<jintArray>(element);
        const jsize length = env->GetArrayLength(array);
        if (length != pixelCount) {
            env->DeleteLocalRef(element);
            free(storage);
            free(framePointers);
            env->DeleteLocalRef(intArrayClass);
            ThrowByName(env, "java/lang/IllegalArgumentException",
                        "Frame dimensions do not match");
            return nullptr;
        }
        int32_t* destination = storage +
                static_cast<size_t>(i) * static_cast<size_t>(pixelCount);
        framePointers[i] = destination;
        env->GetIntArrayRegion(array, 0, pixelCount, destination);
        if (env->ExceptionCheck()) {
            free(storage);
            free(framePointers);
            return nullptr;
        }
        env->DeleteLocalRef(element);
    }
    env->DeleteLocalRef(intArrayClass);

    int32_t* nativeOutput = static_cast<int32_t*>(
            malloc(static_cast<size_t>(pixelCount) * sizeof(int32_t)));
    if (nativeOutput == nullptr) {
        free(storage);
        free(framePointers);
        ThrowByName(env, "java/lang/OutOfMemoryError",
                    "Unable to allocate HDR fusion output");
        return nullptr;
    }

    JniCancelContext cancelContext{env, javaSupplier, nullptr, false};
    const bool hasSupplier = javaSupplier != nullptr;
    if (hasSupplier) {
        jclass supplierClass =
                env->FindClass("java/util/function/BooleanSupplier");
        if (supplierClass == nullptr) {
            free(nativeOutput);
            free(storage);
            free(framePointers);
            return nullptr;
        }
        cancelContext.method = env->GetMethodID(
                supplierClass, "getAsBoolean", "()Z");
        if (cancelContext.method == nullptr) {
            free(nativeOutput);
            free(storage);
            free(framePointers);
            return nullptr;
        }
        env->DeleteLocalRef(supplierClass);
    }

    const aperture_hdr::FuseStatus status = aperture_hdr::Fuse(
            framePointers, frameCount, width, height, nativeOutput,
            hasSupplier ? &JniIsCancelled : nullptr,
            hasSupplier ? &cancelContext : nullptr);
    free(storage);
    free(framePointers);

    if (cancelContext.failed) {
        free(nativeOutput);
        return nullptr;
    }
    if (status == aperture_hdr::FUSE_OK) {
        jintArray result = env->NewIntArray(pixelCount);
        if (result == nullptr) {
            free(nativeOutput);
            return nullptr;
        }
        env->SetIntArrayRegion(result, 0, pixelCount, nativeOutput);
        free(nativeOutput);
        if (env->ExceptionCheck()) {
            return nullptr;
        }
        return result;
    }
    free(nativeOutput);
    if (status == aperture_hdr::FUSE_CANCELLED) {
        ThrowByName(env, "java/lang/InterruptedException",
                    "HDR fusion cancelled");
    } else if (status == aperture_hdr::FUSE_INVALID_ARGUMENT) {
        ThrowByName(env, "java/lang/IllegalArgumentException",
                    "Invalid HDR fusion arguments");
    } else if (status == aperture_hdr::FUSE_OUT_OF_MEMORY) {
        ThrowByName(env, "java/lang/OutOfMemoryError",
                    "Unable to allocate HDR fusion buffers");
    } else {
        ThrowByName(env, "java/lang/IllegalStateException",
                    "Unexpected HDR fusion failure");
    }
    return nullptr;
}
