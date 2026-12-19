#ifndef INC_LIGHTING_GLSL
#define INC_LIGHTING_GLSL

uniform sampler2D lightmap;
uniform sampler2DShadow shadowtex0;
uniform vec3 shadowLightPosition;
uniform vec3 sunPosition;
uniform mat4 gbufferModelViewInverse;
uniform float rainStrength;

float skyAmount(vec2 lm) {
    return clamp((lm.y - 0.03125) * 1.0667, 0.0, 1.0);
}

float sunUp() {
    vec3 s = mat3(gbufferModelViewInverse) * normalize(sunPosition);
    return s.y;
}

float lightFade() {
    vec3 l = mat3(gbufferModelViewInverse) * normalize(shadowLightPosition);
    return smoothstep(0.02, 0.15, l.y);
}

float sampleShadow(vec3 sp) {
    if (sp.x <= 0.0 || sp.x >= 1.0 || sp.y <= 0.0 || sp.y >= 1.0 || sp.z >= 1.0) {
        return 1.0;
    }
#ifdef SHADOW_SOFT
    float px = 1.0 / float(shadowMapResolution);
    float s = 0.0;
    s += shadow2D(shadowtex0, sp + vec3(-px, -px, 0.0)).x;
    s += shadow2D(shadowtex0, sp + vec3( px, -px, 0.0)).x;
    s += shadow2D(shadowtex0, sp + vec3(-px,  px, 0.0)).x;
    s += shadow2D(shadowtex0, sp + vec3( px,  px, 0.0)).x;
    return s * 0.25;
#else
    return shadow2D(shadowtex0, sp).x;
#endif
}

vec3 shadeLight(vec3 albedo, vec2 lm, float shadow, float ndotl) {
    vec3 base = texture2D(lightmap, lm).rgb;
    float sky = skyAmount(lm);
    float day = mix(0.35, 1.0, smoothstep(-0.05, 0.15, sunUp()));
    float strength = sky * sky * day * lightFade() * (1.0 - rainStrength * 0.8);
    float direct = shadow * ndotl;
    float shade = mix(1.0, mix(1.0 - SHADOW_STRENGTH * 0.6, 1.07, direct), strength);
    vec3 warm = mix(vec3(1.0), vec3(1.06, 1.0, 0.9), direct * strength * SUN_WARMTH * smoothstep(0.0, 0.5, sunUp()));
    return albedo * base * shade * warm;
}

#endif
