#pragma once
#include <filesystem>
#include <string>

namespace br::logger {

// Initializes logging directly in the internal Project folder alongside the ISO:
//   <project_dir>/bloodyroar.log          (always latest run, live-flushed)
//   <project_dir>/logs/bloodyroar_NNN.log (rotated run archives)
void Initialize(const std::filesystem::path& project_dir);
void SetVerbose(bool enabled);
bool IsVerbose();
std::string ActiveLogPath();
std::string ReadTail(int max_lines);
void ClearLogs();

}  // namespace br::logger
