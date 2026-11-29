// Custom dual-sink logger replacing SDK core/log.cpp:
// Writes directly to internal storage alongside the ISO (<project_dir>/bloodyroar.log + logs/bloodyroar_NNN.log)
// and mirrors to Android logcat when running on Android.
#include "core/logger.h"
#include "core/log.h"

#include <algorithm>
#include <atomic>
#include <chrono>
#include <cstdarg>
#include <cstdio>
#include <cstdlib>
#include <deque>
#include <filesystem>
#include <fstream>
#include <mutex>
#include <thread>
#include <vector>

#ifdef __ANDROID__
#include <android/log.h>
#endif

namespace fs = std::filesystem;

namespace {
std::mutex g_log_mutex;
FILE* g_latest_file = nullptr;
FILE* g_archive_file = nullptr;
fs::path g_project_dir;
std::string g_latest_path;
std::atomic<bool> g_verbose{false};
auto g_boot_time = std::chrono::steady_clock::now();
auto g_last_flush = std::chrono::steady_clock::now();

constexpr int kMaxArchives = 20;

int ParseArchiveNum(const fs::path& p, const std::string& prefix) {
    std::string name = p.filename().string();
    if (p.extension() != ".log" || name.size() <= prefix.size() + 1) return 0;
    if (name.compare(0, prefix.size() + 1, prefix + "_") != 0) return 0;
    return std::atoi(name.c_str() + prefix.size() + 1);
}

void OpenSinksLocked(const fs::path& base_dir, const std::string& prefix) {
    if (g_latest_file) { std::fclose(g_latest_file); g_latest_file = nullptr; }
    if (g_archive_file) { std::fclose(g_archive_file); g_archive_file = nullptr; }

    std::error_code ec;
    fs::create_directories(base_dir, ec);
    fs::path logs_sub = base_dir / "logs";
    fs::create_directories(logs_sub, ec);

    g_project_dir = base_dir;
    g_latest_path = (base_dir / (prefix + ".log")).string();
    g_latest_file = std::fopen(g_latest_path.c_str(), "w");

    std::vector<std::pair<int, fs::path>> runs;
    for (const auto& entry : fs::directory_iterator(logs_sub, ec)) {
        if (int n = ParseArchiveNum(entry.path(), prefix)) runs.emplace_back(n, entry.path());
    }
    std::sort(runs.begin(), runs.end());
    for (size_t i = 0; i + kMaxArchives <= runs.size(); ++i) fs::remove(runs[i].second, ec);

    char arch_name[128];
    std::snprintf(arch_name, sizeof(arch_name), "%s_%03d.log", prefix.c_str(), runs.empty() ? 1 : runs.back().first + 1);
    fs::path arch_path = logs_sub / arch_name;
    g_archive_file = std::fopen(arch_path.c_str(), "w");
}
}  // namespace

namespace br::logger {

void Initialize(const fs::path& project_dir) {
    std::lock_guard<std::mutex> lk(g_log_mutex);
    OpenSinksLocked(project_dir, "bloodyroar");
}

void SetVerbose(bool enabled) { g_verbose.store(enabled, std::memory_order_relaxed); }
bool IsVerbose() { return g_verbose.load(std::memory_order_relaxed); }

std::string ActiveLogPath() {
    std::lock_guard<std::mutex> lk(g_log_mutex);
    return g_latest_path;
}

std::string ReadTail(int max_lines) {
    std::string path = ActiveLogPath();
    if (path.empty()) return "Log not initialized yet.";
    logx::Flush();
    std::ifstream in(path);
    if (!in) return "Unable to open log: " + path;
    std::deque<std::string> q;
    std::string line;
    while (std::getline(in, line)) {
        q.push_back(std::move(line));
        if (static_cast<int>(q.size()) > max_lines) q.pop_front();
    }
    std::string out;
    for (const auto& l : q) {
        out += l;
        out += '\n';
    }
    return out.empty() ? "(log is empty)" : out;
}

void ClearLogs() {
    std::lock_guard<std::mutex> lk(g_log_mutex);
    if (g_project_dir.empty()) return;
    std::error_code ec;
    for (const auto& entry : fs::directory_iterator(g_project_dir / "logs", ec)) {
        if (entry.path().extension() == ".log") fs::remove(entry.path(), ec);
    }
    OpenSinksLocked(g_project_dir, "bloodyroar");
}

}  // namespace br::logger

// Implement SDK logx:: interface so all SDK runtime & kernel logs automatically flow into /storage/emulated/0/BloodyRoar/
namespace logx {

void Init(const std::string& dir, const std::string& prefix, bool /*append*/) {
    std::lock_guard<std::mutex> lk(g_log_mutex);
    if (g_latest_file) return;  // already initialized by br::logger::Initialize
    OpenSinksLocked(fs::path(dir), prefix.empty() ? "bloodyroar" : prefix);
}

const std::string& Path() { return g_latest_path; }

void Write(Level lv, const char* fmt, ...) {
    if (!g_verbose.load(std::memory_order_relaxed) && lv < Level::Warn && lv != Level::Report) return;
    char msg[4096];
    va_list ap;
    va_start(ap, fmt);
    std::vsnprintf(msg, sizeof(msg), fmt, ap);
    va_end(ap);

    double elapsed = std::chrono::duration<double>(std::chrono::steady_clock::now() - g_boot_time).count();
    static constexpr const char* kTags[] = {"DBG", "INF", "WRN", "ERR", "SYS"};
    size_t tid = std::hash<std::thread::id>()(std::this_thread::get_id()) & 0xFFFF;

    char line[4300];
    int n = std::snprintf(line, sizeof(line), "[%9.3f] [%s] [t%04zx] %s\n", elapsed, kTags[static_cast<int>(lv)], tid, msg);
    if (n <= 0) return;
    n = std::min(n, static_cast<int>(sizeof(line)) - 1);

    std::lock_guard<std::mutex> lk(g_log_mutex);
    auto now_flush = std::chrono::steady_clock::now();
    bool should_flush = (lv >= Level::Warn || lv == Level::Report ||
                         std::chrono::duration_cast<std::chrono::milliseconds>(now_flush - g_last_flush).count() >= 500);
    if (g_latest_file) {
        std::fwrite(line, 1, static_cast<size_t>(n), g_latest_file);
        if (should_flush) {
            std::fflush(g_latest_file);
            g_last_flush = now_flush;
        }
    }
    if (g_archive_file) {
        std::fwrite(line, 1, static_cast<size_t>(n), g_archive_file);
        if (lv >= Level::Warn) std::fflush(g_archive_file);
    }
#ifdef __ANDROID__
    int prio = ANDROID_LOG_INFO;
    if (lv == Level::Debug) prio = ANDROID_LOG_DEBUG;
    else if (lv == Level::Warn) prio = ANDROID_LOG_WARN;
    else if (lv == Level::Error) prio = ANDROID_LOG_ERROR;
    __android_log_print(prio, "BRExtreme", "%s", msg);
#else
    std::fwrite(line, 1, static_cast<size_t>(n), stderr);
#endif
}

void Flush() {
    std::lock_guard<std::mutex> lk(g_log_mutex);
    if (g_latest_file) std::fflush(g_latest_file);
    if (g_archive_file) std::fflush(g_archive_file);
}

}  // namespace logx
