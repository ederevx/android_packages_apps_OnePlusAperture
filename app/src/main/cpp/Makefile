# SPDX-FileCopyrightText: The LineageOS Project
# SPDX-License-Identifier: Apache-2.0

override TEST_OUT := $(HOME)/.tmp/aperture-hdr-fusion-test
override TEST_LOCK := $(TEST_OUT).harness.lock
CXX ?= c++
CXXFLAGS ?= -std=c++17 -O2 -Wall -Wextra -Werror -fno-fast-math -ffp-contract=off
COMPILE_TIMEOUT_SECONDS ?= 120
RUN_TIMEOUT_SECONDS ?= 120
LOCK_TIMEOUT_SECONDS ?= $(COMPILE_TIMEOUT_SECONDS)

.NOTPARALLEL:

.PHONY: test clean

test clean:
	mkdir -p "$(HOME)/.tmp"
	@set -eu; \
	for value in "$(COMPILE_TIMEOUT_SECONDS)" \
	    "$(RUN_TIMEOUT_SECONDS)" "$(LOCK_TIMEOUT_SECONDS)"; do \
	    case "$$value" in \
	        ''|*[!0-9]*) \
	            echo "timeouts must be positive whole seconds" >&2; \
	            exit 2; \
	            ;; \
	    esac; \
	    [ "$$value" -gt 0 ] || { \
	        echo "timeouts must be positive whole seconds" >&2; \
	        exit 2; \
	    }; \
	done; \
	exec 9>"$(TEST_LOCK)"; \
	flock -w "$(LOCK_TIMEOUT_SECONDS)" 9; \
	rm -rf -- "$(TEST_OUT)"; \
	if [ "$@" = test ]; then \
	    mkdir -p "$(TEST_OUT)"; \
	    timeout "$(COMPILE_TIMEOUT_SECONDS)" \
	        $(CXX) $(CXXFLAGS) -I. \
	        hdr_fusion_core.cpp hdr_fusion_test.cpp \
	        -o "$(TEST_OUT)/hdr_fusion_test" -lm; \
	    timeout "$(RUN_TIMEOUT_SECONDS)" \
	        "$(TEST_OUT)/hdr_fusion_test"; \
	fi
