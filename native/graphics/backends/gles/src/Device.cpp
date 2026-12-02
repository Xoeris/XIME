#include <XIME/Graphics/Backends/GLES.hpp>
#include <XIME/Graphics/Device.hpp>

#include "Backends.hpp"

#include <set>

namespace XIME::Graphics::RHI {

namespace GLES {

    namespace {

        // Restores the bindings createImage and readImage touch.
        struct BindingScope {
            GLint texture = 0, framebuffer = 0, unpack = 4, pack = 4;
            BindingScope() {
                glGetIntegerv(GL_TEXTURE_BINDING_2D, &texture);
                glGetIntegerv(GL_FRAMEBUFFER_BINDING, &framebuffer);
                glGetIntegerv(GL_UNPACK_ALIGNMENT, &unpack);
                glGetIntegerv(GL_PACK_ALIGNMENT, &pack);
                glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
                glPixelStorei(GL_PACK_ALIGNMENT, 1);
            }
            ~BindingScope() {
                glBindTexture(GL_TEXTURE_2D, static_cast<GLuint>(texture));
                glBindFramebuffer(GL_FRAMEBUFFER, static_cast<GLuint>(framebuffer));
                glPixelStorei(GL_UNPACK_ALIGNMENT, unpack);
                glPixelStorei(GL_PACK_ALIGNMENT, pack);
            }
        };

        size_t byteSize(int width, int height) {
            return static_cast<size_t>(width) * static_cast<size_t>(height) * 4;
        }

        class GlesDevice final : public Device {
        public:
            explicit GlesDevice(Capabilities capabilities) : m_capabilities(std::move(capabilities)) {}

            ~GlesDevice() override {
                for (GLuint t : m_owned) glDeleteTextures(1, &t);
            }

            Capabilities const& capabilities() const noexcept override { return m_capabilities; }

            Image createImage(int width, int height, std::span<std::uint8_t const> pixels) override {
                int const max = m_capabilities.maxImageSize;
                if (width <= 0 || height <= 0 || width > max || height > max) return {};
                if (!pixels.empty() && pixels.size() != byteSize(width, height)) return {};

                BindingScope scope;
                while (glGetError() != GL_NO_ERROR) {} // so the check below reports only this allocation
                GLuint t = 0;
                glGenTextures(1, &t);
                glBindTexture(GL_TEXTURE_2D, t);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
                glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, width, height, 0, GL_RGBA, GL_UNSIGNED_BYTE,
                             pixels.empty() ? nullptr : pixels.data());
                if (t == 0 || glGetError() != GL_NO_ERROR) {
                    glDeleteTextures(1, &t);
                    return {};
                }
                m_owned.insert(t);
                return {t, width, height};
            }

            void destroyImage(Image image) override {
                GLuint t = RHI::GLES::texture(image);
                if (m_owned.erase(t) != 0) glDeleteTextures(1, &t);
            }

            bool readImage(Image image, std::span<std::uint8_t> out) override {
                if (!image || out.size() != byteSize(image.width, image.height)) return false;
                BindingScope scope;
                GLuint fbo = 0;
                glGenFramebuffers(1, &fbo);
                glBindFramebuffer(GL_FRAMEBUFFER, fbo);
                glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, RHI::GLES::texture(image), 0);
                bool const complete = glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE;
                if (complete) glReadPixels(0, 0, image.width, image.height, GL_RGBA, GL_UNSIGNED_BYTE, out.data());
                glDeleteFramebuffers(1, &fbo);
                return complete;
            }

        private:
            Capabilities m_capabilities;
            std::set<GLuint> m_owned;
        };

        std::string glText(GLenum name) {
            auto const* text = reinterpret_cast<char const*>(glGetString(name));
            return text ? text : "";
        }

    } // namespace

} // namespace GLES

    std::unique_ptr<Device> Detail::createGlesDevice(std::string* error) {
        Capabilities c;
        c.backend = Backend::OpenGLES;
        c.apiVersion = GLES::glText(GL_VERSION);
        if (c.apiVersion.empty()) {
            if (error) *error = "no current OpenGL ES context";
            return nullptr;
        }
        c.deviceName = GLES::glText(GL_RENDERER);
        glGetIntegerv(GL_MAX_TEXTURE_SIZE, &c.maxImageSize);
        return std::make_unique<GLES::GlesDevice>(std::move(c));
    }

} // namespace XIME::Graphics::RHI
