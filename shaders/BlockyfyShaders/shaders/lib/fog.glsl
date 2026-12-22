#ifndef INC_FOG_GLSL
#define INC_FOG_GLSL

uniform vec3 fogColor;
uniform float fogStart;
uniform float fogEnd;
uniform int isEyeInWater;

vec3 applyFog(vec3 color, vec3 viewPos) {
    float d = length(viewPos);
    float f = clamp((d - fogStart) / max(fogEnd - fogStart, 0.001), 0.0, 1.0);
    if (isEyeInWater == 0) {
        float haze = clamp(d / max(fogEnd, 1.0), 0.0, 1.0);
        color = mix(color, color * 0.85 + fogColor * 0.15, haze * DISTANCE_HAZE * 4.0 * (1.0 - f));
    }
    return mix(color, fogColor, f * f * (3.0 - 2.0 * f));
}

#endif
