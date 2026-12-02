#pragma once

// Minimal OpenGL ES 2 helpers shared by NGPER, NGFG and the blur module.
#include <XIME/Graphics/Types.hpp>

#include <GLES2/gl2.h>

#include <format>
#include <string>
#include <string_view>

namespace XIME::Graphics::RHI::GLES {

    inline constexpr char const* kAttributePosition = "a_position";
    inline constexpr char const* kAttributeTexCoord = "a_texCoord";
    inline constexpr GLuint kVertexPosition = 0;
    inline constexpr GLuint kVertexTexCoord = 2;
    inline constexpr unsigned kVertexFlagPosition = 1u << kVertexPosition;
    inline constexpr unsigned kVertexFlagTexCoord = 1u << kVertexTexCoord;

    using XIME::Graphics::Color4F;

    void logMessage(bool isError, std::string_view message);

    template <class... Args>
    void logError(std::format_string<Args...> format, Args&&... args) {
        logMessage(true, std::format(format, std::forward<Args>(args)...));
    }

    template <class... Args>
    void logInfo(std::format_string<Args...> format, Args&&... args) {
        logMessage(false, std::format(format, std::forward<Args>(args)...));
    }

    /// A linked shader program. All calls need a current GL context, including destruction.
    class Program {
    public:
        Program() = default;
        ~Program();
        Program(Program const&) = delete;
        Program& operator=(Program const&) = delete;

        bool initWithVertexShaderByteArray(char const* vertexSource, char const* fragmentSource);
        void addAttribute(char const* name, GLuint location);
        bool link();
        void use() const;
        GLint getUniformLocationForName(char const* name) const;
        // Apply to the program currently in use.
        void setUniformLocationWith1i(GLint location, GLint v) const { glUniform1i(location, v); }
        void setUniformLocationWith1f(GLint location, GLfloat v) const { glUniform1f(location, v); }
        void setUniformLocationWith2f(GLint location, GLfloat x, GLfloat y) const { glUniform2f(location, x, y); }
        void setUniformLocationWith4f(GLint location, GLfloat x, GLfloat y, GLfloat z, GLfloat w) const {
            glUniform4f(location, x, y, z, w);
        }

        // nullptr when there is nothing to report.
        char const* vertexShaderLog() const { return m_vertexLog.empty() ? nullptr : m_vertexLog.c_str(); }
        char const* fragmentShaderLog() const { return m_fragmentLog.empty() ? nullptr : m_fragmentLog.c_str(); }
        char const* programLog() const { return m_programLog.empty() ? nullptr : m_programLog.c_str(); }

    private:
        GLuint m_program = 0;
        std::string m_vertexLog, m_fragmentLog, m_programLog;
    };

    inline void destroyProgram(Program*& program) {
        delete program;
        program = nullptr;
    }

    inline void useProgram(GLuint program) { glUseProgram(program); }

    /// Enables exactly the flagged attribute arrays among the position, color and texcoord slots.
    inline void enableVertexAttribs(unsigned flags) {
        for (GLuint i = 0; i <= kVertexTexCoord; ++i) {
            if (flags & (1u << i)) glEnableVertexAttribArray(i);
            else glDisableVertexAttribArray(i);
        }
    }

} // namespace XIME::Graphics::RHI::GLES

namespace XIME::Graphics {

    namespace GL = RHI::GLES; // the name before the move; see Migration-Compatibility.md

} // namespace XIME::Graphics
