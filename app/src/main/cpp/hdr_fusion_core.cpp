/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

#include "hdr_fusion_core.h"
#include "hdr_fusion_workers.h"

#include <limits.h>
#include <math.h>
#include <stdlib.h>
#include <string.h>
#ifdef APERTURE_HDR_TEST_HOOKS
#include <time.h>
#endif

namespace aperture_hdr {
namespace {

constexpr double kMinImprovementRatio = 0.85;
constexpr int32_t kSearchColumns = 2 * kMaxSearchRadius + 1;
constexpr int32_t kCancellationRows = 16;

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

bool ValidateExposureOptions(const ExecutionOptions& options,
                             int32_t frameCount,
                             int32_t* referenceIndex) {
    if (frameCount < 1) {
        return false;
    }
    if (options.referenceIndex < -1 ||
        options.referenceIndex >= frameCount) {
        return false;
    }
    const int32_t resolved = options.referenceIndex == -1
            ? frameCount / 2
            : options.referenceIndex;
    if (resolved < 0 || resolved >= frameCount) {
        return false;
    }
    if (options.exposureRatios != nullptr) {
        if (options.exposureRatioCount != frameCount) {
            return false;
        }
        for (int32_t i = 0; i < frameCount; ++i) {
            const double ratio = options.exposureRatios[i];
            if (!isfinite(ratio) || ratio <= 0.0) {
                return false;
            }
        }
        if (fabs(options.exposureRatios[resolved] - 1.0) >= 1e-6) {
            return false;
        }
    } else if (options.exposureRatioCount != 0) {
        return false;
    }
    *referenceIndex = resolved;
    return true;
}

#ifdef APERTURE_HDR_TEST_HOOKS
void ReportPhase(const ExecutionOptions& options, int32_t phase) {
    if (options.onPhase != nullptr) {
        options.onPhase(options.phaseContext, phase);
    }
}

uint64_t MonotonicNs() {
    struct timespec now;
    clock_gettime(CLOCK_MONOTONIC, &now);
    return static_cast<uint64_t>(now.tv_sec) * 1000000000ULL +
           static_cast<uint64_t>(now.tv_nsec);
}
#else
inline void ReportPhase(const ExecutionOptions&, int32_t) {}
#endif

bool CheckedGrid(int32_t width, int32_t height, int32_t maxWidth,
                 int32_t* gridWidth, int32_t* gridHeight,
                 int32_t* gridPixels) {
    const int32_t targetWidth = IMin(width, maxWidth);
    const int32_t selectedWidth = IMin(width, targetWidth);
    const int64_t scaledHeight =
            static_cast<int64_t>(height) * selectedWidth / width;
    const int64_t gridHeight64 = scaledHeight > 0 ? scaledHeight : 1;
    if (gridHeight64 > INT32_MAX) {
        return false;
    }
    const int64_t gridPixels64 =
            static_cast<int64_t>(selectedWidth) * gridHeight64;
    if (gridPixels64 <= 0 || gridPixels64 > INT32_MAX) {
        return false;
    }
    *gridWidth = selectedWidth;
    *gridHeight = static_cast<int32_t>(gridHeight64);
    *gridPixels = static_cast<int32_t>(gridPixels64);
    return true;
}

bool CheckedScoreCount(int64_t firstX, int64_t lastX, int32_t* count) {
    if (firstX < INT32_MIN || lastX > INT32_MAX || lastX < firstX) {
        return false;
    }
    const int64_t count64 = lastX - firstX + 1;
    if (count64 <= 0 || count64 > INT32_MAX) {
        return false;
    }
    *count = static_cast<int32_t>(count64);
    return true;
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

struct ScoreBatch {
    const float* reference;
    const float* frame;
    int32_t width;
    int32_t height;
    int32_t firstX;
    int32_t dy;
    int32_t marginX;
    int32_t marginY;
    double* scores;
};

void ScoreCandidate(void* raw, int32_t index) {
    ScoreBatch* batch = static_cast<ScoreBatch*>(raw);
    batch->scores[index] = GridScore(
            batch->reference, batch->frame,
            batch->width, batch->height,
            batch->firstX + index, batch->dy,
            batch->marginX, batch->marginY);
}

FuseStatus SearchBest(
        const float* reference, const float* frame,
        int32_t width, int32_t height,
        int64_t firstX64, int64_t lastX64,
        int64_t firstDy64, int64_t lastDy64,
        int32_t marginX, int32_t marginY,
        double zeroScore, int32_t dispatchPhase,
        const ExecutionOptions& options,
        CancelCallback cancel, void* cancelContext,
        FusionWorkers* workers,
        int32_t* bestX, int32_t* bestY, double* bestScore) {
    if (firstDy64 < INT32_MIN || lastDy64 > INT32_MAX ||
        lastDy64 < firstDy64) {
        return FUSE_INVALID_ARGUMENT;
    }
    int32_t count = 0;
    if (!CheckedScoreCount(firstX64, lastX64, &count)) {
        return FUSE_INVALID_ARGUMENT;
    }
    const int32_t firstX = static_cast<int32_t>(firstX64);
    const int32_t lastX = static_cast<int32_t>(lastX64);
    const uint64_t maxSize =
            static_cast<uint64_t>(static_cast<size_t>(-1));
    double* scores = static_cast<uint64_t>(count) >
            maxSize / sizeof(double)
            ? nullptr
            : static_cast<double*>(
                    malloc(static_cast<size_t>(count) * sizeof(double)));
    int32_t localBestX = 0;
    int32_t localBestY = 0;
    double localBestScore = zeroScore;
    for (int64_t dy64 = firstDy64; dy64 <= lastDy64; ++dy64) {
        if (IsCancelled(cancel, cancelContext)) {
            free(scores);
            return FUSE_CANCELLED;
        }
        const int32_t dy = static_cast<int32_t>(dy64);
        if (scores != nullptr) {
            ScoreBatch batch{
                    reference, frame, width, height,
                    firstX, dy, marginX, marginY, scores,
            };
            if (workers != nullptr) {
                workers->Run(count, &ScoreCandidate, &batch);
            } else {
                for (int32_t index = 0; index < count; ++index) {
                    ScoreCandidate(&batch, index);
                }
            }
            ReportPhase(options, dispatchPhase);
            for (int32_t index = 0; index < count; ++index) {
                const double score = scores[index];
                if (score + 1e-6 < localBestScore) {
                    localBestScore = score;
                    localBestX = firstX + index;
                    localBestY = dy;
                }
            }
        } else {
            for (int32_t dx = firstX; dx <= lastX; ++dx) {
                const double score = GridScore(
                        reference, frame, width, height,
                        dx, dy, marginX, marginY);
                if (score + 1e-6 < localBestScore) {
                    localBestScore = score;
                    localBestX = dx;
                    localBestY = dy;
                }
            }
            ReportPhase(options, dispatchPhase);
        }
    }
    free(scores);
    *bestX = localBestX;
    *bestY = localBestY;
    *bestScore = localBestScore;
    return FUSE_OK;
}

FuseStatus SearchOffset(const float* reference, const float* frame,
                        int32_t width, int32_t height, Offset* result,
                        const ExecutionOptions& options,
                        CancelCallback cancel, void* cancelContext,
                        FusionWorkers* workers) {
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
    ReportPhase(options, FUSE_PHASE_SEARCH);

    int32_t bestX = 0;
    int32_t bestY = 0;
    double bestScore = zeroScore;
    const FuseStatus status = SearchBest(
            reference, frame, width, height,
            -kMaxSearchRadius, kMaxSearchRadius,
            -kMaxSearchRadius, kMaxSearchRadius,
            kMaxSearchRadius, kMaxSearchRadius,
            zeroScore, FUSE_PHASE_SEARCH_DISPATCH,
            options, cancel, cancelContext, workers,
            &bestX, &bestY, &bestScore);
    if (status != FUSE_OK) {
        return status;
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
                        const ExecutionOptions& options,
                        CancelCallback cancel, void* cancelContext,
                        FusionWorkers* workers) {
    Offset current = initial;
    int32_t currentScaleX = initialScaleX;
    int32_t currentScaleY = initialScaleY;

    if (width > kAlignmentGridWidth) {
        int32_t gridWidth = 0;
        int32_t gridHeight = 0;
        int32_t gridPixels = 0;
        if (!CheckedGrid(width, height, kRefineGridWidth,
                         &gridWidth, &gridHeight, &gridPixels)) {
            return FUSE_INVALID_ARGUMENT;
        }
        const int32_t scaleX = IMax(1, width / gridWidth);
        const int32_t scaleY = IMax(1, height / gridHeight);
        const uint64_t maxSize =
                static_cast<uint64_t>(static_cast<size_t>(-1));
        if (static_cast<uint64_t>(gridPixels) > maxSize / sizeof(float)) {
            return FUSE_OUT_OF_MEMORY;
        }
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

        ReportPhase(options, FUSE_PHASE_REFINEMENT);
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
            const int64_t firstX64 =
                    static_cast<int64_t>(centerX) - radiusX;
            const int64_t lastX64 =
                    static_cast<int64_t>(centerX) + radiusX;
            int32_t bestX = 0;
            int32_t bestY = 0;
            double bestScore = zeroScore;
            const FuseStatus searchStatus = SearchBest(
                    referenceGrid, frameGrid, gridWidth, gridHeight,
                    firstX64, lastX64,
                    static_cast<int64_t>(centerY) - radiusY,
                    static_cast<int64_t>(centerY) + radiusY,
                    marginX, marginY, zeroScore,
                    FUSE_PHASE_REFINEMENT_DISPATCH,
                    options, cancel, cancelContext, workers,
                    &bestX, &bestY, &bestScore);
            if (searchStatus != FUSE_OK) {
                free(referenceGrid);
                free(frameGrid);
                return searchStatus;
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
                                   int32_t referenceIndex,
                                   const ExecutionOptions& options,
                                   CancelCallback cancel, void* cancelContext,
                                   FusionWorkers* workers) {
    if (frames == nullptr || offsets == nullptr || frameCount < 1 ||
        width <= 0 || height <= 0) {
        return FUSE_INVALID_ARGUMENT;
    }
    if (referenceIndex < 0 || referenceIndex >= frameCount) {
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
    if (frameCount < 2) {
        for (int32_t i = 0; i < frameCount; ++i) {
            offsets[i].x = 0;
            offsets[i].y = 0;
        }
        return FUSE_OK;
    }

    int32_t gridWidth = 0;
    int32_t gridHeight = 0;
    int32_t gridPixels = 0;
    if (!CheckedGrid(width, height, kAlignmentGridWidth,
                     &gridWidth, &gridHeight, &gridPixels)) {
        return FUSE_INVALID_ARGUMENT;
    }
    const int32_t scaleX = IMax(1, width / gridWidth);
    const int32_t scaleY = IMax(1, height / gridHeight);
    const uint64_t maxSize =
            static_cast<uint64_t>(static_cast<size_t>(-1));
    if (static_cast<uint64_t>(gridPixels) > maxSize / sizeof(float)) {
        return FUSE_OUT_OF_MEMORY;
    }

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
                &gridOffset, options, cancel, cancelContext, workers);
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
                coarse, scaleX, scaleY, &refined,
                options, cancel, cancelContext, workers);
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

struct FusionRows {
    const int32_t* const* frames;
    const Offset* offsets;
    const int32_t* reference;
    int32_t frameCount;
    int32_t width;
    int32_t height;
    int32_t firstRow;
    int32_t rowCount;
    int32_t partitions;
    int32_t* out;
};

void FuseRowRange(void* raw, int32_t index) {
    FusionRows* rows = static_cast<FusionRows*>(raw);
    const int32_t begin = rows->firstRow + static_cast<int32_t>(
            static_cast<int64_t>(rows->rowCount) * index / rows->partitions);
    const int32_t end = rows->firstRow + static_cast<int32_t>(
            static_cast<int64_t>(rows->rowCount) * (index + 1) /
            rows->partitions);
    for (int32_t y = begin; y < end; ++y) {
        for (int32_t x = 0; x < rows->width; ++x) {
            double sumR = 0.0;
            double sumG = 0.0;
            double sumB = 0.0;
            double sumW = 0.0;
            for (int32_t frameIndex = 0;
                 frameIndex < rows->frameCount; ++frameIndex) {
                const Offset offset = rows->offsets[frameIndex];
                int32_t sx = x + offset.x;
                if (sx < 0) {
                    sx = 0;
                } else if (sx > rows->width - 1) {
                    sx = rows->width - 1;
                }
                int32_t sy = y + offset.y;
                if (sy < 0) {
                    sy = 0;
                } else if (sy > rows->height - 1) {
                    sy = rows->height - 1;
                }
                const uint32_t pixel = static_cast<uint32_t>(
                        rows->frames[frameIndex][sy * rows->width + sx]);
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
            const int32_t indexOut = y * rows->width + x;
            if (sumW <= 0.0) {
                rows->out[indexOut] = static_cast<int32_t>(
                        static_cast<uint32_t>(rows->reference[indexOut]) |
                        0xFF000000u);
            } else {
                const int32_t r = ClampByte(RoundToInt(
                        sumR / sumW * 255.0));
                const int32_t g = ClampByte(RoundToInt(
                        sumG / sumW * 255.0));
                const int32_t b = ClampByte(RoundToInt(
                        sumB / sumW * 255.0));
                rows->out[indexOut] = static_cast<int32_t>(
                        0xFF000000u |
                        (static_cast<uint32_t>(r) << 16) |
                        (static_cast<uint32_t>(g) << 8) |
                        static_cast<uint32_t>(b));
            }
        }
    }
}

}  // namespace

FuseStatus EstimateOffsets(const int32_t* const* frames, int32_t frameCount,
                           int32_t width, int32_t height, Offset* offsets) {
    return EstimateOffsetsWithOptions(frames, frameCount, width, height,
                                      offsets, ExecutionOptions{});
}

FuseStatus EstimateOffsetsWithOptions(
        const int32_t* const* frames, int32_t frameCount,
        int32_t width, int32_t height, Offset* offsets,
        const ExecutionOptions& options) {
    if (options.workerLimit < 0) {
        return FUSE_INVALID_ARGUMENT;
    }
    if (frames == nullptr || offsets == nullptr || frameCount < 1 ||
        width <= 0 || height <= 0) {
        return FUSE_INVALID_ARGUMENT;
    }
    int32_t referenceIndex = 0;
    if (!ValidateExposureOptions(options, frameCount, &referenceIndex)) {
        return FUSE_INVALID_ARGUMENT;
    }
    if (frameCount < 2) {
        return EstimateOffsetsInternal(frames, frameCount, width, height,
                                       offsets, referenceIndex, options,
                                       nullptr, nullptr, nullptr);
    }
    const int32_t workerCount = ResolveWorkerCount(
            options.workerLimit, IMin(height, kSearchColumns));
#ifdef APERTURE_HDR_TEST_HOOKS
    FusionWorkers workers(workerCount, options.failWorkerCreationAfter);
#else
    FusionWorkers workers(workerCount);
#endif
    return EstimateOffsetsInternal(frames, frameCount, width, height,
                                   offsets, referenceIndex, options,
                                   nullptr, nullptr, &workers);
}

FuseStatus Fuse(const int32_t* const* frames, int32_t frameCount,
                int32_t width, int32_t height, int32_t* out,
                CancelCallback isCancelled, void* cancelContext) {
    return FuseWithOptions(frames, frameCount, width, height, out,
                           isCancelled, cancelContext, ExecutionOptions{});
}

FuseStatus FuseWithOptions(const int32_t* const* frames, int32_t frameCount,
                           int32_t width, int32_t height, int32_t* out,
                           CancelCallback isCancelled, void* cancelContext,
                           const ExecutionOptions& options) {
    if (frames == nullptr || out == nullptr || frameCount < 1 ||
        width <= 0 || height <= 0) {
        return FUSE_INVALID_ARGUMENT;
    }
    if (options.workerLimit < 0) {
        return FUSE_INVALID_ARGUMENT;
    }
    int32_t referenceIndex = 0;
    if (!ValidateExposureOptions(options, frameCount, &referenceIndex)) {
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
    const uint64_t maxSize =
            static_cast<uint64_t>(static_cast<size_t>(-1));
    if (frameCount == 1) {
        if (static_cast<uint64_t>(pixelCount64) >
            maxSize / sizeof(int32_t)) {
            return FUSE_OUT_OF_MEMORY;
        }
        memcpy(out, frames[0], static_cast<size_t>(pixelCount) *
                               sizeof(int32_t));
        return FUSE_OK;
    }

    if (static_cast<uint64_t>(frameCount) > maxSize / sizeof(Offset)) {
        return FUSE_OUT_OF_MEMORY;
    }
    Offset* offsets = static_cast<Offset*>(
            malloc(static_cast<size_t>(frameCount) * sizeof(Offset)));
    if (offsets == nullptr) {
        return FUSE_OUT_OF_MEMORY;
    }
    const int32_t workerCount = ResolveWorkerCount(
            options.workerLimit, IMin(height, kSearchColumns));
#ifdef APERTURE_HDR_TEST_HOOKS
    ExecutionStats* stats = options.stats;
    if (stats != nullptr) {
        *stats = ExecutionStats{};
    }
    FusionWorkers workers(workerCount, options.failWorkerCreationAfter);
    if (stats != nullptr) {
        stats->participants = workers.Count();
        stats->backgroundParticipants = 0;
    }
    const uint64_t alignmentStart = MonotonicNs();
#else
    FusionWorkers workers(workerCount);
#endif
    FuseStatus status = EstimateOffsetsInternal(
            frames, frameCount, width, height, offsets, referenceIndex,
            options, isCancelled, cancelContext, &workers);
#ifdef APERTURE_HDR_TEST_HOOKS
    if (stats != nullptr) {
        stats->alignmentNs = MonotonicNs() - alignmentStart;
    }
#endif
    if (status != FUSE_OK) {
        free(offsets);
        return status;
    }

    ReportPhase(options, FUSE_PHASE_FUSION_ROWS);
#ifdef APERTURE_HDR_TEST_HOOKS
    const uint64_t fusionStart = MonotonicNs();
#endif
    const int32_t participants = workers.Count();
    for (int32_t first = 0; first < height; ) {
        if (IsCancelled(isCancelled, cancelContext)) {
            free(offsets);
            return FUSE_CANCELLED;
        }
        const int64_t batch64 =
                static_cast<int64_t>(kCancellationRows) * participants;
        const int32_t remaining = height - first;
        const int32_t batch = static_cast<int32_t>(
                batch64 < remaining ? batch64 : remaining);
        const int32_t partitions = IMin(batch, participants);
        FusionRows rows{
                frames,
                offsets,
                frames[referenceIndex],
                frameCount,
                width,
                height,
                first,
                batch,
                partitions,
                out,
        };
        workers.Run(partitions, &FuseRowRange, &rows);
        first += batch;
    }
#ifdef APERTURE_HDR_TEST_HOOKS
    if (stats != nullptr) {
        stats->fusionNs = MonotonicNs() - fusionStart;
        stats->backgroundParticipants = workers.BackgroundParticipants();
    }
#endif
    if (IsCancelled(isCancelled, cancelContext)) {
        free(offsets);
        return FUSE_CANCELLED;
    }
    free(offsets);
    return FUSE_OK;
}

}  // namespace aperture_hdr
