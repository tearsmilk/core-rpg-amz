#ifndef INC_WAVING_GLSL
#define INC_WAVING_GLSL

attribute vec4 mc_Entity;
attribute vec4 mc_midTexCoord;

uniform float frameTimeCounter;
uniform vec3 cameraPosition;

vec3 waveOffset(vec3 world, float amount) {
    float t = frameTimeCounter * WAVING_SPEED;
    float a = sin(t * 1.7 + world.x * 0.63 + world.z * 0.31 + world.y * 0.2);
    float b = cos(t * 1.31 + world.z * 0.57 + world.x * 0.23);
    float gust = 0.65 + 0.35 * sin(t * 0.37 + world.x * 0.05 + world.z * 0.04);
    return vec3(a, 0.0, b) * amount * gust * WAVING_AMOUNT;
}

vec3 applyWaving(vec3 playerPos, vec2 uv) {
    float id = mc_Entity.x;
    vec3 world = playerPos + cameraPosition;
#ifdef WAVING_PLANTS
    if (id == 10000.0 && uv.y < mc_midTexCoord.y) {
        return playerPos + waveOffset(world, 0.07);
    }
    if (id == 10003.0) {
        return playerPos + waveOffset(world, 0.07);
    }
#endif
#ifdef WAVING_LEAVES
    if (id == 10001.0) {
        return playerPos + waveOffset(world, 0.025);
    }
#endif
    return playerPos;
}

#endif
