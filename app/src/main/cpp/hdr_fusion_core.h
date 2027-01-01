/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

#ifndef APERTURE_HDR_FUSION_CORE_H_
#define APERTURE_HDR_FUSION_CORE_H_

#include <stdint.h>

namespace aperture_hdr {

struct Offset {
    int32_t x;
    int32_t y;
};

enum FuseStatus {
    FUSE_OK = 0,
    FUSE_CANCELLED = 1,
    FUSE_INVALID_ARGUMENT = 2,
    FUSE_OUT_OF_MEMORY = 3,
};

typedef bool (*CancelCallback)(void* context);

enum FusePhase {
    FUSE_PHASE_SEARCH = 1,
    FUSE_PHASE_REFINEMENT = 2,
    FUSE_PHASE_FUSION_ROWS = 3,
    FUSE_PHASE_SEARCH_DISPATCH = 4,
    FUSE_PHASE_REFINEMENT_DISPATCH = 5,
};

#ifdef APERTURE_HDR_TEST_HOOKS
typedef void (*PhaseCallback)(void* context, int32_t phase);
struct ExecutionStats {
    int32_t participants = 0;
    int32_t backgroundParticipants = 0;
    uint64_t alignmentNs = 0;
    uint64_t fusionNs = 0;
};
#endif

struct ExecutionOptions {
    // Zero selects the runtime capacity.
    int32_t workerLimit = 0;
    int32_t referenceIndex = -1;
    const double* exposureRatios = nullptr;
    int32_t exposureRatioCount = 0;
#ifdef APERTURE_HDR_TEST_HOOKS
    int32_t failWorkerCreationAfter = -1;
    PhaseCallback onPhase = nullptr;
    void* phaseContext = nullptr;
    ExecutionStats* stats = nullptr;
#endif
};

// Owned by native; mirrors the former HdrProcessingConfig alignment bounds.
enum {
    kAlignmentGridWidth = 512,
    kRefineGridWidth = 2048,
    kMaxSearchRadius = 6,
};

FuseStatus EstimateOffsets(const int32_t* const* frames, int32_t frameCount,
                           int32_t width, int32_t height, Offset* offsets);
FuseStatus EstimateOffsetsWithOptions(
        const int32_t* const* frames, int32_t frameCount,
        int32_t width, int32_t height, Offset* offsets,
        const ExecutionOptions& options);
FuseStatus Fuse(const int32_t* const* frames, int32_t frameCount,
                int32_t width, int32_t height, int32_t* out,
                CancelCallback isCancelled, void* cancelContext);
FuseStatus FuseWithOptions(const int32_t* const* frames, int32_t frameCount,
                           int32_t width, int32_t height, int32_t* out,
                           CancelCallback isCancelled, void* cancelContext,
                           const ExecutionOptions& options);

}  // namespace aperture_hdr

#endif  // APERTURE_HDR_FUSION_CORE_H_
