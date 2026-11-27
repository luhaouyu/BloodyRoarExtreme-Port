#pragma once
#include <cstdint>
#include <filesystem>
#include <string>
#include <vector>

namespace br::shader {

constexpr uint32_t kBindingConstants = 0;
constexpr uint32_t kBindingTextures = 2;
constexpr uint32_t kBindingSamplers = 6;
constexpr uint32_t kBindings = 10;

enum class Stage { Vertex, Pixel };

void Init(const std::filesystem::path& cache_dir);
bool Compile(const std::string& hlsl, const char* entry, Stage stage, uint64_t hash, std::vector<uint32_t>& spirv);

}  // namespace br::shader
