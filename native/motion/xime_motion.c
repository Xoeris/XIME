/* XIME's frame interpolation for desktop apps: the Lucine matcher behind a plain C interface. */
#include "../../android/XIME.Core/src/main/cpp/lucine-motion.h"

#ifdef _WIN32
#define XIME_EXPORT __declspec(dllexport)
#else
#define XIME_EXPORT __attribute__((visibility("default")))
#endif

/* Not thread safe: one compute and the meshes that use it must stay together. */
XIME_EXPORT void xime_motion_compute(const unsigned short *prev, const unsigned short *curr, int width, int height) {
    lucineCompute(prev, curr, width, height);
}

XIME_EXPORT void xime_motion_mesh(int mesh_width, int mesh_height, float width, float height, float alpha,
                                  float direction, float *verts) {
    lucineMesh(mesh_width, mesh_height, width, height, alpha, direction, verts);
}
