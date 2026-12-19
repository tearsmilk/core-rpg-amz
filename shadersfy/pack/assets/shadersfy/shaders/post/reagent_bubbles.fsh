#version 330
#extension GL_ARB_separate_shader_objects : require

uniform sampler2D InSampler;
uniform sampler2D OutlineSampler;

layout(std140) uniform SamplerInfo {
    vec2 OutSize;
    vec2 InSize;
};

layout(location = 0) in vec2 texCoord;

layout(location = 0) out vec4 fragColor;

float rb_hash(vec2 p) {
    return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453);
}

vec4 rb_layer(vec2 px, float cell, float t, float cycles, float seed) {
    vec2 q = px / cell;
    q.y -= t * cycles;
    vec2 id = floor(q);
    id.y = mod(id.y, cycles);
    vec2 f = fract(q);
    float r = rb_hash(id + seed);
    if (r > 0.22) {
        return vec4(0.0);
    }
    float r2 = rb_hash(id + seed + 17.3);
    float rad = 0.12 + 0.16 * r2;
    vec2 c = vec2(0.25 + 0.5 * rb_hash(id + seed + 5.1), 0.3 + 0.4 * rb_hash(id + seed + 9.7));
    c.x += 0.07 * sin(t * 6.2831853 * 2.0 + r * 40.0);
    vec2 d2 = f - c;
    float d = length(d2);
    if (d > rad) {
        return vec4(0.0);
    }
    float ring = smoothstep(rad - 0.06, rad - 0.01, d);
    float spot = 1.0 - smoothstep(0.0, rad * 0.35, length(d2 - vec2(-0.35, 0.35) * rad));
    vec3 lime = vec3(0.66, 1.0, 0.31);
    vec3 col = mix(lime * 0.9, lime, ring);
    col = mix(col, vec3(1.0), spot * 0.85);
    float a = 0.18 + 0.62 * ring + 0.5 * spot;
    return vec4(col, clamp(a, 0.0, 1.0));
}

void main() {
    vec4 base = texture(InSampler, texCoord);
    vec4 o = texture(OutlineSampler, texCoord);
    ivec3 code = ivec3(round(o.rgb * 255.0));
    if (o.a < 0.5 || code.r != 1) {
        fragColor = base;
        return;
    }
    float inten = float(code.g) / 255.0;
    float t = float(code.b) / 256.0;
    vec2 px = texCoord * OutSize;
    float unit = max(OutSize.y / 270.0, 1.0);
    vec4 b1 = rb_layer(px, 34.0 * unit, t, 3.0, 1.0);
    vec4 b2 = rb_layer(px, 22.0 * unit, t, 5.0, 31.0);
    vec4 bub = b1.a > b2.a ? b1 : b2;
    vec2 cc = texCoord - 0.5;
    float edge = smoothstep(0.18, 0.62, length(cc * vec2(OutSize.x / OutSize.y, 1.0)));
    float k = inten * mix(0.35, 1.0, edge);
    vec3 col = mix(base.rgb, vec3(0.55, 1.0, 0.25), 0.10 * inten * edge);
    col = mix(col, bub.rgb, bub.a * k);
    fragColor = vec4(col, base.a);
}
