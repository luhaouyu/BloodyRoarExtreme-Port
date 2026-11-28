#pragma once
#include <SDL3/SDL.h>
#include <cstdint>

namespace br::host {

void SetWindow(SDL_Window* win);
SDL_Window* Window();
void WindowPixels(int& w, int& h);

void SetForeground(bool fg);
bool Foreground();
void BumpSurfaceEpoch();
uint32_t SurfaceEpoch();

float DisplayAspect(float surface_aspect);
void RecordPresentedFrame(bool rendered);

}  // namespace br::host
