#pragma once

// OpenGL ES interop: share textures between the host renderer and XIME. Only for Backend::OpenGLES devices.
#include <XIME/Graphics/Types.hpp>

#include <GLES2/gl2.h>

namespace XIME::Graphics::RHI::GLES {

    /// Wraps a host-owned RGBA8 GL_TEXTURE_2D. The host keeps ownership.
    inline Image importTexture(GLuint texture, int width, int height) { return {texture, width, height}; }

    inline GLuint texture(Image image) { return static_cast<GLuint>(image.handle); }

} // namespace XIME::Graphics::RHI::GLES

namespace XIME::Graphics {

    namespace GLES = RHI::GLES; // the name before the move; see Migration-Compatibility.md

} // namespace XIME::Graphics
