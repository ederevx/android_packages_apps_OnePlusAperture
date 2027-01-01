# SPDX-FileCopyrightText: The LineageOS Project
# SPDX-License-Identifier: Apache-2.0

CXX ?= c++
CXXFLAGS ?= -std=c++17 -O2 -Wall -Wextra -Werror -fno-fast-math -ffp-contract=off

hdr_fusion_test: hdr_fusion_core.cpp hdr_fusion_test.cpp hdr_fusion_core.h
	$(CXX) $(CXXFLAGS) -I. hdr_fusion_core.cpp hdr_fusion_test.cpp -o hdr_fusion_test -lm

test: hdr_fusion_test
	./hdr_fusion_test

clean:
	rm -f hdr_fusion_test

.PHONY: test clean
