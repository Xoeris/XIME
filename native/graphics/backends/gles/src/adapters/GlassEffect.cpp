#include <XIME/Graphics/Backends/GLES.hpp>
#include <XIME/Shader/Blur/Glass.hpp>
#include <XIME/Shader/Blur/GlassEffect.hpp>

#include "Backends.hpp"

namespace XIME::Graphics::Blur {

    using XIME::Graphics::Image;
    namespace GLES = XIME::Graphics::RHI::GLES;

        class GlesGlassEffect final : public GlassEffect {
        public:
            Glass glass;

            Image blur(Image source) override {
                if (!source) return {};
                GLuint out = glass.process(XIME::Graphics::RHI::GLES::texture(source), source.width, source.height);
                return out ? Image{out, glass.getOutputWidth(), glass.getOutputHeight()} : Image{};
            }

            bool composite(Image blurred, Image target) override {
                if (!blurred || !target || blurred.handle == target.handle) return false;
                GLint framebuffer = 0, viewport[4] = {};
                glGetIntegerv(GL_FRAMEBUFFER_BINDING, &framebuffer);
                glGetIntegerv(GL_VIEWPORT, viewport);
                GLuint fbo = 0;
                glGenFramebuffers(1, &fbo);
                glBindFramebuffer(GL_FRAMEBUFFER, fbo);
                glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, XIME::Graphics::RHI::GLES::texture(target), 0);
                bool const complete = glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE;
                if (complete) {
                    glViewport(0, 0, target.width, target.height);
                    glass.renderCompositeFullscreen(target.width, target.height, XIME::Graphics::RHI::GLES::texture(blurred));
                }
                glBindFramebuffer(GL_FRAMEBUFFER, static_cast<GLuint>(framebuffer));
                glViewport(viewport[0], viewport[1], viewport[2], viewport[3]);
                glDeleteFramebuffers(1, &fbo);
                return complete;
            }
        };

} // namespace XIME::Graphics::Blur

namespace XIME::Graphics::RHI::Detail {

    std::unique_ptr<XIME::Graphics::Blur::GlassEffect> createGlesGlass(Device&, XIME::Graphics::Blur::GlassConfig const& config) {
        auto effect = std::make_unique<XIME::Graphics::Blur::GlesGlassEffect>();
        if (!effect->glass.init(config)) return nullptr;
        return effect;
    }

} // namespace XIME::Graphics::RHI::Detail
