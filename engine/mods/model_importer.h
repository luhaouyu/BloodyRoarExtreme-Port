#pragma once

#include <cstdint>
#include <string>
#include <vector>

namespace br::mods {

struct ImportOptions {
    std::string char_code;     // e.g. "ali", "yug", "bak"
    int costume_slot = 0;      // 0 = P1 (0000.dat), 1 = P2 (0100.dat), 2 = Both
    int rot_y_deg = 0;         // 0, 90, 180, 270
    int scale_pct = 100;       // 70..130%
    bool manual_rig = false;   // false = Auto-Rig (Beta), true = Manual Rig (use GLB skin/JOINTS_0/WEIGHTS_0)
};

struct ImportResult {
    bool ok = false;
    std::string message;
    uint32_t vertices = 0;
    uint32_t triangles = 0;
    uint32_t materials = 0;
    uint32_t bones_used = 0;
};

// Imports a .glb or .obj file, auto-scales & auto-rigs (weight-transfers) it onto the target
// Bloody Roar: Extreme human character skeleton from the mounted ISO, encodes textures to DXT1,
// and writes the modded .dat into <project_dir>/mods/chr/<char_code>/{0000,0100}.dat.
ImportResult ImportHumanModel(const std::string& model_path, const ImportOptions& opts);

// Removes custom human .dat mod(s) for a character (slot 0=0000, 1=0100, 2=both).
bool ResetHumanModel(const std::string& char_code, int costume_slot);

// Removes all files under <project_dir>/mods/chr/.
bool ResetAllHumanModels();

// Returns true if a custom human mod exists for char_code (slot 0=0000, 1=0100, 2=either).
bool HasHumanMod(const std::string& char_code, int costume_slot);

}  // namespace br::mods
