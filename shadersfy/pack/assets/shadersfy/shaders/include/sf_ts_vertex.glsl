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
#if !defined(IS_GUI)
    ts_plain(code, color, light, outColor);
#else
    if (ProjMat[2][3] != 0.0) {
        ts_plain(code, color, light, outColor);
        return;
    }
    if (code.x == 61) {
        float h = -2.0 / ProjMat[1][1];
        float w = 2.0 / ProjMat[0][0];
        vec2 nd = gl_Position.xy / gl_Position.w;
        float x = (nd.x + 1.0) * w * 0.5;
        float y = (1.0 - nd.y) * h * 0.5;
        float k = floor((y - 3.0 + 9.5) / 19.0);
        float rel = y - 3.0 - 19.0 * k;
        float sc = 1.5;
        float nx = w * 0.5 + (x - w * 0.5) * sc;
        float ny = h - 64.5 + rel * sc;
        gl_Position.x = (nx * 2.0 / w - 1.0) * gl_Position.w;
        gl_Position.y = (1.0 - ny * 2.0 / h) * gl_Position.w;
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
    tsScreen = ndc;
#endif
}

#endif
