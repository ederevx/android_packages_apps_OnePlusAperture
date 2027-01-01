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

// Owned by native; mirrors the former HdrProcessingConfig alignment bounds.
enum {
    kAlignmentGridWidth = 512,
    kRefineGridWidth = 2048,
    kMaxSearchRadius = 6,
};

FuseStatus EstimateOffsets(const int32_t* const* frames, int32_t frameCount,
                           int32_t width, int32_t height, Offset* offsets);
FuseStatus Fuse(const int32_t* const* frames, int32_t frameCount,
                int32_t width, int32_t height, int32_t* out,
                CancelCallback isCancelled, void* cancelContext);

}  // namespace aperture_hdr

#endif  // APERTURE_HDR_FUSION_CORE_H_
