#pragma once
#include <mutex>

#include "gpu/state.h"

namespace d3d {

gpu::State& State();
std::recursive_mutex& Lock();
void PresentOverlay(uint32_t surf_hdr, uint32_t src_rect, uint32_t dst_rect);

}  // namespace d3d
