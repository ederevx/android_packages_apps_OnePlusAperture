/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

#include "hdr_fusion_core.h"

#include <math.h>
#include <stdlib.h>
#include <string.h>

namespace aperture_hdr {
namespace {

constexpr double kMinImprovementRatio = 0.85;

inline int32_t IMin(int32_t a, int32_t b) { return a < b ? a : b; }
inline int32_t IMax(int32_t a, int32_t b) { return a > b ? a : b; }
inline double DMin(double a, double b) { return a < b ? a : b; }
inline double DMax(double a, double b) { return a > b ? a : b; }
inline int32_t Abs(int32_t value) { return value < 0 ? -value : value; }
inline int32_t ClampByte(int32_t value) { return IMin(255, IMax(0, value)); }
inline int32_t RoundToInt(double value) {
    return static_cast<int32_t>(floor(value + 0.5));
}
inline bool IsCancelled(CancelCallback callback, void* context) {
    return callback != nullptr && callback(context);
}

void LumaGrid(const int32_t* frame, int32_t width, int32_t height,
              int32_t gridWidth, int32_t gridHeight,
              int32_t scaleX, int32_t scaleY, float* grid) {
    for (int32_t gy = 0; gy < gridHeight; ++gy) {
        int32_t y = gy * scaleY;
        if (y > height - 1) {
            y = height - 1;
        }
        for (int32_t gx = 0; gx < gridWidth; ++gx) {
            int32_t x = gx * scaleX;
            if (x > width - 1) {
                x = width - 1;
            }
            const uint32_t pixel = static_cast<uint32_t>(frame[y * width + x]);
            const float r = static_cast<float>((pixel >> 16) & 0xFFu);
            const float g = static_cast<float>((pixel >> 8) & 0xFFu);
            const float b = static_cast<float>(pixel & 0xFFu);
            grid[gy * gridWidth + gx] = 0.2126f * r + 0.7152f * g + 0.0722f * b;
        }
    }
}

void NormalizedLumaGrid(float* grid, int32_t count) {
    double sum = 0.0;
    for (int32_t i = 0; i < count; ++i) {
        sum += static_cast<double>(grid[i]);
    }
    const double mean = sum / static_cast<double>(count);
    double variance = 0.0;
    for (int32_t i = 0; i < count; ++i) {
        const double delta = static_cast<double>(grid[i]) - mean;
        variance += delta * delta;
    }
    const double standardDeviation =
            sqrt(variance / static_cast<double>(count));
    if (standardDeviation < 1e-6) {
        for (int32_t i = 0; i < count; ++i) {
            grid[i] = 0.0f;
        }
        return;
    }
    for (int32_t i = 0; i < count; ++i) {
        grid[i] = static_cast<float>(
                (static_cast<double>(grid[i]) - mean) / standardDeviation);
    }
}

double GridScore(const float* reference, const float* frame,
                 int32_t width, int32_t height,
                 int32_t dx, int32_t dy,
                 int32_t marginX, int32_t marginY) {
    const int32_t startY = IMax(0, marginY);
    const int32_t endY = height - marginY;
    const int32_t startX = IMax(0, marginX);
    const int32_t endX = width - marginX;
    if (startY >= endY || startX >= endX) {
        return INFINITY;
    }
    if (startX + dx < 0 || endX - 1 + dx >= width ||
        startY + dy < 0 || endY - 1 + dy >= height) {
        return INFINITY;
    }
    double score = 0.0;
    int64_t count = 0;
    for (int32_t y = startY; y < endY; y += 2) {
        const int32_t row = y * width;
        const int32_t shifted = (y + dy) * width;
        for (int32_t x = startX; x < endX; x += 2) {
            const float diff = reference[row + x] - frame[shifted + x + dx];
            score += static_cast<double>(diff * diff);
            ++count;
        }
    }
    if (count > 0) {
        return score / static_cast<double>(count);
    }
    return INFINITY;
}

FuseStatus SearchOffset(const float* reference, const float* frame,
                        int32_t width, int32_t height, Offset* result,
                        CancelCallback cancel, void* cancelContext) {
    result->x = 0;
    result->y = 0;
    const int32_t startY = IMax(0, kMaxSearchRadius);
    const int32_t endY = height - kMaxSearchRadius;
    const int32_t startX = IMax(0, kMaxSearchRadius);
    const int32_t endX = width - kMaxSearchRadius;
    if (startY >= endY || startX >= endX) {
        return FUSE_OK;
    }
    const double zeroScore = GridScore(reference, frame, width, height, 0, 0,
                                       kMaxSearchRadius, kMaxSearchRadius);
    if (zeroScore <= 1e-6) {
        return FUSE_OK;
    }
    int32_t bestX = 0;
    int32_t bestY = 0;
    double bestScore = zeroScore;
    for (int32_t dy = -kMaxSearchRadius; dy <= kMaxSearchRadius; ++dy) {
        if (IsCancelled(cancel, cancelContext)) {
            return FUSE_CANCELLED;
        }
        for (int32_t dx = -kMaxSearchRadius; dx <= kMaxSearchRadius; ++dx) {
            const double score = GridScore(reference, frame, width, height,
                                           dx, dy,
                                           kMaxSearchRadius, kMaxSearchRadius);
            if (score + 1e-6 < bestScore) {
                bestScore = score;
                bestX = dx;
                bestY = dy;
            }
        }
    }
    if (bestScore < zeroScore * kMinImprovementRatio) {
        result->x = bestX;
        result->y = bestY;
    }
    return FUSE_OK;
}

FuseStatus RefineOffset(const int32_t* reference, const int32_t* frame,
                        int32_t width, int32_t height,
                        Offset initial, int32_t initialScaleX,
                        int32_t initialScaleY, Offset* result,
                        CancelCallback cancel, void* cancelContext) {
    Offset current = initial;
    int32_t currentScaleX = initialScaleX;
    int32_t currentScaleY = initialScaleY;

    if (width > kAlignmentGridWidth) {
        const int32_t targetWidth = IMin(width, kRefineGridWidth);
        const int32_t gridWidth = IMin(width, targetWidth);
        const int32_t gridHeight = IMax(1, height * gridWidth / width);
        const int32_t scaleX = IMax(1, width / gridWidth);
        const int32_t scaleY = IMax(1, height / gridHeight);
        const int32_t gridPixels = gridWidth * gridHeight;
        float* referenceGrid = static_cast<float*>(
                malloc(static_cast<size_t>(gridPixels) * sizeof(float)));
        if (referenceGrid == nullptr) {
            return FUSE_OUT_OF_MEMORY;
        }
        float* frameGrid = static_cast<float*>(
                malloc(static_cast<size_t>(gridPixels) * sizeof(float)));
        if (frameGrid == nullptr) {
            free(referenceGrid);
            return FUSE_OUT_OF_MEMORY;
        }
        LumaGrid(reference, width, height, gridWidth, gridHeight,
                 scaleX, scaleY, referenceGrid);
        NormalizedLumaGrid(referenceGrid, gridPixels);
        LumaGrid(frame, width, height, gridWidth, gridHeight,
                 scaleX, scaleY, frameGrid);
        NormalizedLumaGrid(frameGrid, gridPixels);

        if (IsCancelled(cancel, cancelContext)) {
            free(referenceGrid);
            free(frameGrid);
            return FUSE_CANCELLED;
        }

        const int32_t centerX = RoundToInt(
                static_cast<double>(current.x) / static_cast<double>(scaleX));
        const int32_t centerY = RoundToInt(
                static_cast<double>(current.y) / static_cast<double>(scaleY));
        const int32_t radiusX = IMax(
                kMaxSearchRadius,
                IMax(1, static_cast<int32_t>(
                        ceil(static_cast<double>(currentScaleX) /
                             static_cast<double>(scaleX))) + 1));
        const int32_t radiusY = IMax(
                kMaxSearchRadius,
                IMax(1, static_cast<int32_t>(
                        ceil(static_cast<double>(currentScaleY) /
                             static_cast<double>(scaleY))) + 1));
        const int32_t marginX = Abs(centerX) + radiusX;
        const int32_t marginY = Abs(centerY) + radiusY;
        const double zeroScore = GridScore(
                referenceGrid, frameGrid, gridWidth, gridHeight, 0, 0,
                marginX, marginY);
        if (zeroScore <= 1e-6) {
            current.x = 0;
            current.y = 0;
            currentScaleX = scaleX;
            currentScaleY = scaleY;
        } else {
            int32_t bestX = 0;
            int32_t bestY = 0;
            double bestScore = zeroScore;
            bool cancelled = false;
            for (int32_t dy = centerY - radiusY;
                 dy <= centerY + radiusY && !cancelled; ++dy) {
                if (IsCancelled(cancel, cancelContext)) {
                    cancelled = true;
                    break;
                }
                for (int32_t dx = centerX - radiusX;
                     dx <= centerX + radiusX; ++dx) {
                    const double score = GridScore(
                            referenceGrid, frameGrid, gridWidth, gridHeight,
                            dx, dy, marginX, marginY);
                    if (score + 1e-6 < bestScore) {
                        bestScore = score;
                        bestX = dx;
                        bestY = dy;
                    }
                }
            }
            if (cancelled) {
                free(referenceGrid);
                free(frameGrid);
                return FUSE_CANCELLED;
            }
            if (bestScore < zeroScore * kMinImprovementRatio) {
                current.x = bestX * scaleX;
                current.y = bestY * scaleY;
            } else {
                current.x = 0;
                current.y = 0;
            }
            currentScaleX = scaleX;
            currentScaleY = scaleY;
        }
        free(referenceGrid);
        free(frameGrid);
    }
    *result = current;
    return FUSE_OK;
}

FuseStatus EstimateOffsetsInternal(const int32_t* const* frames,
                                   int32_t frameCount, int32_t width,
                                   int32_t height, Offset* offsets,
                                   CancelCallback cancel, void* cancelContext) {
    if (frames == nullptr || offsets == nullptr || frameCount < 1 ||
        width <= 0 || height <= 0) {
        return FUSE_INVALID_ARGUMENT;
    }
    for (int32_t i = 0; i < frameCount; ++i) {
        if (frames[i] == nullptr) {
            return FUSE_INVALID_ARGUMENT;
        }
    }
    if (frameCount < 2) {
        for (int32_t i = 0; i < frameCount; ++i) {
            offsets[i].x = 0;
            offsets[i].y = 0;
        }
        return FUSE_OK;
    }

    const int32_t referenceIndex = frameCount / 2;
    const int32_t gridWidth = IMin(width, kAlignmentGridWidth);
    const int32_t gridHeight = IMax(1, height * gridWidth / width);
    const int32_t scaleX = IMax(1, width / gridWidth);
    const int32_t scaleY = IMax(1, height / gridHeight);
    const int32_t gridPixels = gridWidth * gridHeight;

    float* referenceGrid = static_cast<float*>(
            malloc(static_cast<size_t>(gridPixels) * sizeof(float)));
    if (referenceGrid == nullptr) {
        return FUSE_OUT_OF_MEMORY;
    }
    LumaGrid(frames[referenceIndex], width, height, gridWidth, gridHeight,
             scaleX, scaleY, referenceGrid);
    NormalizedLumaGrid(referenceGrid, gridPixels);

    for (int32_t i = 0; i < frameCount; ++i) {
        if (IsCancelled(cancel, cancelContext)) {
            free(referenceGrid);
            return FUSE_CANCELLED;
        }
        if (frames[i] == frames[referenceIndex]) {
            offsets[i].x = 0;
            offsets[i].y = 0;
            continue;
        }
        float* frameGrid = static_cast<float*>(
                malloc(static_cast<size_t>(gridPixels) * sizeof(float)));
        if (frameGrid == nullptr) {
            free(referenceGrid);
            return FUSE_OUT_OF_MEMORY;
        }
        LumaGrid(frames[i], width, height, gridWidth, gridHeight,
                 scaleX, scaleY, frameGrid);
        NormalizedLumaGrid(frameGrid, gridPixels);

        Offset gridOffset;
        FuseStatus status = SearchOffset(
                referenceGrid, frameGrid, gridWidth, gridHeight,
                &gridOffset, cancel, cancelContext);
        if (status != FUSE_OK) {
            free(frameGrid);
            free(referenceGrid);
            return status;
        }
        const Offset coarse{
                gridOffset.x * scaleX,
                gridOffset.y * scaleY,
        };
        Offset refined;
        status = RefineOffset(
                frames[referenceIndex], frames[i], width, height,
                coarse, scaleX, scaleY, &refined, cancel, cancelContext);
        free(frameGrid);
        if (status != FUSE_OK) {
            free(referenceGrid);
            return status;
        }
        offsets[i] = refined;
    }
    free(referenceGrid);
    return FUSE_OK;
}

}  // namespace

FuseStatus EstimateOffsets(const int32_t* const* frames, int32_t frameCount,
                           int32_t width, int32_t height, Offset* offsets) {
    return EstimateOffsetsInternal(frames, frameCount, width, height, offsets,
                                   nullptr, nullptr);
}

FuseStatus Fuse(const int32_t* const* frames, int32_t frameCount,
                int32_t width, int32_t height, int32_t* out,
                CancelCallback isCancelled, void* cancelContext) {
    if (frames == nullptr || out == nullptr || frameCount < 1 ||
        width <= 0 || height <= 0) {
        return FUSE_INVALID_ARGUMENT;
    }
    const int64_t pixelCount64 =
            static_cast<int64_t>(width) * static_cast<int64_t>(height);
    if (pixelCount64 > INT32_MAX) {
        return FUSE_INVALID_ARGUMENT;
    }
    for (int32_t i = 0; i < frameCount; ++i) {
        if (frames[i] == nullptr) {
            return FUSE_INVALID_ARGUMENT;
        }
    }
    const int32_t pixelCount = static_cast<int32_t>(pixelCount64);
    if (frameCount == 1) {
        memcpy(out, frames[0], static_cast<size_t>(pixelCount) *
                               sizeof(int32_t));
        return FUSE_OK;
    }

    Offset* offsets = static_cast<Offset*>(
            malloc(static_cast<size_t>(frameCount) * sizeof(Offset)));
    if (offsets == nullptr) {
        return FUSE_OUT_OF_MEMORY;
    }
    FuseStatus status = EstimateOffsetsInternal(
            frames, frameCount, width, height, offsets,
            isCancelled, cancelContext);
    if (status != FUSE_OK) {
        free(offsets);
        return status;
    }

    const int32_t referenceIndex = frameCount / 2;
    const int32_t* reference = frames[referenceIndex];
    for (int32_t y = 0; y < height; ++y) {
        if ((y & 15) == 0 && IsCancelled(isCancelled, cancelContext)) {
            free(offsets);
            return FUSE_CANCELLED;
        }
        for (int32_t x = 0; x < width; ++x) {
            double sumR = 0.0;
            double sumG = 0.0;
            double sumB = 0.0;
            double sumW = 0.0;
            for (int32_t index = 0; index < frameCount; ++index) {
                const Offset offset = offsets[index];
                int32_t sx = x + offset.x;
                if (sx < 0) {
                    sx = 0;
                } else if (sx > width - 1) {
                    sx = width - 1;
                }
                int32_t sy = y + offset.y;
                if (sy < 0) {
                    sy = 0;
                } else if (sy > height - 1) {
                    sy = height - 1;
                }
                const uint32_t pixel = static_cast<uint32_t>(
                        frames[index][sy * width + sx]);
                const double r = static_cast<double>(
                        (pixel >> 16) & 0xFFu) / 255.0;
                const double g = static_cast<double>(
                        (pixel >> 8) & 0xFFu) / 255.0;
                const double b = static_cast<double>(
                        pixel & 0xFFu) / 255.0;
                const double luma = 0.2126 * r + 0.7152 * g + 0.0722 * b;
                const double high = DMax(r, DMax(g, b));
                const double low = DMin(r, DMin(g, b));
                const double saturation = high - low;
                const double wellExposed = DMax(
                        0.0, 1.0 - fabs(2.0 * luma - 1.0));
                const double weight =
                        (wellExposed * wellExposed + 0.001) *
                        (0.1 + saturation);
                sumR += weight * r;
                sumG += weight * g;
                sumB += weight * b;
                sumW += weight;
            }
            const int32_t index = y * width + x;
            if (sumW <= 0.0) {
                out[index] = static_cast<int32_t>(
                        static_cast<uint32_t>(reference[index]) |
                        0xFF000000u);
            } else {
                const int32_t r = ClampByte(RoundToInt(
                        sumR / sumW * 255.0));
                const int32_t g = ClampByte(RoundToInt(
                        sumG / sumW * 255.0));
                const int32_t b = ClampByte(RoundToInt(
                        sumB / sumW * 255.0));
                out[index] = static_cast<int32_t>(
                        0xFF000000u |
                        (static_cast<uint32_t>(r) << 16) |
                        (static_cast<uint32_t>(g) << 8) |
                        static_cast<uint32_t>(b));
            }
        }
    }
    free(offsets);
    return FUSE_OK;
}

}  // namespace aperture_hdr
