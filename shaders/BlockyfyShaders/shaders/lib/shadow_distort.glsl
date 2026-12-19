#ifndef INC_SHADOW_DISTORT_GLSL
#define INC_SHADOW_DISTORT_GLSL

const float SHADOW_DISTORT = 0.85;

vec2 distortShadow(vec2 p) {
    float f = length(p) * SHADOW_DISTORT + (1.0 - SHADOW_DISTORT);
    return p / f;
}

#endif
