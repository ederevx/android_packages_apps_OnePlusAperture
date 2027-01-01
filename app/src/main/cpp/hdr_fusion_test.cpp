/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

#include "hdr_fusion_core.h"
#include "hdr_fusion_workers.h"

#include <math.h>
#include <pthread.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

#include <algorithm>
#include <thread>
#include <vector>

namespace {

int gFailures = 0;
constexpr uint64_t kExpectedGoldenFuseHash = 0x2ed3c36213a8e924ULL;

#define CHECK(condition)                                                   \
    do {                                                                   \
        if (!(condition)) {                                                \
            fprintf(stderr, "FAIL %s:%d: %s\n", __FILE__, __LINE__,        \
                    #condition);                                           \
            ++gFailures;                                                   \
        }                                                                  \
    } while (0)

std::vector<int32_t> TexturedReference(int width, int height) {
    std::vector<int32_t> frame(static_cast<size_t>(width) * height);
    for (int y = 0; y < height; ++y) {
        for (int x = 0; x < width; ++x) {
            const int value =
                    (x * 37 + y * 17 + (x ^ y) * 23) & 0xFF;
            frame[static_cast<size_t>(y) * width + x] =
                    static_cast<int32_t>(
                            0xFF000000u |
                            (static_cast<uint32_t>(value) << 16) |
                            (static_cast<uint32_t>(value) << 8) |
                            static_cast<uint32_t>(value));
        }
    }
    return frame;
}

std::vector<int32_t> ShiftedFrame(const std::vector<int32_t>& reference,
                                  int width, int height,
                                  int shiftX, int shiftY) {
    std::vector<int32_t> frame(static_cast<size_t>(width) * height);
    for (int y = 0; y < height; ++y) {
        for (int x = 0; x < width; ++x) {
            const int sx = x + shiftX;
            const int sy = y + shiftY;
            const uint32_t source =
                    (sx >= 0 && sx < width && sy >= 0 && sy < height)
                            ? static_cast<uint32_t>(
                                      reference[static_cast<size_t>(sy) *
                                                width + sx])
                            : 0xFF404040u;
            const int luma =
                    static_cast<int>(((source >> 16) & 0xFFu) / 2u);
            frame[static_cast<size_t>(y) * width + x] =
                    static_cast<int32_t>(
                            0xFF000000u |
                            (static_cast<uint32_t>(luma) << 16) |
                            (static_cast<uint32_t>(luma) << 8) |
                            static_cast<uint32_t>(luma));
        }
    }
    return frame;
}

int32_t GoldenSourcePixel(int x, int y) {
    const int r = (x * 37 + y * 17 + (x ^ y) * 23) & 0xFF;
    const int g = (x * 13 + y * 29 + 64) & 0xFF;
    const int b = (x * 7 + y * 31 + 128) & 0xFF;
    return static_cast<int32_t>(
            0xFF000000u |
            (static_cast<uint32_t>(r) << 16) |
            (static_cast<uint32_t>(g) << 8) |
            static_cast<uint32_t>(b));
}

std::vector<int32_t> GoldenFrame(int width, int height,
                                 int shiftX, int shiftY,
                                 int numerator, int denominator) {
    std::vector<int32_t> frame(static_cast<size_t>(width) * height);
    for (int y = 0; y < height; ++y) {
        for (int x = 0; x < width; ++x) {
            const int sx = x + shiftX;
            const int sy = y + shiftY;
            const uint32_t src =
                    (sx >= 0 && sx < width && sy >= 0 && sy < height)
                            ? static_cast<uint32_t>(
                                      GoldenSourcePixel(sx, sy))
                            : 0xFF404040u;
            int r = static_cast<int>(((src >> 16) & 0xFFu) * numerator) /
                    denominator;
            int g = static_cast<int>(((src >> 8) & 0xFFu) * numerator) /
                    denominator;
            int b = static_cast<int>((src & 0xFFu) * numerator) /
                    denominator;
            if (r > 255) r = 255;
            if (g > 255) g = 255;
            if (b > 255) b = 255;
            frame[static_cast<size_t>(y) * width + x] =
                    static_cast<int32_t>(
                            0xFF000000u |
                            (static_cast<uint32_t>(r) << 16) |
                            (static_cast<uint32_t>(g) << 8) |
                            static_cast<uint32_t>(b));
        }
    }
    return frame;
}

uint64_t Fnv1a64(const std::vector<int32_t>& pixels) {
    uint64_t hash = 0xcbf29ce484222325ULL;
    for (int32_t pixel : pixels) {
        hash ^= static_cast<uint32_t>(pixel);
        hash *= 0x100000001b3ULL;
    }
    return hash;
}

int32_t GrayPixel(int value) {
    if (value < 0) value = 0;
    if (value > 255) value = 255;
    return static_cast<int32_t>(
            0xFF000000u |
            (static_cast<uint32_t>(value) << 16) |
            (static_cast<uint32_t>(value) << 8) |
            static_cast<uint32_t>(value));
}

double SrgbToLinear(double encoded) {
    return encoded <= 0.04045
            ? encoded / 12.92
            : pow((encoded + 0.055) / 1.055, 2.4);
}

double LinearToSrgb(double linear) {
    if (linear <= 0.0) return 0.0;
    if (linear >= 1.0) return 1.0;
    return linear <= 0.0031308
            ? 12.92 * linear
            : 1.055 * pow(linear, 1.0 / 2.4) - 0.055;
}

std::vector<int32_t> GrayFrame(int width, int height, int encoded) {
    return std::vector<int32_t>(
            static_cast<size_t>(width) * height, GrayPixel(encoded));
}

std::vector<int32_t> ApplyExposureRatio(
        const std::vector<int32_t>& reference, double ratio) {
    std::vector<int32_t> frame(reference.size());
    for (size_t i = 0; i < reference.size(); ++i) {
        const uint32_t pixel = static_cast<uint32_t>(reference[i]);
        const double channels[3] = {
                static_cast<double>((pixel >> 16) & 0xFFu) / 255.0,
                static_cast<double>((pixel >> 8) & 0xFFu) / 255.0,
                static_cast<double>(pixel & 0xFFu) / 255.0,
        };
        int values[3];
        for (int channel = 0; channel < 3; ++channel) {
            const double linear = SrgbToLinear(channels[channel]) * ratio;
            const double encoded = LinearToSrgb(linear);
            int value = static_cast<int>(floor(encoded * 255.0 + 0.5));
            if (value < 0) value = 0;
            if (value > 255) value = 255;
            values[channel] = value;
        }
        frame[i] = static_cast<int32_t>(
                0xFF000000u |
                (static_cast<uint32_t>(values[0]) << 16) |
                (static_cast<uint32_t>(values[1]) << 8) |
                static_cast<uint32_t>(values[2]));
    }
    return frame;
}

struct RatioOptions {
    std::vector<double> ratios;
    aperture_hdr::ExecutionOptions options;

    RatioOptions(int referenceIndex,
                 std::initializer_list<double> values)
            : ratios(values) {
        options.referenceIndex = referenceIndex;
        options.exposureRatios = ratios.data();
        options.exposureRatioCount = static_cast<int32_t>(ratios.size());
    }
};

struct CancelCounter {
    int calls = 0;
    bool result = false;
};

bool CountCancel(void* context) {
    CancelCounter* counter = static_cast<CancelCounter*>(context);
    ++counter->calls;
    return counter->result;
}

void ReturnsSingleFrameCopy() {
    const int32_t frame[] = {
            static_cast<int32_t>(0xFFFF0000u),
            static_cast<int32_t>(0xFF00FF00u),
    };
    const int32_t* frames[] = {frame};
    int32_t out[2] = {0, 0};
    const aperture_hdr::FuseStatus status = aperture_hdr::Fuse(
            frames, 1, 2, 1, out, nullptr, nullptr);
    CHECK(status == aperture_hdr::FUSE_OK);
    CHECK(out[0] == frame[0]);
    CHECK(out[1] == frame[1]);
}

void PreservesDimensionsAndFusesBrightAndDarkFrames() {
    const int32_t dark[] = {
            static_cast<int32_t>(0xFF101010u),
            static_cast<int32_t>(0xFF101010u),
            static_cast<int32_t>(0xFF101010u),
            static_cast<int32_t>(0xFF101010u),
    };
    const int32_t bright[] = {
            static_cast<int32_t>(0xFFF0F0F0u),
            static_cast<int32_t>(0xFFF0F0F0u),
            static_cast<int32_t>(0xFFF0F0F0u),
            static_cast<int32_t>(0xFFF0F0F0u),
    };
    const int32_t* frames[] = {dark, bright};
    int32_t out[4] = {0, 0, 0, 0};
    const aperture_hdr::FuseStatus status = aperture_hdr::Fuse(
            frames, 2, 2, 2, out, nullptr, nullptr);
    CHECK(status == aperture_hdr::FUSE_OK);
    for (int32_t pixel : out) {
        CHECK((static_cast<uint32_t>(pixel) >> 24) == 0xFFu);
    }
    const int red = (static_cast<uint32_t>(out[0]) >> 16) & 0xFFu;
    CHECK(red >= 0x10 && red <= 0xF0);
}

void UniformFramesPreferZeroTranslation() {
    constexpr int kWidth = 16;
    constexpr int kHeight = 16;
    std::vector<int32_t> dark(static_cast<size_t>(kWidth) * kHeight,
                              static_cast<int32_t>(0xFF202020u));
    std::vector<int32_t> bright(static_cast<size_t>(kWidth) * kHeight,
                                static_cast<int32_t>(0xFFE0E0E0u));
    const int32_t* frames[] = {dark.data(), bright.data()};
    aperture_hdr::Offset offsets[2] = {{0, 0}, {0, 0}};
    const aperture_hdr::FuseStatus status = aperture_hdr::EstimateOffsets(
            frames, 2, kWidth, kHeight, offsets);
    CHECK(status == aperture_hdr::FUSE_OK);
    CHECK(offsets[0].x == 0 && offsets[0].y == 0);
}

void ZeroMotionInputsStayStill() {
    constexpr int kWidth = 32;
    constexpr int kHeight = 32;
    const std::vector<int32_t> reference =
            TexturedReference(kWidth, kHeight);
    const std::vector<int32_t> copy = reference;
    const int32_t* frames[] = {reference.data(), copy.data()};
    aperture_hdr::Offset offsets[2] = {{0, 0}, {0, 0}};
    const aperture_hdr::FuseStatus status = aperture_hdr::EstimateOffsets(
            frames, 2, kWidth, kHeight, offsets);
    CHECK(status == aperture_hdr::FUSE_OK);
    CHECK(offsets[0].x == 0 && offsets[0].y == 0);
}

void TexturedTranslationIsRecoveredDespiteExposureDifference() {
    constexpr int kWidth = 512;
    constexpr int kHeight = 384;
    const std::vector<int32_t> reference =
            TexturedReference(kWidth, kHeight);
    const std::vector<int32_t> shifted =
            ShiftedFrame(reference, kWidth, kHeight, 2, 1);
    const int32_t* frames[] = {shifted.data(), reference.data()};
    aperture_hdr::Offset offsets[2] = {{0, 0}, {0, 0}};
    const aperture_hdr::FuseStatus status = aperture_hdr::EstimateOffsets(
            frames, 2, kWidth, kHeight, offsets);
    CHECK(status == aperture_hdr::FUSE_OK);
    CHECK(!(offsets[0].x == 0 && offsets[0].y == 0));
    CHECK(offsets[0].x == -2);
    CHECK(offsets[0].y == -1);
}

void RefinementRecoversTranslationAtRefinementScale() {
    constexpr int kWidth = 1024;
    constexpr int kHeight = 768;
    const std::vector<int32_t> reference =
            TexturedReference(kWidth, kHeight);
    const std::vector<int32_t> shifted =
            ShiftedFrame(reference, kWidth, kHeight, 2, 1);
    const int32_t* frames[] = {shifted.data(), reference.data()};
    aperture_hdr::Offset offsets[2] = {{0, 0}, {0, 0}};
    const aperture_hdr::FuseStatus status = aperture_hdr::EstimateOffsets(
            frames, 2, kWidth, kHeight, offsets);
    CHECK(status == aperture_hdr::FUSE_OK);
    CHECK(offsets[0].x == -2);
    CHECK(offsets[0].y == -1);
}

void RefinementRecoversCoarseDisplacementBeyondSearchMargin() {
    constexpr int kWidth = 2304;
    constexpr int kHeight = 1728;
    const std::vector<int32_t> reference =
            TexturedReference(kWidth, kHeight);
    const std::vector<int32_t> shifted =
            ShiftedFrame(reference, kWidth, kHeight, 12, 8);
    const int32_t* frames[] = {shifted.data(), reference.data()};
    aperture_hdr::Offset offsets[2] = {{0, 0}, {0, 0}};
    const aperture_hdr::FuseStatus status = aperture_hdr::EstimateOffsets(
            frames, 2, kWidth, kHeight, offsets);
    CHECK(status == aperture_hdr::FUSE_OK);
    CHECK(offsets[0].x == -12);
    CHECK(offsets[0].y == -8);
}

void FullSizeZeroMotionStaysStill() {
    constexpr int kWidth = 2304;
    constexpr int kHeight = 1728;
    const std::vector<int32_t> reference =
            TexturedReference(kWidth, kHeight);
    const std::vector<int32_t> shifted =
            ShiftedFrame(reference, kWidth, kHeight, 0, 0);
    const int32_t* frames[] = {shifted.data(), reference.data()};
    aperture_hdr::Offset offsets[2] = {{0, 0}, {0, 0}};
    const aperture_hdr::FuseStatus status = aperture_hdr::EstimateOffsets(
            frames, 2, kWidth, kHeight, offsets);
    CHECK(status == aperture_hdr::FUSE_OK);
    CHECK(offsets[0].x == 0 && offsets[0].y == 0);
}

void RepeatingTextureShiftedByFullPeriodPrefersZero() {
    constexpr int kWidth = 512;
    constexpr int kHeight = 384;
    constexpr int kPeriod = 16;
    std::vector<int32_t> reference(static_cast<size_t>(kWidth) * kHeight);
    for (int y = 0; y < kHeight; ++y) {
        for (int x = 0; x < kWidth; ++x) {
            reference[static_cast<size_t>(y) * kWidth + x] =
                    (((x / 8) + (y / 8)) % 2 == 0)
                            ? static_cast<int32_t>(0xFF202020u)
                            : static_cast<int32_t>(0xFFE0E0E0u);
        }
    }
    std::vector<int32_t> shifted(static_cast<size_t>(kWidth) * kHeight);
    for (int y = 0; y < kHeight; ++y) {
        for (int x = 0; x < kWidth; ++x) {
            shifted[static_cast<size_t>(y) * kWidth + x] =
                    reference[static_cast<size_t>(y) * kWidth +
                              ((x + kPeriod) % kWidth)];
        }
    }
    const int32_t* frames[] = {shifted.data(), reference.data()};
    aperture_hdr::Offset offsets[2] = {{0, 0}, {0, 0}};
    const aperture_hdr::FuseStatus status = aperture_hdr::EstimateOffsets(
            frames, 2, kWidth, kHeight, offsets);
    CHECK(status == aperture_hdr::FUSE_OK);
    CHECK(offsets[0].x == 0 && offsets[0].y == 0);
}

void CancellationIsReportedDuringFusion() {
    std::vector<int32_t> frame(16 * 16,
                               static_cast<int32_t>(0xFF808080u));
    const int32_t* frames[] = {frame.data(), frame.data()};
    std::vector<int32_t> out(16 * 16, 0x7F7F7F7F);
    CancelCounter counter;
    counter.result = true;
    const aperture_hdr::FuseStatus status = aperture_hdr::Fuse(
            frames, 2, 16, 16, out.data(), &CountCancel, &counter);
    CHECK(status == aperture_hdr::FUSE_CANCELLED);
    CHECK(counter.calls > 0);
    for (int32_t pixel : out) {
        CHECK(pixel == 0x7F7F7F7F);
    }
}

void GoldenFuseHash64x48() {
    constexpr int kWidth = 64;
    constexpr int kHeight = 48;
    const std::vector<int32_t> frame0 =
            GoldenFrame(kWidth, kHeight, 2, 1, 3, 5);
    const std::vector<int32_t> frame1 =
            GoldenFrame(kWidth, kHeight, 0, 0, 1, 1);
    const std::vector<int32_t> frame2 =
            GoldenFrame(kWidth, kHeight, 0, 0, 5, 4);
    const int32_t* frames[] = {
            frame0.data(), frame1.data(), frame2.data(),
    };
    std::vector<int32_t> out(static_cast<size_t>(kWidth) * kHeight);
    const aperture_hdr::FuseStatus status = aperture_hdr::Fuse(
            frames, 3, kWidth, kHeight, out.data(), nullptr, nullptr);
    CHECK(status == aperture_hdr::FUSE_OK);

    aperture_hdr::Offset offsets[3] = {{0, 0}, {0, 0}, {0, 0}};
    const aperture_hdr::FuseStatus offsetStatus =
            aperture_hdr::EstimateOffsets(frames, 3, kWidth, kHeight,
                                          offsets);
    CHECK(offsetStatus == aperture_hdr::FUSE_OK);
    CHECK(offsets[0].x == -2 && offsets[0].y == -1);
    CHECK(offsets[1].x == 0 && offsets[1].y == 0);
    CHECK(offsets[2].x == 0 && offsets[2].y == 0);

    const uint64_t hash = Fnv1a64(out);
    if (hash != kExpectedGoldenFuseHash) {
        fprintf(stderr, "golden hash got 0x%016llx expected 0x%016llx\n",
                static_cast<unsigned long long>(hash),
                static_cast<unsigned long long>(kExpectedGoldenFuseHash));
    }
    CHECK(hash == kExpectedGoldenFuseHash);
}

void FourFramesFuse() {
    constexpr int kWidth = 20;
    constexpr int kHeight = 10;
    const std::vector<int32_t> frame0 =
            GoldenFrame(kWidth, kHeight, 0, 0, 1, 1);
    const std::vector<int32_t> frame1 =
            GoldenFrame(kWidth, kHeight, 1, 0, 4, 5);
    const std::vector<int32_t> frame2 =
            GoldenFrame(kWidth, kHeight, 0, 0, 1, 1);
    const std::vector<int32_t> frame3 =
            GoldenFrame(kWidth, kHeight, 0, 1, 5, 4);
    const int32_t* frames[] = {
            frame0.data(), frame1.data(), frame2.data(), frame3.data(),
    };
    std::vector<int32_t> out(static_cast<size_t>(kWidth) * kHeight);
    const aperture_hdr::FuseStatus status = aperture_hdr::Fuse(
            frames, 4, kWidth, kHeight, out.data(), nullptr, nullptr);
    CHECK(status == aperture_hdr::FUSE_OK);
    CHECK(out.size() == static_cast<size_t>(kWidth) * kHeight);
    for (int32_t pixel : out) {
        CHECK((static_cast<uint32_t>(pixel) >> 24) == 0xFFu);
    }
}

void OddDimensionsFuse() {
    constexpr int kWidth = 17;
    constexpr int kHeight = 13;
    const std::vector<int32_t> reference =
            TexturedReference(kWidth, kHeight);
    const std::vector<int32_t> shifted =
            ShiftedFrame(reference, kWidth, kHeight, 1, 1);
    const int32_t* frames[] = {shifted.data(), reference.data()};
    std::vector<int32_t> out(static_cast<size_t>(kWidth) * kHeight);
    const aperture_hdr::FuseStatus status = aperture_hdr::Fuse(
            frames, 2, kWidth, kHeight, out.data(), nullptr, nullptr);
    CHECK(status == aperture_hdr::FUSE_OK);
    CHECK(out.size() == static_cast<size_t>(kWidth) * kHeight);
    for (int32_t pixel : out) {
        CHECK((static_cast<uint32_t>(pixel) >> 24) == 0xFFu);
    }
}

void InvalidArgumentsRejected() {
    const int32_t frame[] = {0x00000000};
    const int32_t* frames[] = {frame};
    int32_t out[1] = {0};
    aperture_hdr::Offset offset = {0, 0};

    CHECK(aperture_hdr::Fuse(frames, 1, 0, 1, out, nullptr, nullptr) ==
          aperture_hdr::FUSE_INVALID_ARGUMENT);
    CHECK(aperture_hdr::Fuse(frames, 1, 1, 0, out, nullptr, nullptr) ==
          aperture_hdr::FUSE_INVALID_ARGUMENT);
    CHECK(aperture_hdr::Fuse(frames, 0, 1, 1, out, nullptr, nullptr) ==
          aperture_hdr::FUSE_INVALID_ARGUMENT);
    CHECK(aperture_hdr::Fuse(nullptr, 1, 1, 1, out, nullptr, nullptr) ==
          aperture_hdr::FUSE_INVALID_ARGUMENT);
    CHECK(aperture_hdr::Fuse(frames, 1, 1, 1, nullptr, nullptr, nullptr) ==
          aperture_hdr::FUSE_INVALID_ARGUMENT);
    CHECK(aperture_hdr::EstimateOffsets(frames, 1, 0, 1, &offset) ==
          aperture_hdr::FUSE_INVALID_ARGUMENT);
    CHECK(aperture_hdr::EstimateOffsets(nullptr, 1, 1, 1, &offset) ==
          aperture_hdr::FUSE_INVALID_ARGUMENT);
}

void ExplicitReferenceSelectsRequestedFrame() {
    constexpr int kWidth = 512;
    constexpr int kHeight = 384;
    const std::vector<int32_t> reference =
            TexturedReference(kWidth, kHeight);
    const std::vector<int32_t> shifted =
            ShiftedFrame(reference, kWidth, kHeight, 2, 1);
    const int32_t* frames[] = {shifted.data(), reference.data()};
    aperture_hdr::Offset offsets[2] = {{0, 0}, {0, 0}};
    aperture_hdr::ExecutionOptions options;
    options.referenceIndex = 0;
    CHECK(aperture_hdr::EstimateOffsetsWithOptions(
                  frames, 2, kWidth, kHeight, offsets, options) ==
          aperture_hdr::FUSE_OK);
    CHECK(offsets[0].x == 0 && offsets[0].y == 0);
    CHECK(offsets[1].x == 2 && offsets[1].y == 1);
}

void InvalidExposureMetadataIsRejected() {
    const int32_t frame[] = {static_cast<int32_t>(0xFF808080u)};
    const int32_t* frames[] = {frame, frame};
    int32_t out[1] = {0};
    aperture_hdr::Offset offsets[2] = {};
    const double valid[] = {1.0, 1.0};

    aperture_hdr::ExecutionOptions invalidReference;
    invalidReference.referenceIndex = 2;
    CHECK(aperture_hdr::FuseWithOptions(
                  frames, 2, 1, 1, out, nullptr, nullptr,
                  invalidReference) == aperture_hdr::FUSE_INVALID_ARGUMENT);
    CHECK(aperture_hdr::EstimateOffsetsWithOptions(
                  frames, 2, 1, 1, offsets,
                  invalidReference) == aperture_hdr::FUSE_INVALID_ARGUMENT);

    aperture_hdr::ExecutionOptions wrongCount;
    wrongCount.exposureRatios = valid;
    wrongCount.exposureRatioCount = 1;
    CHECK(aperture_hdr::FuseWithOptions(
                  frames, 2, 1, 1, out, nullptr, nullptr,
                  wrongCount) == aperture_hdr::FUSE_INVALID_ARGUMENT);

    const double zero[] = {0.0, 1.0};
    const double negative[] = {-1.0, 1.0};
    const double nanValue[] = {NAN, 1.0};
    const double infinite[] = {INFINITY, 1.0};
    const double wrongReference[] = {1.0, 2.0};
    const double* invalidRatios[] = {
            zero, negative, nanValue, infinite, wrongReference,
    };
    for (const double* ratios : invalidRatios) {
        aperture_hdr::ExecutionOptions options;
        options.exposureRatios = ratios;
        options.exposureRatioCount = 2;
        CHECK(aperture_hdr::FuseWithOptions(
                      frames, 2, 1, 1, out, nullptr, nullptr,
                      options) == aperture_hdr::FUSE_INVALID_ARGUMENT);
        CHECK(aperture_hdr::EstimateOffsetsWithOptions(
                      frames, 2, 1, 1, offsets,
                      options) == aperture_hdr::FUSE_INVALID_ARGUMENT);
    }

    aperture_hdr::ExecutionOptions validOptions;
    validOptions.referenceIndex = 0;
    validOptions.exposureRatios = valid;
    validOptions.exposureRatioCount = 2;
    CHECK(aperture_hdr::FuseWithOptions(
                  frames, 2, 1, 1, out, nullptr, nullptr,
                  validOptions) == aperture_hdr::FUSE_OK);
}

int GrayByte(int32_t pixel) {
    return static_cast<int>((static_cast<uint32_t>(pixel) >> 16) & 0xFFu);
}

void FuseUniformBracket(const std::vector<int32_t>& dark,
                        const std::vector<int32_t>& base,
                        const std::vector<int32_t>& bright,
                        int width, int height, int referenceIndex,
                        std::initializer_list<double> ratios,
                        std::vector<int32_t>* out) {
    const int32_t* frames[] = {dark.data(), base.data(), bright.data()};
    RatioOptions options(referenceIndex, ratios);
    out->assign(static_cast<size_t>(width) * height, 0);
    CHECK(aperture_hdr::FuseWithOptions(
                  frames, 3, width, height, out->data(),
                  nullptr, nullptr, options.options) ==
          aperture_hdr::FUSE_OK);
}

void TwoFrameBrightCompanionKeepsBaseReference() {
    constexpr int kWidth = 32;
    constexpr int kHeight = 24;
    const std::vector<int32_t> base = GrayFrame(kWidth, kHeight, 64);
    const std::vector<int32_t> bright = ApplyExposureRatio(base, 4.0);
    const int32_t* frames[] = {base.data(), bright.data()};
    RatioOptions options(0, {1.0, 4.0});
    std::vector<int32_t> out(static_cast<size_t>(kWidth) * kHeight);
    CHECK(aperture_hdr::FuseWithOptions(
                  frames, 2, kWidth, kHeight, out.data(),
                  nullptr, nullptr, options.options) ==
          aperture_hdr::FUSE_OK);
    const int baseByte = GrayByte(base[0]);
    const int outByte = GrayByte(out[0]);
    CHECK(outByte > baseByte + 1);
    CHECK(outByte <= baseByte + 31);
}

void TwoFrameDarkCompanionKeepsBaseReference() {
    constexpr int kWidth = 32;
    constexpr int kHeight = 24;
    const std::vector<int32_t> base = GrayFrame(kWidth, kHeight, 217);
    const std::vector<int32_t> dark = ApplyExposureRatio(base, 0.25);
    const int32_t* frames[] = {dark.data(), base.data()};
    RatioOptions options(1, {0.25, 1.0});
    std::vector<int32_t> out(static_cast<size_t>(kWidth) * kHeight);
    CHECK(aperture_hdr::FuseWithOptions(
                  frames, 2, kWidth, kHeight, out.data(),
                  nullptr, nullptr, options.options) ==
          aperture_hdr::FUSE_OK);
    const int baseByte = GrayByte(base[0]);
    const int outByte = GrayByte(out[0]);
    CHECK(outByte < baseByte - 1);
    CHECK(outByte >= baseByte - 46);
}

void MidtonesRemainAtReference() {
    constexpr int kWidth = 16;
    constexpr int kHeight = 16;
    for (int value : {102, 128, 178}) {
        const std::vector<int32_t> base = GrayFrame(kWidth, kHeight, value);
        const std::vector<int32_t> dark = ApplyExposureRatio(base, 0.25);
        const std::vector<int32_t> bright = ApplyExposureRatio(base, 4.0);
        std::vector<int32_t> out;
        FuseUniformBracket(dark, base, bright, kWidth, kHeight, 1,
                           {0.25, 1.0, 4.0}, &out);
        for (int32_t pixel : out) {
            CHECK(pixel == base[0]);
        }
    }
}

void OverexposedMidtonesPreserveBase() {
    constexpr int kWidth = 16;
    constexpr int kHeight = 16;
    const std::vector<int32_t> dark = GrayFrame(kWidth, kHeight, 51);
    const std::vector<int32_t> base = GrayFrame(kWidth, kHeight, 102);
    const std::vector<int32_t> bright = GrayFrame(kWidth, kHeight, 204);
    std::vector<int32_t> out;
    FuseUniformBracket(dark, base, bright, kWidth, kHeight, 1,
                       {0.25, 1.0, 4.0}, &out);
    for (int32_t pixel : out) {
        CHECK(GrayByte(pixel) == 102);
    }
}

void BrightCompanionCannotLiftHighlights() {
    constexpr int kWidth = 16;
    constexpr int kHeight = 16;
    const std::vector<int32_t> base = GrayFrame(kWidth, kHeight, 190);
    const std::vector<int32_t> bright = ApplyExposureRatio(base, 1.5);
    const int32_t* frames[] = {base.data(), bright.data()};
    RatioOptions options(0, {1.0, 1.5});
    std::vector<int32_t> out(static_cast<size_t>(kWidth) * kHeight);
    CHECK(aperture_hdr::FuseWithOptions(
                  frames, 2, kWidth, kHeight, out.data(),
                  nullptr, nullptr, options.options) ==
          aperture_hdr::FUSE_OK);
    for (int32_t pixel : out) {
        CHECK(GrayByte(pixel) <= GrayByte(base[0]));
    }
}

void ShadowRecoveryIsBounded() {
    constexpr int kWidth = 16;
    constexpr int kHeight = 16;
    const std::vector<int32_t> base = GrayFrame(kWidth, kHeight, 26);
    const std::vector<int32_t> dark = ApplyExposureRatio(base, 0.25);
    const std::vector<int32_t> bright = ApplyExposureRatio(base, 4.0);
    std::vector<int32_t> out;
    FuseUniformBracket(dark, base, bright, kWidth, kHeight, 1,
                       {0.25, 1.0, 4.0}, &out);
    const int baseByte = GrayByte(base[0]);
    const int outByte = GrayByte(out[0]);
    CHECK(outByte >= baseByte + 2);
    CHECK(outByte <= baseByte + 31);
}

void HighlightRecoveryIsBounded() {
    constexpr int kWidth = 16;
    constexpr int kHeight = 16;
    const std::vector<int32_t> base = GrayFrame(kWidth, kHeight, 217);
    const std::vector<int32_t> dark = ApplyExposureRatio(base, 0.25);
    const std::vector<int32_t> bright = ApplyExposureRatio(base, 4.0);
    std::vector<int32_t> out;
    FuseUniformBracket(dark, base, bright, kWidth, kHeight, 1,
                       {0.25, 1.0, 4.0}, &out);
    const int baseByte = GrayByte(base[0]);
    const int outByte = GrayByte(out[0]);
    CHECK(outByte <= baseByte - 2);
    CHECK(outByte >= baseByte - 46);
}

void ClippedCompanionContributesNothing() {
    constexpr int kWidth = 16;
    constexpr int kHeight = 16;
    const std::vector<int32_t> base = GrayFrame(kWidth, kHeight, 64);
    const std::vector<int32_t> bright = GrayFrame(kWidth, kHeight, 255);
    const int32_t* frames[] = {base.data(), bright.data()};
    RatioOptions options(0, {1.0, 4.0});
    std::vector<int32_t> out(static_cast<size_t>(kWidth) * kHeight);
    CHECK(aperture_hdr::FuseWithOptions(
                  frames, 2, kWidth, kHeight, out.data(),
                  nullptr, nullptr, options.options) ==
          aperture_hdr::FUSE_OK);
    for (int32_t pixel : out) {
        CHECK(pixel == base[0]);
    }
}

void AllClippedPreservesReference() {
    constexpr int kWidth = 16;
    constexpr int kHeight = 16;
    const std::vector<int32_t> white = GrayFrame(kWidth, kHeight, 255);
    std::vector<int32_t> out;
    FuseUniformBracket(white, white, white, kWidth, kHeight, 1,
                       {0.25, 1.0, 4.0}, &out);
    for (int32_t pixel : out) {
        CHECK(pixel == white[0]);
    }
}

void SingleChannelClippingIsProtected() {
    constexpr int kWidth = 16;
    constexpr int kHeight = 16;
    const int32_t colors[3] = {
            static_cast<int32_t>(0xFFFF0000u),
            static_cast<int32_t>(0xFF00FF00u),
            static_cast<int32_t>(0xFF0000FFu),
    };
    for (int32_t color : colors) {
        std::vector<int32_t> base(static_cast<size_t>(kWidth) * kHeight,
                                  color);
        const std::vector<int32_t> dark = ApplyExposureRatio(base, 0.25);
        const std::vector<int32_t> bright = ApplyExposureRatio(base, 4.0);
        std::vector<int32_t> out;
        FuseUniformBracket(dark, base, bright, kWidth, kHeight, 1,
                           {0.25, 1.0, 4.0}, &out);
        const uint32_t ref = static_cast<uint32_t>(color);
        const uint32_t result = static_cast<uint32_t>(out[0]);
        for (int shift : {16, 8, 0}) {
            const uint32_t refChannel = (ref >> shift) & 0xFFu;
            const uint32_t outChannel = (result >> shift) & 0xFFu;
            CHECK(outChannel <= refChannel);
            CHECK(outChannel < 255u || refChannel < 255u);
        }
    }
}

void MovingPatchFallsBackToReference() {
    constexpr int kWidth = 32;
    constexpr int kHeight = 32;
    const std::vector<int32_t> base = GrayFrame(kWidth, kHeight, 64);
    std::vector<int32_t> bright = ApplyExposureRatio(base, 4.0);
    for (int y = 12; y < 20; ++y) {
        for (int x = 12; x < 20; ++x) {
            bright[static_cast<size_t>(y) * kWidth + x] =
                    GrayPixel(255);
        }
    }
    const int32_t* frames[] = {base.data(), bright.data()};
    RatioOptions options(0, {1.0, 4.0});
    std::vector<int32_t> out(static_cast<size_t>(kWidth) * kHeight);
    CHECK(aperture_hdr::FuseWithOptions(
                  frames, 2, kWidth, kHeight, out.data(),
                  nullptr, nullptr, options.options) ==
          aperture_hdr::FUSE_OK);
    const int center = GrayByte(out[16 * kWidth + 16]);
    CHECK(center >= 63 && center <= 65);
    const int outside = GrayByte(out[4 * kWidth + 4]);
    CHECK(outside > 64);
}

void StaticExposureDifferenceIsNotMotion() {
    constexpr int kWidth = 32;
    constexpr int kHeight = 24;
    const std::vector<int32_t> base = GrayFrame(kWidth, kHeight, 64);
    const std::vector<int32_t> bright = ApplyExposureRatio(base, 4.0);
    const int32_t* frames[] = {base.data(), bright.data()};
    RatioOptions options(0, {1.0, 4.0});
    std::vector<int32_t> out(static_cast<size_t>(kWidth) * kHeight);
    CHECK(aperture_hdr::FuseWithOptions(
                  frames, 2, kWidth, kHeight, out.data(),
                  nullptr, nullptr, options.options) ==
          aperture_hdr::FUSE_OK);
    CHECK(GrayByte(out[0]) > GrayByte(base[0]));
}

void ShiftedBordersUseReference() {
    constexpr int kWidth = 64;
    constexpr int kHeight = 48;
    const std::vector<int32_t> reference =
            TexturedReference(kWidth, kHeight);
    const std::vector<int32_t> shifted =
            ShiftedFrame(reference, kWidth, kHeight, 2, 1);
    const int32_t* frames[] = {shifted.data(), reference.data()};
    RatioOptions options(1, {0.5, 1.0});
    std::vector<int32_t> out(static_cast<size_t>(kWidth) * kHeight);
    CHECK(aperture_hdr::FuseWithOptions(
                  frames, 2, kWidth, kHeight, out.data(),
                  nullptr, nullptr, options.options) ==
          aperture_hdr::FUSE_OK);
    CHECK(out[0] == reference[0]);
    CHECK(GrayByte(out[1]) == GrayByte(reference[1]));
}

void ParallelToneRecoveryMatchesSerial() {
    constexpr int kWidth = 32;
    constexpr int kHeight = 24;
    const std::vector<int32_t> base = GrayFrame(kWidth, kHeight, 64);
    const std::vector<int32_t> dark = ApplyExposureRatio(base, 0.25);
    const std::vector<int32_t> bright = ApplyExposureRatio(base, 4.0);
    const int32_t* frames[] = {dark.data(), base.data(), bright.data()};
    RatioOptions ratioOptions(1, {0.25, 1.0, 4.0});
    std::vector<int32_t> serial(static_cast<size_t>(kWidth) * kHeight);
    aperture_hdr::ExecutionOptions serialOptions = ratioOptions.options;
    serialOptions.workerLimit = 1;
    CHECK(aperture_hdr::FuseWithOptions(
                  frames, 3, kWidth, kHeight, serial.data(),
                  nullptr, nullptr, serialOptions) ==
          aperture_hdr::FUSE_OK);
    for (int32_t limit : {2, 0}) {
        aperture_hdr::ExecutionOptions options = ratioOptions.options;
        options.workerLimit = limit;
        std::vector<int32_t> parallel(static_cast<size_t>(kWidth) * kHeight);
        CHECK(aperture_hdr::FuseWithOptions(
                      frames, 3, kWidth, kHeight, parallel.data(),
                      nullptr, nullptr, options) ==
              aperture_hdr::FUSE_OK);
        CHECK(parallel == serial);
    }
}

void CancellationCallbackInvokedAndNotCancelled() {
    constexpr int kWidth = 17;
    constexpr int kHeight = 13;
    const std::vector<int32_t> reference =
            TexturedReference(kWidth, kHeight);
    const std::vector<int32_t> shifted =
            ShiftedFrame(reference, kWidth, kHeight, 1, 1);
    const int32_t* frames[] = {shifted.data(), reference.data()};
    std::vector<int32_t> out(static_cast<size_t>(kWidth) * kHeight);
    CancelCounter counter;
    counter.result = false;
    const aperture_hdr::FuseStatus status = aperture_hdr::Fuse(
            frames, 2, kWidth, kHeight, out.data(),
            &CountCancel, &counter);
    CHECK(status == aperture_hdr::FUSE_OK);
    CHECK(counter.calls >= 1);
}

struct PhaseContext {
    pthread_t caller;
    int32_t cancelPhase = -1;
    int32_t observedPhase = -1;
    int32_t fusionPhaseCalls = 0;
    bool offCaller = false;
    bool cancelled = false;
    int32_t cancelPhaseCalls = 0;
};

void RecordPhase(void* raw, int32_t phase) {
    PhaseContext* context = static_cast<PhaseContext*>(raw);
    if (!pthread_equal(pthread_self(), context->caller)) {
        context->offCaller = true;
    }
    context->observedPhase = phase;
    if (phase == aperture_hdr::FUSE_PHASE_FUSION_ROWS) {
        context->cancelPhaseCalls = 0;
    }
    if (phase == context->cancelPhase &&
        phase != aperture_hdr::FUSE_PHASE_FUSION_ROWS) {
        context->cancelled = true;
    }
}

bool PhaseCancel(void* raw) {
    PhaseContext* context = static_cast<PhaseContext*>(raw);
    if (!pthread_equal(pthread_self(), context->caller)) {
        context->offCaller = true;
    }
    if (context->observedPhase == aperture_hdr::FUSE_PHASE_FUSION_ROWS) {
        ++context->cancelPhaseCalls;
        if (context->cancelPhase == aperture_hdr::FUSE_PHASE_FUSION_ROWS &&
            context->cancelPhaseCalls >= 2) {
            context->cancelled = true;
        }
    }
    return context->cancelled;
}

struct ThreadCancelContext {
    pthread_t caller;
    bool sawOffCaller = false;
    bool result = false;
};

bool ThreadCancel(void* raw) {
    ThreadCancelContext* context = static_cast<ThreadCancelContext*>(raw);
    if (!pthread_equal(pthread_self(), context->caller)) {
        context->sawOffCaller = true;
    }
    return context->result;
}

bool SameOffsets(const aperture_hdr::Offset* a,
                 const aperture_hdr::Offset* b, int32_t count) {
    for (int32_t i = 0; i < count; ++i) {
        if (a[i].x != b[i].x || a[i].y != b[i].y) {
            return false;
        }
    }
    return true;
}

void SerialAndParallelFusionAreIdentical() {
    constexpr int kWidth = 64;
    constexpr int kHeight = 48;
    const std::vector<int32_t> frame0 =
            GoldenFrame(kWidth, kHeight, 2, 1, 3, 5);
    const std::vector<int32_t> frame1 =
            GoldenFrame(kWidth, kHeight, 0, 0, 1, 1);
    const std::vector<int32_t> frame2 =
            GoldenFrame(kWidth, kHeight, 0, 0, 5, 4);
    const int32_t* frames[] = {frame0.data(), frame1.data(), frame2.data()};
    std::vector<int32_t> serial(static_cast<size_t>(kWidth) * kHeight);
    aperture_hdr::ExecutionOptions serialOptions;
    serialOptions.workerLimit = 1;
    CHECK(aperture_hdr::FuseWithOptions(
                  frames, 3, kWidth, kHeight, serial.data(),
                  nullptr, nullptr, serialOptions) ==
          aperture_hdr::FUSE_OK);
    for (int32_t limit : {2, 0}) {
        aperture_hdr::ExecutionOptions options;
        options.workerLimit = limit;
        std::vector<int32_t> parallel(
                static_cast<size_t>(kWidth) * kHeight);
        CHECK(aperture_hdr::FuseWithOptions(
                      frames, 3, kWidth, kHeight, parallel.data(),
                      nullptr, nullptr, options) == aperture_hdr::FUSE_OK);
        CHECK(parallel == serial);
    }
}

void SerialAndParallelOffsetsAreIdentical() {
    constexpr int kWidth = 512;
    constexpr int kHeight = 384;
    const std::vector<int32_t> reference =
            TexturedReference(kWidth, kHeight);
    const std::vector<int32_t> frame0 =
            ShiftedFrame(reference, kWidth, kHeight, 2, 1);
    const std::vector<int32_t> frame2 =
            ShiftedFrame(reference, kWidth, kHeight, -1, 2);
    const int32_t* frames[] = {frame0.data(), reference.data(), frame2.data()};
    aperture_hdr::Offset serial[3] = {};
    aperture_hdr::ExecutionOptions serialOptions;
    serialOptions.workerLimit = 1;
    CHECK(aperture_hdr::EstimateOffsetsWithOptions(
                  frames, 3, kWidth, kHeight, serial,
                  serialOptions) == aperture_hdr::FUSE_OK);
    for (int32_t limit : {2, 0}) {
        aperture_hdr::ExecutionOptions options;
        options.workerLimit = limit;
        aperture_hdr::Offset parallel[3] = {};
        CHECK(aperture_hdr::EstimateOffsetsWithOptions(
                      frames, 3, kWidth, kHeight, parallel, options) ==
              aperture_hdr::FUSE_OK);
        CHECK(SameOffsets(serial, parallel, 3));
    }
}

void ParallelGoldenHashIsStable() {
    constexpr int kWidth = 64;
    constexpr int kHeight = 48;
    const std::vector<int32_t> frame0 =
            GoldenFrame(kWidth, kHeight, 2, 1, 3, 5);
    const std::vector<int32_t> frame1 =
            GoldenFrame(kWidth, kHeight, 0, 0, 1, 1);
    const std::vector<int32_t> frame2 =
            GoldenFrame(kWidth, kHeight, 0, 0, 5, 4);
    const int32_t* frames[] = {frame0.data(), frame1.data(), frame2.data()};
    for (int32_t run = 0; run < 3; ++run) {
        std::vector<int32_t> out(static_cast<size_t>(kWidth) * kHeight);
        aperture_hdr::ExecutionOptions options;
        options.workerLimit = 0;
        CHECK(aperture_hdr::FuseWithOptions(
                      frames, 3, kWidth, kHeight, out.data(),
                      nullptr, nullptr, options) == aperture_hdr::FUSE_OK);
        CHECK(Fnv1a64(out) == kExpectedGoldenFuseHash);
    }
}

void ParallelRefinementPreservesTieOrder() {
    constexpr int kWidth = 1024;
    constexpr int kHeight = 768;
    std::vector<int32_t> reference(static_cast<size_t>(kWidth) * kHeight);
    for (int y = 0; y < kHeight; ++y) {
        for (int x = 0; x < kWidth; ++x) {
            const int horizontal = (y % 4 == 2) ? (x % 8) * 31 : 0;
            const int value = (horizontal + (y % 32) * 13) & 0xFF;
            reference[static_cast<size_t>(y) * kWidth + x] =
                    static_cast<int32_t>(
                            0xFF000000u |
                            (static_cast<uint32_t>(value) << 16) |
                            (static_cast<uint32_t>(value) << 8) |
                            static_cast<uint32_t>(value));
        }
    }
    std::vector<int32_t> shifted(static_cast<size_t>(kWidth) * kHeight);
    for (int y = 0; y < kHeight; ++y) {
        for (int x = 0; x < kWidth; ++x) {
            shifted[static_cast<size_t>(y) * kWidth + x] =
                    reference[static_cast<size_t>(y) * kWidth +
                              ((x + 4) % kWidth)];
        }
    }
    const int32_t* frames[] = {shifted.data(), reference.data()};
    aperture_hdr::Offset serial[2] = {};
    aperture_hdr::ExecutionOptions serialOptions;
    serialOptions.workerLimit = 1;
    CHECK(aperture_hdr::EstimateOffsetsWithOptions(
                  frames, 2, kWidth, kHeight, serial,
                  serialOptions) == aperture_hdr::FUSE_OK);
    CHECK(serial[0].x == -4 && serial[0].y == 0);
    aperture_hdr::ExecutionOptions parallelOptions;
    parallelOptions.workerLimit = 0;
    PhaseContext phase;
    phase.caller = pthread_self();
    parallelOptions.onPhase = &RecordPhase;
    parallelOptions.phaseContext = &phase;
    aperture_hdr::Offset parallel[2] = {};
    CHECK(aperture_hdr::EstimateOffsetsWithOptions(
                  frames, 2, kWidth, kHeight, parallel,
                  parallelOptions) == aperture_hdr::FUSE_OK);
    CHECK(phase.observedPhase == aperture_hdr::FUSE_PHASE_REFINEMENT_DISPATCH);
    CHECK(SameOffsets(serial, parallel, 2));
}

void ParallelOddAndNarrowDimensions() {
    const int32_t widths[] = {1, 2, 3, 17, 31};
    const int32_t heights[] = {1, 2, 5, 13, 19};
    for (size_t i = 0; i < sizeof(widths) / sizeof(widths[0]); ++i) {
        const int32_t width = widths[i];
        const int32_t height = heights[i];
        const std::vector<int32_t> reference =
                TexturedReference(width, height);
        const std::vector<int32_t> shifted =
                ShiftedFrame(reference, width, height, 0, 0);
        const int32_t* frames[] = {shifted.data(), reference.data()};
        std::vector<int32_t> serial(static_cast<size_t>(width) * height);
        aperture_hdr::ExecutionOptions serialOptions;
        serialOptions.workerLimit = 1;
        CHECK(aperture_hdr::FuseWithOptions(
                      frames, 2, width, height, serial.data(),
                      nullptr, nullptr, serialOptions) ==
              aperture_hdr::FUSE_OK);
        aperture_hdr::ExecutionOptions options;
        options.workerLimit = 0;
        std::vector<int32_t> parallel(static_cast<size_t>(width) * height);
        CHECK(aperture_hdr::FuseWithOptions(
                      frames, 2, width, height, parallel.data(),
                      nullptr, nullptr, options) == aperture_hdr::FUSE_OK);
        CHECK(parallel == serial);
    }
}

void ParallelTwoAndThreeFrameBrackets() {
    constexpr int kWidth = 64;
    constexpr int kHeight = 48;
    const std::vector<int32_t> frame0 =
            GoldenFrame(kWidth, kHeight, 2, 1, 3, 5);
    const std::vector<int32_t> frame1 =
            GoldenFrame(kWidth, kHeight, 0, 0, 1, 1);
    const std::vector<int32_t> frame2 =
            GoldenFrame(kWidth, kHeight, 0, 0, 5, 4);
    for (int count = 2; count <= 3; ++count) {
        const int32_t* frames[] = {frame0.data(), frame1.data(), frame2.data()};
        std::vector<int32_t> serial(static_cast<size_t>(kWidth) * kHeight);
        aperture_hdr::ExecutionOptions serialOptions;
        serialOptions.workerLimit = 1;
        CHECK(aperture_hdr::FuseWithOptions(
                      frames, count, kWidth, kHeight, serial.data(),
                      nullptr, nullptr, serialOptions) ==
              aperture_hdr::FUSE_OK);
        aperture_hdr::ExecutionOptions options;
        options.workerLimit = 0;
        std::vector<int32_t> parallel(static_cast<size_t>(kWidth) * kHeight);
        CHECK(aperture_hdr::FuseWithOptions(
                      frames, count, kWidth, kHeight, parallel.data(),
                      nullptr, nullptr, options) == aperture_hdr::FUSE_OK);
        CHECK(parallel == serial);
    }
}

void WorkerLimitRespectsAffinity() {
    const int32_t capacity = aperture_hdr::AvailableProcessors();
    CHECK(capacity >= 1);
    aperture_hdr::FusionWorkers one(1);
    CHECK(one.Count() == 1);
    aperture_hdr::FusionWorkers many(capacity + 5);
    CHECK(many.Count() >= 1 && many.Count() <= capacity);
    CHECK(aperture_hdr::ResolveWorkerCount(capacity + 5, 1000) <= capacity);
}

void SingleWorkerCreatesNoThreads() {
    aperture_hdr::FusionWorkers workers(1);
    CHECK(workers.Count() == 1);
    int32_t calls = 0;
    workers.Run(5, [](void* raw, int32_t) {
        ++*static_cast<int32_t*>(raw);
    }, &calls);
    CHECK(calls == 5);
}

void PartialWorkerCreationFallsBack() {
    constexpr int kWidth = 64;
    constexpr int kHeight = 48;
    const std::vector<int32_t> frame0 =
            GoldenFrame(kWidth, kHeight, 2, 1, 3, 5);
    const std::vector<int32_t> frame1 =
            GoldenFrame(kWidth, kHeight, 0, 0, 1, 1);
    const std::vector<int32_t> frame2 =
            GoldenFrame(kWidth, kHeight, 0, 0, 5, 4);
    const int32_t* frames[] = {frame0.data(), frame1.data(), frame2.data()};
    std::vector<int32_t> serial(static_cast<size_t>(kWidth) * kHeight);
    aperture_hdr::ExecutionOptions serialOptions;
    serialOptions.workerLimit = 1;
    CHECK(aperture_hdr::FuseWithOptions(
                  frames, 3, kWidth, kHeight, serial.data(),
                  nullptr, nullptr, serialOptions) ==
          aperture_hdr::FUSE_OK);
    aperture_hdr::FusionWorkers partialWorkers(3, 1);
    CHECK(partialWorkers.Count() ==
          (aperture_hdr::AvailableProcessors() >= 2 ? 2 : 1));
    aperture_hdr::FusionWorkers zeroWorkers(3, 0);
    CHECK(zeroWorkers.Count() == 1);
    aperture_hdr::ExecutionOptions zeroOptions;
    zeroOptions.workerLimit = 3;
    zeroOptions.failWorkerCreationAfter = 0;
    std::vector<int32_t> zero(static_cast<size_t>(kWidth) * kHeight);
    CHECK(aperture_hdr::FuseWithOptions(
                  frames, 3, kWidth, kHeight, zero.data(),
                  nullptr, nullptr, zeroOptions) == aperture_hdr::FUSE_OK);
    CHECK(zero == serial);
    aperture_hdr::ExecutionOptions options;
    options.workerLimit = 3;
    options.failWorkerCreationAfter = 1;
    std::vector<int32_t> partial(static_cast<size_t>(kWidth) * kHeight);
    CHECK(aperture_hdr::FuseWithOptions(
                  frames, 3, kWidth, kHeight, partial.data(),
                  nullptr, nullptr, options) == aperture_hdr::FUSE_OK);
    CHECK(partial == serial);
}

void CancellationDuringSearch() {
    constexpr int kWidth = 512;
    constexpr int kHeight = 384;
    const std::vector<int32_t> reference =
            TexturedReference(kWidth, kHeight);
    const std::vector<int32_t> shifted =
            ShiftedFrame(reference, kWidth, kHeight, 2, 1);
    const int32_t* frames[] = {shifted.data(), reference.data()};
    std::vector<int32_t> out(static_cast<size_t>(kWidth) * kHeight);
    PhaseContext context;
    context.caller = pthread_self();
    context.cancelPhase = aperture_hdr::FUSE_PHASE_SEARCH_DISPATCH;
    aperture_hdr::ExecutionOptions options;
    options.onPhase = &RecordPhase;
    options.phaseContext = &context;
    const auto status = aperture_hdr::FuseWithOptions(
            frames, 2, kWidth, kHeight, out.data(),
            &PhaseCancel, &context, options);
    CHECK(status == aperture_hdr::FUSE_CANCELLED);
    CHECK(context.observedPhase == aperture_hdr::FUSE_PHASE_SEARCH_DISPATCH);
    CHECK(!context.offCaller);
}

void CancellationDuringRefinement() {
    constexpr int kWidth = 1024;
    constexpr int kHeight = 768;
    const std::vector<int32_t> reference =
            TexturedReference(kWidth, kHeight);
    const std::vector<int32_t> shifted =
            ShiftedFrame(reference, kWidth, kHeight, 2, 1);
    const int32_t* frames[] = {shifted.data(), reference.data()};
    std::vector<int32_t> out(static_cast<size_t>(kWidth) * kHeight);
    PhaseContext context;
    context.caller = pthread_self();
    context.cancelPhase = aperture_hdr::FUSE_PHASE_REFINEMENT_DISPATCH;
    aperture_hdr::ExecutionOptions options;
    options.onPhase = &RecordPhase;
    options.phaseContext = &context;
    const auto status = aperture_hdr::FuseWithOptions(
            frames, 2, kWidth, kHeight, out.data(),
            &PhaseCancel, &context, options);
    CHECK(status == aperture_hdr::FUSE_CANCELLED);
    CHECK(context.observedPhase == aperture_hdr::FUSE_PHASE_REFINEMENT_DISPATCH);
    CHECK(!context.offCaller);
}

void CancellationDuringRowFusion() {
    constexpr int kWidth = 64;
    constexpr int kHeight = 512;
    const std::vector<int32_t> reference =
            TexturedReference(kWidth, kHeight);
    const std::vector<int32_t> shifted =
            ShiftedFrame(reference, kWidth, kHeight, 1, 1);
    const int32_t* frames[] = {shifted.data(), reference.data()};
    constexpr int32_t kSentinel = 0x12345678;
    std::vector<int32_t> out(static_cast<size_t>(kWidth) * kHeight, kSentinel);
    PhaseContext context;
    context.caller = pthread_self();
    context.cancelPhase = aperture_hdr::FUSE_PHASE_FUSION_ROWS;
    aperture_hdr::ExecutionOptions options;
    options.onPhase = &RecordPhase;
    options.phaseContext = &context;
    const auto status = aperture_hdr::FuseWithOptions(
            frames, 2, kWidth, kHeight, out.data(),
            &PhaseCancel, &context, options);
    CHECK(status == aperture_hdr::FUSE_CANCELLED);
    CHECK(context.observedPhase == aperture_hdr::FUSE_PHASE_FUSION_ROWS);
    CHECK(context.cancelPhaseCalls >= 2);
    CHECK(out[0] != kSentinel);
    CHECK(out[out.size() - 1] == kSentinel);
    CHECK(!context.offCaller);
}

void CancellationCallbackStaysOnCaller() {
    constexpr int kWidth = 64;
    constexpr int kHeight = 48;
    const std::vector<int32_t> reference =
            TexturedReference(kWidth, kHeight);
    const std::vector<int32_t> shifted =
            ShiftedFrame(reference, kWidth, kHeight, 1, 1);
    const int32_t* frames[] = {shifted.data(), reference.data()};
    std::vector<int32_t> out(static_cast<size_t>(kWidth) * kHeight);
    ThreadCancelContext context;
    context.caller = pthread_self();
    aperture_hdr::ExecutionOptions options;
    options.workerLimit = 0;
    const auto status = aperture_hdr::FuseWithOptions(
            frames, 2, kWidth, kHeight, out.data(),
            &ThreadCancel, &context, options);
    CHECK(status == aperture_hdr::FUSE_OK);
    CHECK(!context.sawOffCaller);
}

void ConcurrentFuseCallsAreIndependent() {
    constexpr int kWidth = 64;
    constexpr int kHeight = 48;
    const std::vector<int32_t> frame0 =
            GoldenFrame(kWidth, kHeight, 2, 1, 3, 5);
    const std::vector<int32_t> frame1 =
            GoldenFrame(kWidth, kHeight, 0, 0, 1, 1);
    const std::vector<int32_t> frame2 =
            GoldenFrame(kWidth, kHeight, 0, 0, 5, 4);
    const std::vector<int32_t> other0 =
            GoldenFrame(kWidth, kHeight, -2, 0, 4, 5);
    const std::vector<int32_t> other1 =
            GoldenFrame(kWidth, kHeight, 1, 1, 1, 1);
    const std::vector<int32_t> other2 =
            GoldenFrame(kWidth, kHeight, 0, -1, 3, 4);
    const int32_t* framesA[] = {frame0.data(), frame1.data(), frame2.data()};
    const int32_t* framesB[] = {other0.data(), other1.data(), other2.data()};
    aperture_hdr::ExecutionOptions serialOptions;
    serialOptions.workerLimit = 1;
    std::vector<int32_t> expectedA(static_cast<size_t>(kWidth) * kHeight);
    std::vector<int32_t> expectedB(static_cast<size_t>(kWidth) * kHeight);
    CHECK(aperture_hdr::FuseWithOptions(
                  framesA, 3, kWidth, kHeight, expectedA.data(),
                  nullptr, nullptr, serialOptions) == aperture_hdr::FUSE_OK);
    CHECK(aperture_hdr::FuseWithOptions(
                  framesB, 3, kWidth, kHeight, expectedB.data(),
                  nullptr, nullptr, serialOptions) == aperture_hdr::FUSE_OK);
    const uint64_t expectedHashA = Fnv1a64(expectedA);
    const uint64_t expectedHashB = Fnv1a64(expectedB);
    CHECK(expectedHashA != expectedHashB);
    std::vector<int32_t> out0(static_cast<size_t>(kWidth) * kHeight);
    std::vector<int32_t> out1(static_cast<size_t>(kWidth) * kHeight);
    aperture_hdr::FuseStatus status0 = aperture_hdr::FUSE_OK;
    aperture_hdr::FuseStatus status1 = aperture_hdr::FUSE_OK;
    std::thread first([&] {
        aperture_hdr::ExecutionOptions options;
        options.workerLimit = 2;
        status0 = aperture_hdr::FuseWithOptions(
                framesA, 3, kWidth, kHeight, out0.data(),
                nullptr, nullptr, options);
    });
    std::thread second([&] {
        aperture_hdr::ExecutionOptions options;
        options.workerLimit = 2;
        status1 = aperture_hdr::FuseWithOptions(
                framesB, 3, kWidth, kHeight, out1.data(),
                nullptr, nullptr, options);
    });
    first.join();
    second.join();
    CHECK(status0 == aperture_hdr::FUSE_OK);
    CHECK(status1 == aperture_hdr::FUSE_OK);
    CHECK(Fnv1a64(out0) == expectedHashA);
    CHECK(Fnv1a64(out1) == expectedHashB);
}

void WorkerRunCoversEachTaskOnce() {
    aperture_hdr::FusionWorkers workers(3);
    const pthread_t caller = pthread_self();
    for (int32_t round = 0; round < 4; ++round) {
        const int32_t count = 17 + round * 3;
        std::vector<int32_t> counts(static_cast<size_t>(count), 0);
        std::vector<pthread_t> threads(static_cast<size_t>(count));
        struct RunContext {
            std::vector<int32_t>* counts;
            std::vector<pthread_t>* threads;
        } context{&counts, &threads};
        workers.Run(count, [](void* raw, int32_t index) {
            auto* run = static_cast<RunContext*>(raw);
            ++(*run->counts)[static_cast<size_t>(index)];
            (*run->threads)[static_cast<size_t>(index)] = pthread_self();
        }, &context);
        for (int32_t value : counts) {
            CHECK(value == 1);
        }
        std::vector<pthread_t> distinct;
        for (pthread_t thread : threads) {
            bool found = false;
            for (pthread_t seen : distinct) {
                if (pthread_equal(thread, seen) != 0) {
                    found = true;
                    break;
                }
            }
            if (!found) {
                distinct.push_back(thread);
            }
        }
        CHECK(static_cast<int32_t>(distinct.size()) == workers.Count());
        CHECK(workers.BackgroundParticipants() == workers.Count() - 1);
        CHECK(workers.Count() >= 1);
        (void)caller;
    }
}

void InvalidWorkerLimitRejected() {
    const int32_t frame[] = {static_cast<int32_t>(0xFF000000u)};
    const int32_t* frames[] = {frame, frame};
    int32_t out[1] = {0};
    aperture_hdr::Offset offsets[2] = {};
    aperture_hdr::ExecutionOptions options;
    options.workerLimit = -1;
    CHECK(aperture_hdr::FuseWithOptions(
                  frames, 2, 1, 1, out, nullptr, nullptr, options) ==
          aperture_hdr::FUSE_INVALID_ARGUMENT);
    CHECK(aperture_hdr::EstimateOffsetsWithOptions(
                  frames, 2, 1, 1, offsets, options) ==
          aperture_hdr::FUSE_INVALID_ARGUMENT);
}

void OversizedGridArithmeticRejected() {
    const int32_t frame[] = {static_cast<int32_t>(0xFF000000u)};
    const int32_t* frames[] = {frame, frame};
    int32_t out[1] = {0};
    aperture_hdr::Offset offsets[2] = {};
    CHECK(aperture_hdr::FuseWithOptions(
                  frames, 2, 65536, 65536, out, nullptr, nullptr,
                  aperture_hdr::ExecutionOptions{}) ==
          aperture_hdr::FUSE_INVALID_ARGUMENT);
    CHECK(aperture_hdr::EstimateOffsetsWithOptions(
                  frames, 2, 65536, 65536, offsets,
                  aperture_hdr::ExecutionOptions{}) ==
          aperture_hdr::FUSE_INVALID_ARGUMENT);
}

double MonotonicSeconds() {
    struct timespec now;
    clock_gettime(CLOCK_MONOTONIC, &now);
    return static_cast<double>(now.tv_sec) +
           static_cast<double>(now.tv_nsec) / 1e9;
}

double Median(std::vector<double> values) {
    std::sort(values.begin(), values.end());
    return values[values.size() / 2];
}

double Range(const std::vector<double>& values) {
    if (values.empty()) {
        return 0.0;
    }
    const auto bounds = std::minmax_element(values.begin(), values.end());
    return *bounds.second - *bounds.first;
}

void ReportProgress(const char* label) {
    const char* path = getenv("APERTURE_HDR_PROGRESS_FILE");
    if (path == nullptr || *path == '\0') {
        return;
    }
    FILE* file = fopen(path, "a");
    if (file == nullptr) {
        return;
    }
    fprintf(file, "%s\n", label);
    fclose(file);
}

void Benchmark() {
    struct Fixture {
        int32_t width;
        int32_t height;
    };
    const Fixture fixtures[] = {{2304, 1728}, {1728, 2304}};
    const int32_t limits[] = {1, 2, 0};
    for (const Fixture& fixture : fixtures) {
        const int32_t width = fixture.width;
        const int32_t height = fixture.height;
        const std::vector<int32_t> frame0 =
                GoldenFrame(width, height, 2, 1, 3, 5);
        const std::vector<int32_t> frame1 =
                GoldenFrame(width, height, 0, 0, 1, 1);
        const std::vector<int32_t> frame2 =
                GoldenFrame(width, height, 0, 0, 5, 4);
        const int32_t* frames[] = {
                frame0.data(), frame1.data(), frame2.data(),
        };
        aperture_hdr::ExecutionOptions serialOptions;
        serialOptions.workerLimit = 1;
        std::vector<int32_t> expected(static_cast<size_t>(width) * height);
        if (aperture_hdr::FuseWithOptions(
                    frames, 3, width, height, expected.data(),
                    nullptr, nullptr, serialOptions) != aperture_hdr::FUSE_OK) {
            ++gFailures;
            return;
        }
        const uint64_t expectedHash = Fnv1a64(expected);
        std::vector<double> totalMetrics[3];
        std::vector<double> alignmentMetrics[3];
        std::vector<double> fusionMetrics[3];
        for (int index = 0; index < 3; ++index) {
            aperture_hdr::ExecutionOptions options;
            options.workerLimit = limits[index];
            std::vector<int32_t> out(static_cast<size_t>(width) * height);
            if (aperture_hdr::FuseWithOptions(
                        frames, 3, width, height, out.data(),
                        nullptr, nullptr, options) != aperture_hdr::FUSE_OK) {
                ++gFailures;
                return;
            }
        }
        const int capacity = aperture_hdr::AvailableProcessors();
        for (int round = 0; round < 5; ++round) {
            const int order[3] = {
                    round % 2 == 0 ? 0 : 2,
                    1,
                    round % 2 == 0 ? 2 : 0,
            };
            for (int position = 0; position < 3; ++position) {
                const int index = order[position];
                aperture_hdr::ExecutionOptions options;
                options.workerLimit = limits[index];
                aperture_hdr::ExecutionStats stats;
                options.stats = &stats;
                std::vector<int32_t> out(static_cast<size_t>(width) * height);
                const double start = MonotonicSeconds();
                const auto status = aperture_hdr::FuseWithOptions(
                        frames, 3, width, height, out.data(),
                        nullptr, nullptr, options);
                const double total = (MonotonicSeconds() - start) * 1e3;
                if (status != aperture_hdr::FUSE_OK ||
                    Fnv1a64(out) != expectedHash ||
                    stats.participants < 1 ||
                    stats.participants > capacity ||
                    stats.backgroundParticipants < 0 ||
                    (limits[index] == 1 &&
                     (stats.participants != 1 ||
                      stats.backgroundParticipants != 0)) ||
                    (limits[index] != 1 && capacity > 1 &&
                     stats.backgroundParticipants < 1) ||
                    stats.backgroundParticipants > stats.participants - 1) {
                    ++gFailures;
                    fprintf(stderr, "benchmark validation failed\n");
                    return;
                }
                const double alignmentMs =
                        static_cast<double>(stats.alignmentNs) / 1e6;
                const double fusionMs =
                        static_cast<double>(stats.fusionNs) / 1e6;
                totalMetrics[index].push_back(total);
                alignmentMetrics[index].push_back(alignmentMs);
                fusionMetrics[index].push_back(fusionMs);
                printf("benchmark-detail width=%d height=%d limit=%d "
                       "round=%d participants=%d background=%d "
                       "total_ms=%.3f alignment_ms=%.3f fusion_ms=%.3f\n",
                       width, height, limits[index], round,
                       stats.participants, stats.backgroundParticipants,
                       total, alignmentMs, fusionMs);
                ReportProgress("benchmark-detail");
                fflush(stdout);
            }
        }
        for (int index = 0; index < 3; ++index) {
            printf("benchmark width=%d height=%d frames=3 cpus=%d "
                   "limit=%d median_total_ms=%.3f range_total_ms=%.3f "
                   "median_alignment_ms=%.3f median_fusion_ms=%.3f "
                   "hash=%016llx\n",
                   width, height, capacity, limits[index],
                   Median(totalMetrics[index]), Range(totalMetrics[index]),
                   Median(alignmentMetrics[index]),
                   Median(fusionMetrics[index]),
                   static_cast<unsigned long long>(expectedHash));
        }
    }
}

}

int main(int argc, char** argv) {
    setvbuf(stdout, nullptr, _IONBF, 0);
    if (argc > 1 && strcmp(argv[1], "--benchmark") == 0) {
        Benchmark();
        return gFailures == 0 ? 0 : 1;
    }
    struct TestCase {
        const char* name;
        void (*fn)();
    };
    const TestCase tests[] = {
        {"returnsSingleFrameCopy", ReturnsSingleFrameCopy},
        {"preservesDimensionsAndFusesBrightAndDarkFrames",
         PreservesDimensionsAndFusesBrightAndDarkFrames},
        {"uniformFramesPreferZeroTranslation",
         UniformFramesPreferZeroTranslation},
        {"zeroMotionInputsStayStill", ZeroMotionInputsStayStill},
        {"texturedTranslationIsRecoveredDespiteExposureDifference",
         TexturedTranslationIsRecoveredDespiteExposureDifference},
        {"refinementRecoversTranslationAtRefinementScale",
         RefinementRecoversTranslationAtRefinementScale},
        {"refinementRecoversCoarseDisplacementBeyondSearchMargin",
         RefinementRecoversCoarseDisplacementBeyondSearchMargin},
        {"fullSizeZeroMotionStaysStill", FullSizeZeroMotionStaysStill},
        {"repeatingTextureShiftedByFullPeriodPrefersZero",
         RepeatingTextureShiftedByFullPeriodPrefersZero},
        {"cancellationIsReportedDuringFusion",
         CancellationIsReportedDuringFusion},
        {"goldenFuseHash64x48", GoldenFuseHash64x48},
        {"fourFramesFuse", FourFramesFuse},
        {"oddDimensionsFuse", OddDimensionsFuse},
        {"invalidArgumentsRejected", InvalidArgumentsRejected},
        {"explicitReferenceSelectsRequestedFrame",
         ExplicitReferenceSelectsRequestedFrame},
        {"invalidExposureMetadataIsRejected",
         InvalidExposureMetadataIsRejected},
        {"twoFrameBrightCompanionKeepsBaseReference",
         TwoFrameBrightCompanionKeepsBaseReference},
        {"twoFrameDarkCompanionKeepsBaseReference",
         TwoFrameDarkCompanionKeepsBaseReference},
        {"midtonesRemainAtReference", MidtonesRemainAtReference},
        {"overexposedMidtonesPreserveBase",
         OverexposedMidtonesPreserveBase},
        {"brightCompanionCannotLiftHighlights",
         BrightCompanionCannotLiftHighlights},
        {"shadowRecoveryIsBounded", ShadowRecoveryIsBounded},
        {"highlightRecoveryIsBounded", HighlightRecoveryIsBounded},
        {"clippedCompanionContributesNothing",
         ClippedCompanionContributesNothing},
        {"allClippedPreservesReference", AllClippedPreservesReference},
        {"singleChannelClippingIsProtected",
         SingleChannelClippingIsProtected},
        {"movingPatchFallsBackToReference",
         MovingPatchFallsBackToReference},
        {"staticExposureDifferenceIsNotMotion",
         StaticExposureDifferenceIsNotMotion},
        {"shiftedBordersUseReference", ShiftedBordersUseReference},
        {"parallelToneRecoveryMatchesSerial",
         ParallelToneRecoveryMatchesSerial},
        {"cancellationCallbackInvokedAndNotCancelled",
         CancellationCallbackInvokedAndNotCancelled},
        {"serialAndParallelFusionAreIdentical",
         SerialAndParallelFusionAreIdentical},
        {"serialAndParallelOffsetsAreIdentical",
         SerialAndParallelOffsetsAreIdentical},
        {"parallelGoldenHashIsStable", ParallelGoldenHashIsStable},
        {"parallelRefinementPreservesTieOrder",
         ParallelRefinementPreservesTieOrder},
        {"parallelOddAndNarrowDimensions", ParallelOddAndNarrowDimensions},
        {"parallelTwoAndThreeFrameBrackets", ParallelTwoAndThreeFrameBrackets},
        {"workerLimitRespectsAffinity", WorkerLimitRespectsAffinity},
        {"singleWorkerCreatesNoThreads", SingleWorkerCreatesNoThreads},
        {"partialWorkerCreationFallsBack", PartialWorkerCreationFallsBack},
        {"cancellationDuringSearch", CancellationDuringSearch},
        {"cancellationDuringRefinement", CancellationDuringRefinement},
        {"cancellationDuringRowFusion", CancellationDuringRowFusion},
        {"cancellationCallbackStaysOnCaller",
         CancellationCallbackStaysOnCaller},
        {"concurrentFuseCallsAreIndependent",
         ConcurrentFuseCallsAreIndependent},
        {"workerRunCoversEachTaskOnce", WorkerRunCoversEachTaskOnce},
        {"invalidWorkerLimitRejected", InvalidWorkerLimitRejected},
        {"oversizedGridArithmeticRejected", OversizedGridArithmeticRejected},
    };
    for (const TestCase& test : tests) {
        const int before = gFailures;
        test.fn();
        if (gFailures == before) {
            printf("PASS %s\n", test.name);
        } else {
            printf("FAIL %s\n", test.name);
        }
        ReportProgress(test.name);
    }
    if (gFailures != 0) {
        fprintf(stderr, "%d check(s) failed\n", gFailures);
        return 1;
    }
    printf("all %zu tests passed\n", sizeof(tests) / sizeof(tests[0]));
    return 0;
}
