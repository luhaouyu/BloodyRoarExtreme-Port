#include "core/cheats.h"

#include <atomic>
#include <cstdint>

#include "cpu/x86_context.h"
#include "kernel/kernel.h"

namespace br::cheats {

namespace {

// Bloody Roar: Extreme (USA, Title ID 0x48550001) fighter struct layout:
//  - offset +0x000 (u8):  0x05 identifies Player 1's active fighter object (verified from NTSC trainer BROAR.ETM)
//  - offset +0x240 (u32): damage taken (0 = 100% full health, increases on hit)
//  - offset +0x260 (u32): Beast Gauge / Mana (0 = empty, 0x3BFF = full max gauge)
constexpr uint8_t kPlayer1FighterTag = 0x05u;
constexpr uint32_t kFighterDamageOffset = 0x240u;
constexpr uint32_t kFighterBeastGaugeOffset = 0x260u;
constexpr uint32_t kMaxBeastGauge = 0x3BFFu;

// Guest RAM bounds for Xbox 64MB memory map
constexpr uint32_t kMinGuestVa = 0x00010000u;
constexpr uint32_t kMaxGuestVa = 0x03FFF000u;

std::atomic<bool> g_unlimited_health{false};
std::atomic<bool> g_unlimited_mana{false};
std::atomic<uint32_t> g_p1_fighter_va{0};

inline bool IsPlausibleFighterVa(uint32_t va) {
    return va >= kMinGuestVa && va <= kMaxGuestVa && (va & 3u) == 0u;
}

inline bool IsP1Fighter(uint8_t* base, uint32_t va) {
    if (!base || !IsPlausibleFighterVa(va)) return false;
    return base[va] == kPlayer1FighterTag;
}

inline uint32_t ReadU32(uint8_t* base, uint32_t va) {
    return *reinterpret_cast<const uint32_t*>(base + va);
}

inline void WriteU32(uint8_t* base, uint32_t va, uint32_t val) {
    *reinterpret_cast<uint32_t*>(base + va) = val;
}

inline void ApplyGaugeIfPlausible(uint8_t* base, uint32_t fighter_va) {
    uint32_t cur = ReadU32(base, fighter_va + kFighterBeastGaugeOffset);
    if (cur <= 0x4000u) {
        WriteU32(base, fighter_va + kFighterBeastGaugeOffset, kMaxBeastGauge);
    }
}

}  // namespace

void Configure(bool unlimited_health, bool unlimited_mana) {
    g_unlimited_health.store(unlimited_health, std::memory_order_release);
    g_unlimited_mana.store(unlimited_mana, std::memory_order_release);
    Tick();
}

void Tick() {
    const bool inf_hp = g_unlimited_health.load(std::memory_order_acquire);
    const bool inf_mana = g_unlimited_mana.load(std::memory_order_acquire);
    if (!inf_hp && !inf_mana) return;

    uint8_t* base = kernel::g_base;
    uint32_t va = g_p1_fighter_va.load(std::memory_order_acquire);
    if (!IsP1Fighter(base, va)) return;

    if (inf_hp) {
        WriteU32(base, va + kFighterDamageOffset, 0u);
    }
    if (inf_mana) {
        ApplyGaugeIfPlausible(base, va);
    }
}

}  // namespace br::cheats

// Recompiler hook invoked before the three verified fighter health writes (0x4EEF0, 0x4F430, 0x4F4CB).
// Returns true to suppress damage writes to Player 1 when Unlimited Health is enabled.
extern "C" bool br_cheat_on_health_write(X86Context& /*ctx*/, uint8_t* base, uint32_t fighter_va) {
    if (!br::cheats::IsP1Fighter(base, fighter_va)) return false;

    br::cheats::g_p1_fighter_va.store(fighter_va, std::memory_order_release);

    if (br::cheats::g_unlimited_mana.load(std::memory_order_acquire)) {
        br::cheats::ApplyGaugeIfPlausible(base, fighter_va);
    }
    if (br::cheats::g_unlimited_health.load(std::memory_order_acquire)) {
        br::cheats::WriteU32(base, fighter_va + br::cheats::kFighterDamageOffset, 0u);
        return true;
    }
    return false;
}

// Recompiler hook invoked on Beast Gauge ([reg + 0x260]) accesses inside the fighter module.
extern "C" void br_cheat_on_fighter_gauge(X86Context& /*ctx*/, uint8_t* base, uint32_t fighter_va) {
    if (!br::cheats::IsP1Fighter(base, fighter_va)) return;

    uint32_t dmg = br::cheats::ReadU32(base, fighter_va + br::cheats::kFighterDamageOffset);
    uint32_t gauge = br::cheats::ReadU32(base, fighter_va + br::cheats::kFighterBeastGaugeOffset);
    if (dmg > 0x10000u || gauge > 0x4000u) return;

    br::cheats::g_p1_fighter_va.store(fighter_va, std::memory_order_release);

    if (br::cheats::g_unlimited_mana.load(std::memory_order_acquire)) {
        br::cheats::WriteU32(base, fighter_va + br::cheats::kFighterBeastGaugeOffset, br::cheats::kMaxBeastGauge);
    }
    if (br::cheats::g_unlimited_health.load(std::memory_order_acquire)) {
        br::cheats::WriteU32(base, fighter_va + br::cheats::kFighterDamageOffset, 0u);
    }
}
