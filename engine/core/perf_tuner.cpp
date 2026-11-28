#include "core/perf_tuner.h"

#include <dlfcn.h>
#include <sched.h>
#include <sys/prctl.h>
#include <sys/resource.h>
#include <unistd.h>

#include <algorithm>
#include <atomic>
#include <cstdio>
#include <cstring>
#include <mutex>
#include <vector>

#include "core/log.h"

namespace br::perf {

namespace {

struct APerformanceHintManager;
struct APerformanceHintSession;
using GetManagerFn = APerformanceHintManager* (*)();
using CreateSessionFn = APerformanceHintSession* (*)(APerformanceHintManager*, const int32_t*, size_t, int64_t);
using ReportFn = int (*)(APerformanceHintSession*, int64_t);
using UpdateTargetFn = int (*)(APerformanceHintSession*, int64_t);
using CloseFn = void (*)(APerformanceHintSession*);

constexpr int64_t kTargetNs = 16'666'667;  // 60 Hz

std::mutex g_lock;
std::vector<int> g_big;          // big / prime cores
std::vector<int32_t> g_tids;     // hot threads in the ADPF session
bool g_topology_done = false;
char g_desc[96] = "big=? adpf=off";

GetManagerFn p_get_manager = nullptr;
CreateSessionFn p_create = nullptr;
ReportFn p_report = nullptr;
UpdateTargetFn p_update = nullptr;
CloseFn p_close = nullptr;
std::atomic<APerformanceHintSession*> g_session{nullptr};

long ReadLong(const char* path) {
    FILE* f = std::fopen(path, "r");
    if (!f) return -1;
    long v = -1;
    if (std::fscanf(f, "%ld", &v) != 1) v = -1;
    std::fclose(f);
    return v;
}

// cores of the fastest cluster; when that cluster is a single prime core, the next cluster joins it so the two hot
// threads never fight over one core. Empty on homogeneous CPUs (nothing to gain from pinning there).
void DetectTopology() {
    if (g_topology_done) return;
    g_topology_done = true;
    int n = int(sysconf(_SC_NPROCESSORS_CONF));
    n = std::clamp(n, 1, 32);
    std::vector<long> score(size_t(n), -1);
    char path[128];
    for (int i = 0; i < n; i++) {
        std::snprintf(path, sizeof(path), "/sys/devices/system/cpu/cpu%d/cpu_capacity", i);
        long v = ReadLong(path);
        if (v <= 0) {
            std::snprintf(path, sizeof(path), "/sys/devices/system/cpu/cpu%d/cpufreq/cpuinfo_max_freq", i);
            v = ReadLong(path);
        }
        score[size_t(i)] = v;
    }
    std::vector<long> tiers;
    for (long v : score)
        if (v > 0 && std::find(tiers.begin(), tiers.end(), v) == tiers.end()) tiers.push_back(v);
    std::sort(tiers.rbegin(), tiers.rend());
    if (tiers.size() < 2) return;  // homogeneous or unreadable
    auto collect = [&](long min_score) {
        g_big.clear();
        for (int i = 0; i < n; i++)
            if (score[size_t(i)] >= min_score) g_big.push_back(i);
    };
    collect(tiers[0]);
    if (g_big.size() < 2 && tiers.size() >= 3) collect(tiers[1]);  // 1 prime + N big + M little
    if (g_big.size() < 2) g_big.clear();                           // never squeeze two hot threads on one core
}

void LoadAdpf() {
    static bool tried = false;
    if (tried) return;
    tried = true;
    void* lib = dlopen("libandroid.so", RTLD_NOW | RTLD_LOCAL);
    if (!lib) return;
    p_get_manager = reinterpret_cast<GetManagerFn>(dlsym(lib, "APerformanceHint_getManager"));
    p_create = reinterpret_cast<CreateSessionFn>(dlsym(lib, "APerformanceHint_createSession"));
    p_report = reinterpret_cast<ReportFn>(dlsym(lib, "APerformanceHint_reportActualWorkDuration"));
    p_update = reinterpret_cast<UpdateTargetFn>(dlsym(lib, "APerformanceHint_updateTargetWorkDuration"));
    p_close = reinterpret_cast<CloseFn>(dlsym(lib, "APerformanceHint_closeSession"));
    if (!p_get_manager || !p_create || !p_report || !p_close) p_get_manager = nullptr;
}

// (re)creates the session with every hot thread; called with g_lock held
void RebuildSession() {
    LoadAdpf();
    if (!p_get_manager || g_tids.empty()) return;
    APerformanceHintManager* m = p_get_manager();
    if (!m) return;
    // the old session is left open, not closed under a concurrent report (at most one per hot thread)
    if (APerformanceHintSession* s = p_create(m, g_tids.data(), g_tids.size(), kTargetNs)) {
        g_session.store(s, std::memory_order_release);
    }
}

void UpdateDesc() {
    char cores[48] = "none";
    if (!g_big.empty()) {
        std::snprintf(cores, sizeof(cores), "%d-%d(%zu)", g_big.front(), g_big.back(), g_big.size());
    }
    std::snprintf(g_desc, sizeof(g_desc), "big=%s adpf=%s threads=%zu", cores, g_session.load() ? "on" : "off",
                  g_tids.size());
}

}  // namespace

void RegisterHotThread(Role role) {
    const int32_t tid = int32_t(gettid());
    // the limiter's sleep_until is accurate to ~50 us by default; 1 us keeps 60 Hz ticks evenly spaced
    prctl(PR_SET_TIMERSLACK, 1UL, 0, 0, 0);
    // THREAD_PRIORITY_URGENT_DISPLAY (-8) for the title, DISPLAY+ (-10) for the render thread feeding the GPU
    setpriority(PRIO_PROCESS, id_t(tid), role == Role::Render ? -10 : -8);

    std::lock_guard lock(g_lock);
    DetectTopology();
    if (!g_big.empty()) {
        cpu_set_t set;
        CPU_ZERO(&set);
        for (int c : g_big) CPU_SET(c, &set);
        if (sched_setaffinity(tid, sizeof(set), &set) != 0) {
            LOGW("perf: sched_setaffinity failed for %s thread", role == Role::Render ? "render" : "title");
        }
    }
    if (std::find(g_tids.begin(), g_tids.end(), tid) == g_tids.end()) {
        g_tids.push_back(tid);
        RebuildSession();
    }
    UpdateDesc();
    LOGR("perf: %s thread %d tuned | %s", role == Role::Render ? "render" : "title", tid, g_desc);
}

void ReportFrameWork(int64_t work_ns) {
    APerformanceHintSession* s = g_session.load(std::memory_order_acquire);
    if (!s || work_ns <= 0) return;
    p_report(s, std::min<int64_t>(work_ns, 200'000'000));
}

const char* Describe() { return g_desc; }

}  // namespace br::perf
