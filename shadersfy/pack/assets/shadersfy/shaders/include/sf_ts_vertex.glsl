#ifndef SF_TS_VERTEX_GLSL
#define SF_TS_VERTEX_GLSL
#include <shadersfy:sf_ts_common.glsl>

layout(location = 4) flat out ivec4 tsCode;
layout(location = 5) out vec2 tsScreen;
layout(location = 6) out vec4 tsC0;
layout(location = 7) out vec4 tsC1;
layout(location = 8) out vec4 tsC2;
layout(location = 9) out vec4 tsC3;
layout(location = 10) out vec4 tsW;

void ts_plain(ivec4 code, vec4 color, vec4 light, inout vec4 outColor) {
    vec3 rgb = ts_world_color(code.x, code.y);
    outColor = vec4(code.w == 1 ? rgb * 0.25 : rgb, color.a) * light;
}

void ts_vertex(vec4 color, vec2 uv, vec4 light, inout vec4 outColor) {
    tsCode = ivec4(-1, 0, -1, 0);
    tsScreen = vec2(0.0);
    tsC0 = vec4(0.0);
    tsC1 = vec4(0.0);
    tsC2 = vec4(0.0);
    tsC3 = vec4(0.0);
    tsW = vec4(0.0);
    ivec4 code = ts_decode(color.rgb);
    if (code.x < 0) {
        return;
    }
#if !defined(IS_GUI) || defined(IS_GRAYSCALE)
    ts_plain(code, color, light, outColor);
#else
    if (ProjMat[2][3] != 0.0) {
        ts_plain(code, color, light, outColor);
        return;
    }
    tsCode = code;
    int corner = gl_VertexIndex % 4;
    vec2 ndc = gl_Position.xy / gl_Position.w;
    vec4 own = vec4(ndc, uv);
    if (corner == 0) {
        tsC0 = own;
        tsW.x = 1.0;
    } else if (corner == 1) {
        tsC1 = own;
        tsW.y = 1.0;
    } else if (corner == 2) {
        tsC2 = own;
        tsW.z = 1.0;
    } else {
        tsC3 = own;
        tsW.w = 1.0;
    }
    vec2 side = vec2(corner >= 2 ? 1.0 : -1.0, (corner == 1 || corner == 2) ? -1.0 : 1.0);
    gl_Position.xy += side * abs(vec2(ProjMat[0][0], ProjMat[1][1])) * ts_margin(code.x) * gl_Position.w;
    tsScreen = gl_Position.xy / gl_Position.w;
#endif
}

#endif
