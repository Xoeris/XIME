#include <XIME/Graphics/GL.hpp>

#include <cstdio>
#ifdef __ANDROID__
#include <android/log.h>
#endif

namespace XIME::Graphics::RHI::GLES {

    namespace {

        GLuint compile(GLenum type, char const* source, std::string& log) {
            GLuint shader = glCreateShader(type);
            if (shader == 0) return 0;
            glShaderSource(shader, 1, &source, nullptr);
            glCompileShader(shader);
            GLint ok = GL_FALSE;
            glGetShaderiv(shader, GL_COMPILE_STATUS, &ok);
            if (ok) return shader;
            char buffer[2048] = {};
            glGetShaderInfoLog(shader, sizeof(buffer), nullptr, buffer);
            log = buffer;
            glDeleteShader(shader);
            return 0;
        }

    } // namespace

    void logMessage(bool isError, std::string_view message) {
#ifdef __ANDROID__
        __android_log_print(isError ? ANDROID_LOG_ERROR : ANDROID_LOG_INFO, "XIME", "%.*s",
                            static_cast<int>(message.size()), message.data());
#endif
        std::fprintf(isError ? stderr : stdout, "%.*s\n", static_cast<int>(message.size()), message.data());
    }

    Program::~Program() {
        if (m_program != 0) glDeleteProgram(m_program);
    }

    bool Program::initWithVertexShaderByteArray(char const* vertexSource, char const* fragmentSource) {
        GLuint vertex = compile(GL_VERTEX_SHADER, vertexSource, m_vertexLog);
        GLuint fragment = compile(GL_FRAGMENT_SHADER, fragmentSource, m_fragmentLog);
        if (vertex != 0 && fragment != 0) {
            m_program = glCreateProgram();
            if (m_program != 0) {
                glAttachShader(m_program, vertex);
                glAttachShader(m_program, fragment);
            }
        }
        // Attached shaders are freed together with the program.
        if (vertex != 0) glDeleteShader(vertex);
        if (fragment != 0) glDeleteShader(fragment);
        return m_program != 0;
    }

    void Program::addAttribute(char const* name, GLuint location) {
        glBindAttribLocation(m_program, location, name);
    }

    bool Program::link() {
        glLinkProgram(m_program);
        GLint ok = GL_FALSE;
        glGetProgramiv(m_program, GL_LINK_STATUS, &ok);
        if (ok) return true;
        char buffer[2048] = {};
        glGetProgramInfoLog(m_program, sizeof(buffer), nullptr, buffer);
        m_programLog = buffer;
        return false;
    }

    void Program::use() const { glUseProgram(m_program); }

    GLint Program::getUniformLocationForName(char const* name) const {
        return glGetUniformLocation(m_program, name);
    }

} // namespace XIME::Graphics::RHI::GLES
