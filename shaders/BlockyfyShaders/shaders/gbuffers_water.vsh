#version 120

#include "/lib/settings.glsl"
#include "/lib/waving.glsl"
#include "/lib/lit.vsh.glsl"

varying float isWater;
varying vec3 worldNormal;

void main() {
    vec3 playerPos = (gbufferModelViewInverse * (gl_ModelViewMatrix * gl_Vertex)).xyz;
    isWater = mc_Entity.x == 10002.0 ? 1.0 : 0.0;
    litVertex(playerPos, false);
    worldNormal = normalize(mat3(gbufferModelViewInverse) * (gl_NormalMatrix * gl_Normal));
}
