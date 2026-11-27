#include "video/shader_compiler.h"

#include <cstdio>
#include <fstream>
#include <mutex>
#include <regex>

#include <SPIRV/GlslangToSpv.h>
#include <glslang/Public/ResourceLimits.h>
#include <glslang/Public/ShaderLang.h>

#include "core/log.h"

namespace br::shader {

namespace {
std::filesystem::path g_cache_dir;
std::mutex g_compile_mutex;
constexpr uint32_t kCacheRevision = 1;

std::string PatchHlslForGlslang(const std::string& hlsl) {
    std::string out = hlsl;
    for (size_t pos; (pos = out.find("1.#INF")) != std::string::npos;) {
        out.replace(pos, 6, "asfloat(0x7F800000u)");
    }
    static const std::regex attr_rx(R"((\n[ \t]*)(\w+ v\d+ : ATTR(\d+);))");
    return std::regex_replace(out, attr_rx, "$1[[vk::location($3)]] $2");
}

std::filesystem::path CacheFile(uint64_t hash) {
    char name[48];
    std::snprintf(name, sizeof(name), "br_%016llx_v%u.spv", (unsigned long long)hash, kCacheRevision);
    return g_cache_dir / name;
}

bool LoadCached(uint64_t hash, std::vector<uint32_t>& spirv) {
    if (g_cache_dir.empty()) return false;
    std::ifstream in(CacheFile(hash), std::ios::binary | std::ios::ate);
    if (!in) return false;
    std::streamsize bytes = in.tellg();
    if (bytes <= 0 || (bytes % 4) != 0) return false;
    spirv.resize(static_cast<size_t>(bytes) / 4);
    in.seekg(0);
    return bool(in.read(reinterpret_cast<char*>(spirv.data()), bytes));
}

void SaveCached(uint64_t hash, const std::vector<uint32_t>& spirv) {
    if (g_cache_dir.empty()) return;
    std::filesystem::path target = CacheFile(hash);
    std::filesystem::path tmp = target;
    tmp += ".tmp";
    {
        std::ofstream out(tmp, std::ios::binary);
        if (!out) return;
        out.write(reinterpret_cast<const char*>(spirv.data()), static_cast<std::streamsize>(spirv.size() * 4));
    }
    std::error_code ec;
    std::filesystem::rename(tmp, target, ec);
}
}  // namespace

void Init(const std::filesystem::path& cache_dir) {
    std::lock_guard<std::mutex> lk(g_compile_mutex);
    glslang::InitializeProcess();
    std::error_code ec;
    std::filesystem::create_directories(cache_dir, ec);
    g_cache_dir = ec ? std::filesystem::path() : cache_dir;
    LOGI("shader: SPIR-V disk cache at %s", g_cache_dir.string().c_str());
}

bool Compile(const std::string& hlsl, const char* entry, Stage stage, uint64_t hash, std::vector<uint32_t>& spirv) {
    if (LoadCached(hash, spirv)) return true;

    std::lock_guard<std::mutex> lk(g_compile_mutex);
    EShLanguage lang = (stage == Stage::Vertex) ? EShLangVertex : EShLangFragment;
    std::string patched = PatchHlslForGlslang(hlsl);
    const char* src = patched.c_str();

    glslang::TShader shader(lang);
    shader.setStrings(&src, 1);
    shader.setEntryPoint("main");
    shader.setSourceEntryPoint(entry);
    shader.setEnvInput(glslang::EShSourceHlsl, lang, glslang::EShClientVulkan, 100);
    shader.setEnvClient(glslang::EShClientVulkan, glslang::EShTargetVulkan_1_1);
    shader.setEnvTarget(glslang::EShTargetSpv, glslang::EShTargetSpv_1_3);
    shader.setHlslIoMapping(true);
    shader.setAutoMapBindings(true);
    shader.setAutoMapLocations(true);
    shader.setShiftBinding(glslang::EResUbo, kBindingConstants);
    shader.setShiftBinding(glslang::EResTexture, kBindingTextures);
    shader.setShiftBinding(glslang::EResSampler, kBindingSamplers);

    auto flags = static_cast<EShMessages>(EShMsgSpvRules | EShMsgVulkanRules | EShMsgReadHlsl | EShMsgHlslOffsets);
    if (!shader.parse(GetDefaultResources(), 100, false, flags)) {
        LOGE("shader: parse failed (%s): %s", entry, shader.getInfoLog());
        return false;
    }
    glslang::TProgram prog;
    prog.addShader(&shader);
    if (!prog.link(flags) || !prog.mapIO()) {
        LOGE("shader: link failed (%s): %s", entry, prog.getInfoLog());
        return false;
    }

    glslang::SpvOptions opts;
    opts.disableOptimizer = true;
    opts.validate = false;
    spirv.clear();
    glslang::GlslangToSpv(*prog.getIntermediate(lang), spirv, &opts);
    if (spirv.empty()) return false;
    SaveCached(hash, spirv);
    return true;
}

}  // namespace br::shader
