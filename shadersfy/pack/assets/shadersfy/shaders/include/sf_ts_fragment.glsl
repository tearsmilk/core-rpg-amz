#ifndef SF_TS_FRAGMENT_GLSL
#define SF_TS_FRAGMENT_GLSL
#include <shadersfy:sf_ts_effects.glsl>

layout(location = 4) flat in ivec4 tsCode;
layout(location = 5) in vec2 tsScreen;
layout(location = 6) in vec4 tsC0;
layout(location = 7) in vec4 tsC1;
layout(location = 8) in vec4 tsC2;
layout(location = 9) in vec4 tsC3;
layout(location = 10) in vec4 tsW;

void ts_corner(vec4 c, float w, inout vec4 lo, inout vec4 hi, inout int n) {
    if (w > 0.0001) {
        vec4 v = c / w;
        lo = min(lo, v);
        hi = max(hi, v);
        n++;
    }
}

vec4 ts_fragment(vec4 color, vec4 vertexColor, vec4 modulator) {
    if (tsCode.x < 0) {
        return color;
    }
    vec4 lo = vec4(1e9);
    vec4 hi = vec4(-1e9);
    int n = 0;
    ts_corner(tsC0, tsW.x, lo, hi, n);
    ts_corner(tsC1, tsW.y, lo, hi, n);
    ts_corner(tsC2, tsW.z, lo, hi, n);
    ts_corner(tsC3, tsW.w, lo, hi, n);
    if (n < 2 || hi.x - lo.x <= 0.0 || hi.y - lo.y <= 0.0) {
        return color;
    }
    tsAtlas = vec2(textureSize(Sampler0, 0));
    tsT = GameTime;
    tsSec = GameTime * 1200.0;
    tsIsShadow = tsCode.w == 1;
    tsIndex = float(tsCode.z);
    tsFill = vertexColor;
    tsBack = vec4(0.0);
    tsTop = vec4(0.0);
    tsLookup = true;
    vec2 size = max(hi.xy - lo.xy, vec2(1e-6));
    tsUvMin = lo.zw;
    tsUvMax = hi.zw;
    tsUvMid = 0.5 * (tsUvMin + tsUvMax);
    tsSize = (tsUvMax - tsUvMin) * tsAtlas;
    tsLocal = vec2((tsScreen.x - lo.x) / size.x, (hi.y - tsScreen.y) / size.y);
    tsUv = tsUvMin + tsLocal * (tsUvMax - tsUvMin);
    vec2 scale = tsSize / size;
    tsPos = vec2(tsScreen.x, -tsScreen.y) * scale;
    tsChar = vec2(0.5 * (lo.x + hi.x), -0.5 * (lo.y + hi.y)) * scale;
    if (tsIsShadow) {
        tsPos -= vec2(1.0);
        tsChar -= vec2(1.0);
    }
    int effect = tsCode.x;
    int palette = tsCode.y;
    vec3 tone = TS_PALETTE[palette];
    ts_apply(effect, tone);
    if (palette > 0 && TS_OWN[effect]) {
        ts_tint(tone);
    }
    vec4 glyph = tsLookup && !ts_outside(tsUv) ? texture(Sampler0, tsUv) : vec4(0.0);
    vec4 result = mix(vec4(tsBack.rgb, tsBack.a * tsFill.a), glyph * tsFill, glyph.a);
    result.rgb = mix(result.rgb, tsTop.rgb, tsTop.a);
    result.a = max(result.a, tsTop.a * tsFill.a);
    return result * modulator;
}

#endif
