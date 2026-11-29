#include "core/cheats.h"

#include "kernel/kernel.h"

namespace br::cheats {

namespace {

constexpr uint32_t kUnlockFlagsVa = 0x009BFB08u;
constexpr uint32_t kCheatsOnOffVa = 0x009A653Eu;
constexpr uint32_t kMaxDifficultyVa = 0x009A6548u;
constexpr uint32_t kComStrengthVa = 0x009A6554u;

constexpr uint32_t kUnlockCheats = 0x00000001u;
constexpr uint32_t kUnlockMaxDifficulty = 0x00000200u;

struct Saved {
    uint32_t unlock_flags = 0;
    uint16_t cheats = 0;
    uint16_t max_difficulty = 0;
    uint16_t com_strength = 0;
};

bool g_enabled = false;
bool g_saved = false;
Saved g_saved_values;

void ForceMax() {
    uint32_t flags = kernel::R32(kUnlockFlagsVa);
    kernel::W32(kUnlockFlagsVa, flags | kUnlockCheats | kUnlockMaxDifficulty);
    kernel::W16(kCheatsOnOffVa, 1);
    kernel::W16(kMaxDifficultyVa, 1);
    kernel::W16(kComStrengthVa, 7);
}

void Restore() {
    if (!g_saved) return;
    kernel::W32(kUnlockFlagsVa, g_saved_values.unlock_flags);
    kernel::W16(kCheatsOnOffVa, g_saved_values.cheats);
    kernel::W16(kMaxDifficultyVa, g_saved_values.max_difficulty);
    kernel::W16(kComStrengthVa, g_saved_values.com_strength);
    g_saved = false;
}

}  // namespace

void Apply(bool enabled) {
    g_enabled = enabled;
    if (!kernel::g_base) return;

    if (!g_enabled) {
        Restore();
        return;
    }

    if (!g_saved) {
        g_saved_values.unlock_flags = kernel::R32(kUnlockFlagsVa);
        g_saved_values.cheats = kernel::R16(kCheatsOnOffVa);
        g_saved_values.max_difficulty = kernel::R16(kMaxDifficultyVa);
        g_saved_values.com_strength = kernel::R16(kComStrengthVa);
        g_saved = true;
    }
    ForceMax();
}

}  // namespace br::cheats
