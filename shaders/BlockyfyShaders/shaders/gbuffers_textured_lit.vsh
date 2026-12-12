#version 120

#include "/lib/lit.vsh.glsl"

void main() {
    vec3 playerPos = (gbufferModelViewInverse * (gl_ModelViewMatrix * gl_Vertex)).xyz;
    litVertex(playerPos, false);
}
