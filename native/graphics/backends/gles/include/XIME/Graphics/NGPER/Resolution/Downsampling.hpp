#pragma once

#include <XIME/Export.hpp>
#include <XIME/Graphics/NGPER/Configs.hpp>
#include <XIME/Graphics/NGPER/Runtime/GPUAcceleration.hpp>

namespace XIME::Graphics::NGPER::Resolution {

    /**
     * XIME.Graphics.NGPER.Resolution.Downsampling
     *
     * 13-tap anti-aliased tent/box downsampler with optional Karis luma weighting.
     */
    class XIME_DLL Downsampling {
    public:
        Downsampling() = default;
        ~Downsampling();

        Downsampling(Downsampling const&) = delete;
        Downsampling& operator=(Downsampling const&) = delete;

        bool init(DownsamplingConfig const& config = {});
        void shutdown();
        bool isInitialized() const noexcept { return m_program != nullptr; }

        void setConfig(DownsamplingConfig const& config);
        DownsamplingConfig const& getConfig() const noexcept { return m_config; }

        /// Downsample sourceTexture into an internal RenderTarget and return its texture handle.
        GLuint process(GLuint sourceTexture, int sourceWidth, int sourceHeight);

        /// Downsample sourceTexture directly into a specific target resolution.
        GLuint processToSize(GLuint sourceTexture, int sourceWidth, int sourceHeight, int dstWidth, int dstHeight);

        Runtime::RenderTarget const& getOutputTarget() const noexcept { return m_target; }

    private:
        DownsamplingConfig m_config;
        XIME::Graphics::RHI::GLES::Program* m_program = nullptr;
        GLint m_texelSizeLoc = -1;
        GLint m_karisLoc = -1;
        Runtime::RenderTarget m_target;
    };

} // namespace XIME::Graphics::NGPER::Resolution
