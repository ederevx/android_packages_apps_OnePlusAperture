/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

#include "hdr_fusion_core.h"

#include <stdint.h>
#include <stdio.h>

#include <vector>

namespace {

int gFailures = 0;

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
                    (sx < width && sy < height)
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
    if (hash != 0x66bf25256791f873ULL) {
        fprintf(stderr, "golden hash got 0x%016llx expected 0x66bf25256791f873\n",
                static_cast<unsigned long long>(hash));
    }
    CHECK(hash == 0x66bf25256791f873ULL);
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

}

int main() {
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
        {"cancellationCallbackInvokedAndNotCancelled",
         CancellationCallbackInvokedAndNotCancelled},
    };
    for (const TestCase& test : tests) {
        const int before = gFailures;
        test.fn();
        if (gFailures == before) {
            printf("PASS %s\n", test.name);
        } else {
            printf("FAIL %s\n", test.name);
        }
    }
    if (gFailures != 0) {
        fprintf(stderr, "%d check(s) failed\n", gFailures);
        return 1;
    }
    printf("all %zu tests passed\n", sizeof(tests) / sizeof(tests[0]));
    return 0;
}
