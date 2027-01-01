/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

#ifndef _GNU_SOURCE
#define _GNU_SOURCE
#endif

#include "hdr_fusion_workers.h"

#include <pthread.h>
#include <sched.h>
#include <stdlib.h>

namespace aperture_hdr {

struct FusionWorkers::State {
    struct Worker {
        pthread_t thread;
        State* state;
        int32_t index;
        bool created;
        bool executedTask;
    };

    pthread_mutex_t mutex;
    pthread_cond_t workCond;
    pthread_cond_t doneCond;
    bool mutexInitialized;
    bool workCondInitialized;
    bool doneCondInitialized;
    bool ready;
    bool shutdown;
    uint64_t generation;
    int32_t backgroundCount;
    int32_t participantCount;
    int32_t pending;
    WorkCallback callback;
    void* context;
    int32_t taskCount;
    Worker* workers;
};

int32_t AvailableProcessors() {
    cpu_set_t mask;
    CPU_ZERO(&mask);
    if (sched_getaffinity(0, sizeof(mask), &mask) == 0) {
        const int count = CPU_COUNT(&mask);
        if (count > 0) {
            return count;
        }
    }
    return 1;
}

int32_t ResolveWorkerCount(int32_t workerLimit, int32_t usefulWork) {
    const int32_t capacity = AvailableProcessors();
    const int32_t requested =
            workerLimit > 0 ? (workerLimit < capacity ? workerLimit : capacity)
                            : capacity;
    const int32_t bounded = usefulWork > 0 && usefulWork < requested
            ? usefulWork
            : requested;
    return bounded > 1 ? bounded : 1;
}

#ifdef APERTURE_HDR_TEST_HOOKS
FusionWorkers::FusionWorkers(int32_t participantLimit,
                             int32_t failCreateAfter) {
    Initialize(participantLimit, failCreateAfter);
}
#else
FusionWorkers::FusionWorkers(int32_t participantLimit) {
    Initialize(participantLimit, -1);
}
#endif

void FusionWorkers::Initialize(int32_t participantLimit,
                               int32_t failCreateAfter) {
    state_ = static_cast<State*>(calloc(1, sizeof(State)));
    if (state_ == nullptr) {
        return;
    }
    state_->participantCount = 1;
    if (pthread_mutex_init(&state_->mutex, nullptr) != 0) {
        return;
    }
    state_->mutexInitialized = true;
    if (pthread_cond_init(&state_->workCond, nullptr) != 0) {
        return;
    }
    state_->workCondInitialized = true;
    if (pthread_cond_init(&state_->doneCond, nullptr) != 0) {
        return;
    }
    state_->doneCondInitialized = true;

    const int32_t capacity = AvailableProcessors();
    int32_t requested = participantLimit > 0 ? participantLimit : 1;
    if (requested > capacity) {
        requested = capacity;
    }
    const int32_t desiredBackground = requested - 1;
    if (desiredBackground > 0) {
        state_->workers = static_cast<State::Worker*>(
                calloc(static_cast<size_t>(desiredBackground),
                       sizeof(State::Worker)));
        if (state_->workers == nullptr) {
            return;
        }
    }
    state_->ready = true;

    int32_t created = 0;
    for (int32_t i = 0; i < desiredBackground; ++i) {
        if (failCreateAfter >= 0 && created >= failCreateAfter) {
            break;
        }
        State::Worker* worker = &state_->workers[i];
        worker->state = state_;
        worker->index = i + 1;
        worker->created = false;
        if (pthread_create(&worker->thread, nullptr,
                           &FusionWorkers::WorkerMain, worker) != 0) {
            break;
        }
        worker->created = true;
        ++created;
    }
    state_->backgroundCount = created;
    state_->participantCount = created + 1;
}

FusionWorkers::~FusionWorkers() {
    State* state = state_;
    if (state == nullptr) {
        return;
    }
    if (state->mutexInitialized) {
        pthread_mutex_lock(&state->mutex);
        state->shutdown = true;
        if (state->workCondInitialized) {
            pthread_cond_broadcast(&state->workCond);
        }
        pthread_mutex_unlock(&state->mutex);
    }
    if (state->workers != nullptr) {
        for (int32_t i = 0; i < state->backgroundCount; ++i) {
            if (state->workers[i].created) {
                pthread_join(state->workers[i].thread, nullptr);
            }
        }
        free(state->workers);
    }
    if (state->doneCondInitialized) {
        pthread_cond_destroy(&state->doneCond);
    }
    if (state->workCondInitialized) {
        pthread_cond_destroy(&state->workCond);
    }
    if (state->mutexInitialized) {
        pthread_mutex_destroy(&state->mutex);
    }
    free(state);
    state_ = nullptr;
}

int32_t FusionWorkers::Count() const {
    if (state_ == nullptr || !state_->ready) {
        return 1;
    }
    return state_->participantCount;
}

#ifdef APERTURE_HDR_TEST_HOOKS
int32_t FusionWorkers::BackgroundParticipants() const {
    if (state_ == nullptr || !state_->ready) {
        return 0;
    }
    int32_t count = 0;
    for (int32_t i = 0; i < state_->backgroundCount; ++i) {
        if (state_->workers[i].created && state_->workers[i].executedTask) {
            ++count;
        }
    }
    return count;
}
#endif

void FusionWorkers::RunSerial(int32_t count, WorkCallback callback,
                              void* context) {
    if (callback == nullptr) {
        return;
    }
    for (int32_t i = 0; i < count; ++i) {
        callback(context, i);
    }
}

void FusionWorkers::Run(int32_t count, WorkCallback callback, void* context) {
    if (count <= 0 || callback == nullptr) {
        return;
    }
    State* state = state_;
    if (state == nullptr || !state->ready || state->backgroundCount == 0) {
        RunSerial(count, callback, context);
        return;
    }

    const int32_t participants = state->participantCount;
    pthread_mutex_lock(&state->mutex);
    state->callback = callback;
    state->context = context;
    state->taskCount = count;
    state->pending = state->backgroundCount;
    ++state->generation;
    pthread_cond_broadcast(&state->workCond);
    pthread_mutex_unlock(&state->mutex);

    for (int32_t i = 0; i < count; i += participants) {
        callback(context, i);
    }

    pthread_mutex_lock(&state->mutex);
    while (state->pending > 0) {
        pthread_cond_wait(&state->doneCond, &state->mutex);
    }
    state->callback = nullptr;
    state->context = nullptr;
    state->taskCount = 0;
    pthread_mutex_unlock(&state->mutex);
}

void* FusionWorkers::WorkerMain(void* raw) {
    State::Worker* worker = static_cast<State::Worker*>(raw);
    State* state = worker->state;
    const int32_t index = worker->index;
    uint64_t observed = 0;

    for (;;) {
        pthread_mutex_lock(&state->mutex);
        while (!state->shutdown && state->generation == observed) {
            pthread_cond_wait(&state->workCond, &state->mutex);
        }
        if (state->shutdown) {
            pthread_mutex_unlock(&state->mutex);
            break;
        }
        observed = state->generation;
        const WorkCallback callback = state->callback;
        void* const context = state->context;
        const int32_t taskCount = state->taskCount;
        const int32_t participants = state->participantCount;
        pthread_mutex_unlock(&state->mutex);

        if (callback != nullptr) {
            bool executed = false;
            for (int32_t i = index; i < taskCount; i += participants) {
                callback(context, i);
                executed = true;
            }
            if (executed) {
                worker->executedTask = true;
            }
        }

        pthread_mutex_lock(&state->mutex);
        --state->pending;
        if (state->pending == 0) {
            pthread_cond_signal(&state->doneCond);
        }
        pthread_mutex_unlock(&state->mutex);
    }
    return nullptr;
}

}  // namespace aperture_hdr
