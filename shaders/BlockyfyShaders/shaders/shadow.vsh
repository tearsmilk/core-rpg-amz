#version 120

#include "/lib/settings.glsl"
#include "/lib/shadow_distort.glsl"
#include "/lib/waving.glsl"

uniform mat4 shadowModelView;
uniform mat4 shadowModelViewInverse;

varying vec2 texcoord;
varying vec4 glcolor;

void main() {
    texcoord = (gl_TextureMatrix[0] * gl_MultiTexCoord0).xy;
    glcolor = gl_Color;
    vec3 playerPos = (shadowModelViewInverse * (gl_ModelViewMatrix * gl_Vertex)).xyz;
    playerPos = applyWaving(playerPos, texcoord);
    gl_Position = gl_ProjectionMatrix * (shadowModelView * vec4(playerPos, 1.0));
    gl_Position.xy = distortShadow(gl_Position.xy);
}
