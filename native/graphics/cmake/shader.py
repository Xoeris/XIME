"""Turns one GLSL ES 1.00 fragment shader (the single source) into what a backend needs.

  shader.py gles   in.frag out.inc          a C++ raw string literal
  shader.py vulkan in.frag out.frag out.h   Vulkan GLSL and the matching push-constant struct
"""
import re
import sys

SIZES = {"float": (1, 4), "vec2": (2, 8), "vec4": (4, 16)}  # components, std430 alignment


def vulkan(source, name):
    samplers, members, struct, offset, pads = [], [], [], 0, 0

    def uniform(match):
        nonlocal offset, pads
        kind, ident = match.groups()
        if kind == "sampler2D":
            samplers.append(ident)
            return f"layout(set = 0, binding = {len(samplers) - 1}) uniform sampler2D {ident};\n"
        if kind not in SIZES:
            sys.exit(f"{name}: unsupported uniform type {kind}")
        count, align = SIZES[kind]
        aligned = (offset + align - 1) // align * align
        if aligned != offset:
            struct.append(f"    float pad{pads}[{(aligned - offset) // 4}];")
            pads += 1
        members.append(f"    layout(offset = {aligned}) {kind} {ident};")
        struct.append(f"    float {ident}{f'[{count}]' if count > 1 else ''};")
        offset = aligned + 4 * count
        return ""

    body = re.sub(r"uniform\s+(\w+)\s+(\w+)\s*;\n", uniform, source)
    body, found = re.subn(r"varying\s+(?:\w+p\s+)?vec2\s+v_texCoord\s*;", "layout(location = 0) in vec2 v_texCoord;", body)
    if found != 1 or not 1 <= len(samplers) <= 4 or offset > 128:  # 128: guaranteed push-constant size
        sys.exit(f"{name}: needs one v_texCoord, 1 to 4 samplers and at most 128 bytes of uniforms")
    block = "layout(push_constant) uniform Push {\n" + "\n".join(members) + "\n};\n" if members else ""
    glsl = ("#version 450\nlayout(location = 0) out vec4 xime_color;\n#define texture2D texture\n"
            "#define gl_FragColor xime_color\n" + block + body)
    camel = "".join(part.title() for part in name.split("_"))
    header = f"#pragma once\n\nstruct {camel}Push {{\n" + "\n".join(struct) + "\n};\n"
    if members:
        header += f'static_assert(sizeof({camel}Push) == {offset}, "layout");\n'
    return glsl, header


mode, source_path, *outputs = sys.argv[1:]
with open(source_path) as f:
    text = f.read().replace("\r\n", "\n")
if mode == "gles":
    results = ['R"glsl(\n' + text + ')glsl"\n']
else:
    results = vulkan(text, re.sub(r".*/|\..*", "", source_path))
for path, content in zip(outputs, results):
    with open(path, "w") as f:
        f.write(content)
