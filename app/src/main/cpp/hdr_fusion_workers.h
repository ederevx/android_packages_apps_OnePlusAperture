/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

#ifndef APERTURE_HDR_FUSION_WORKERS_H_
#define APERTURE_HDR_FUSION_WORKERS_H_

#include <stdint.h>

namespace aperture_hdr {

typedef void (*WorkCallback)(void* context, int32_t index);

int32_t AvailableProcessors();
int32_t ResolveWorkerCount(int32_t workerLimit, int32_t usefulWork);

class FusionWorkers {
public:
#ifdef APERTURE_HDR_TEST_HOOKS
    explicit FusionWorkers(int32_t participantLimit,
                           int32_t failCreateAfter = -1);
#else
    explicit FusionWorkers(int32_t participantLimit);
#endif
    ~FusionWorkers();

    FusionWorkers(const FusionWorkers&) = delete;
    FusionWorkers& operator=(const FusionWorkers&) = delete;

    int32_t Count() const;
#ifdef APERTURE_HDR_TEST_HOOKS
    int32_t BackgroundParticipants() const;
#endif

    void Run(int32_t count, WorkCallback callback, void* context);

private:
    struct State;

    void Initialize(int32_t participantLimit, int32_t failCreateAfter);
    void RunSerial(int32_t count, WorkCallback callback, void* context);
    static void* WorkerMain(void* context);

    State* state_;
};

}  // namespace aperture_hdr

#endif  // APERTURE_HDR_FUSION_WORKERS_H_
