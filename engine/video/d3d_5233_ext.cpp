// XDK 5233 D3D8 extensions not present in the SDK's 5849 d3d8.cpp:
// - D3DDevice_SetRenderState_ZBias (0x0ED770)
// - D3DDevice_UpdateOverlay (0x0F01A0)
// - OutputDebugStringA (0x0DDAE0, uses int 0x2d + int3 skip slot)
#include "core/log.h"
#include "gpu/state.h"
#include "xdk/d3d8.h"
#include "xdk/hle.h"

using namespace kernel;

#if HAS_D3DDevice_SetRenderState_ZBias
HLE_STDCALL(D3DDevice_SetRenderState_ZBias, 1) {
    std::lock_guard<std::recursive_mutex> lock(d3d::Lock());
    d3d::State().rs[gpu::kRsZBias] = a[0];
    W32(SYM(D3D_RenderState) + gpu::kRsZBias * 4, a[0]);
    return 0;
}
#endif

#if HAS_D3DDevice_UpdateOverlay
// void D3DDevice_UpdateOverlay(pSurface, pSrc, pDst, bEnableColorKey, ColorKey)
HLE_STDCALL(D3DDevice_UpdateOverlay, 5) {
    static uint32_t ov_count = 0;
    if (++ov_count <= 2 || (ov_count % 90) == 0) {
        LOGI("d3d5233: UpdateOverlay #%u surf=%08X", ov_count, a[0]);
    }
    d3d::PresentOverlay(a[0], a[1], a[2]);
    return 0;
}
#endif

#if HAS_OutputDebugStringA
HLE_STDCALL(OutputDebugStringA, 1) {
    if (a[0]) {
        std::string msg = ReadCString(a[0]);
        while (!msg.empty() && (msg.back() == '\n' || msg.back() == '\r')) msg.pop_back();
        if (!msg.empty()) LOGI("[game] %s", msg.c_str());
    }
    return 0;
}
#endif
