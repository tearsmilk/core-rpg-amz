#version 120

#include "/lib/settings.glsl"
#include "/lib/waving.glsl"
#include "/lib/lit.vsh.glsl"

void main() {
    vec2 uv = (gl_TextureMatrix[0] * gl_MultiTexCoord0).xy;
    vec3 playerPos = (gbufferModelViewInverse * (gl_ModelViewMatrix * gl_Vertex)).xyz;
    playerPos = applyWaving(playerPos, uv);
    float id = mc_Entity.x;
    litVertex(playerPos, id == 10000.0 || id == 10003.0);
}
