#version 330
#extension GL_ARB_separate_shader_objects : require

layout(std140) uniform DynamicTransforms {
    mat4 ModelViewMat;
    mat4 TextureMat;
    vec4 ColorModulator;
    vec3 ModelOffset;
};

layout(location = 0) in vec4 vertexColor;
layout(location = 1) flat in int sfKind;
layout(location = 2) in vec4 sfP0;
layout(location = 3) in vec4 sfP1;
layout(location = 4) in vec4 sfP2;
layout(location = 5) in vec4 sfP3;
layout(location = 6) in vec2 sfPos;

layout(location = 0) out vec4 fragColor;

const float SF_TAB_PAD_X = 3.0;
const float SF_TAB_PAD_Y = 2.0;
const float SF_BOARD_PAD_X = 2.0;
const float SF_RADIUS = 4.0;

const vec3 SF_TOP = vec3(0.118, 0.231, 0.165);
const vec3 SF_BOTTOM = vec3(0.071, 0.153, 0.110);
const vec3 SF_EDGE = vec3(0.420, 0.780, 0.470);
const vec3 SF_LINE = vec3(0.486, 0.988, 0.0);
const float SF_ALPHA = 0.80;

float sf_round_box(vec2 p, vec2 lo, vec2 hi, vec4 r) {
    vec2 c = (lo + hi) * 0.5;
    vec2 h = (hi - lo) * 0.5;
    vec2 q = p - c;
    float rad = q.x < 0.0 ? (q.y < 0.0 ? r.x : r.w) : (q.y < 0.0 ? r.y : r.z);
    vec2 d = abs(q) - h + rad;
    return min(max(d.x, d.y), 0.0) + length(max(d, 0.0)) - rad;
}

vec4 sf_panel(vec2 lo, vec2 hi, bool top, bool bottom, float spanTop, float spanBottom) {
    float aa = max(fwidth(sfPos.x), 0.0001);
    vec4 r = vec4(top ? SF_RADIUS : 0.0, top ? SF_RADIUS : 0.0, bottom ? SF_RADIUS : 0.0, bottom ? SF_RADIUS : 0.0);
    float d = sf_round_box(sfPos, lo, hi, r);
    float cover = clamp(0.5 - d / aa, 0.0, 1.0);
    if (cover <= 0.0) {
        discard;
    }
    vec2 elo = vec2(lo.x, top ? lo.y : lo.y - 64.0);
    vec2 ehi = vec2(hi.x, bottom ? hi.y : hi.y + 64.0);
    float edgeDist = -sf_round_box(sfPos, elo, ehi, r);
    float t = clamp((sfPos.y - spanTop) / max(spanBottom - spanTop, 1.0), 0.0, 1.0);
    vec3 col = mix(SF_TOP, SF_BOTTOM, t);
    col += SF_EDGE * exp(-max(sfPos.y - spanTop, 0.0) / 7.0) * 0.08;
    float alpha = SF_ALPHA;
    float edge = 1.0 - smoothstep(0.0, aa * 1.5 + 0.35, edgeDist - 0.5);
    col = mix(col, SF_EDGE, edge * 0.6);
    alpha = mix(alpha, 0.95, edge * 0.6);
    if (!top) {
        float side = min(sfPos.x - lo.x, hi.x - sfPos.x);
        float ly = abs(sfPos.y - lo.y - 0.5);
        float line = (1.0 - smoothstep(0.3, 0.8, ly)) * smoothstep(3.0, 12.0, side);
        col = mix(col, SF_LINE, line * 0.30);
        alpha = mix(alpha, 0.9, line * 0.25);
    }
    return vec4(col, alpha * cover);
}

void sf_take(vec4 p, inout vec2 lo, inout vec2 hi, inout int found) {
    if (p.w > 0.0001) {
        vec2 v = p.xy / p.w;
        lo = min(lo, v);
        hi = max(hi, v);
        found++;
    }
}

void main() {
    vec4 color = vertexColor;
    if (sfKind == 2) {
        discard;
    }
    vec2 lo = vec2(1e9);
    vec2 hi = vec2(-1e9);
    int found = 0;
    sf_take(sfP0, lo, hi, found);
    sf_take(sfP1, lo, hi, found);
    sf_take(sfP2, lo, hi, found);
    sf_take(sfP3, lo, hi, found);
    if (sfKind != 0 && found >= 2 && hi.x - lo.x > 0.5 && hi.y - lo.y > 0.5) {
        if (sfKind == 1) {
            int slot = int(round(lo.y)) % 9;
            bool first = slot == 0;
            bool last = slot == 2;
            lo.x -= SF_TAB_PAD_X;
            hi.x += SF_TAB_PAD_X;
            if (first) {
                lo.y -= SF_TAB_PAD_Y;
            }
            if (last) {
                hi.y += SF_TAB_PAD_Y;
            }
            color = sf_panel(lo, hi, first, last, 7.0, 230.0);
        } else {
            bool title = sfKind == 3;
            lo.x -= SF_BOARD_PAD_X;
            float top = title ? lo.y : lo.y - 9.0;
            color = sf_panel(lo, hi, title, !title, top, top + 130.0);
        }
        fragColor = color;
        return;
    }
    if (color.a == 0.0) {
        discard;
    }
    fragColor = color * ColorModulator;
}
