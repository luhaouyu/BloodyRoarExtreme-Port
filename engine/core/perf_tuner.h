#pragma once
#include <cstdint>

// Low-end ARM64 big.LITTLE scheduling helpers:
//  - pins the two hot threads (guest title thread + Vulkan render thread) to the big/prime cluster
//  - raises their priority and tightens timer slack so the 60 Hz limiter wakes on time
//  - drives Android ADPF (APerformanceHint, API 33+) with the per-frame work time so the CPU governor
//    ramps clocks BEFORE a frame overruns 16.67 ms instead of after (the main cause of 50-58 fps dips)
namespace br::perf {

enum class Role : uint8_t { Title, Render };

// call once from the thread itself
void RegisterHotThread(Role role);

// title thread, once per tick: CPU+GPU-queue work of the frame, excluding the limiter's sleep
void ReportFrameWork(int64_t work_ns);

// one-line summary for the log ("big=4-7 adpf=on")
const char* Describe();

}  // namespace br::perf
