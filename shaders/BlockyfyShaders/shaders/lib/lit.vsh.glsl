#ifndef INC_LIT_VSH_GLSL
#define INC_LIT_VSH_GLSL

#include "/lib/settings.glsl"
#include "/lib/shadow_distort.glsl"

uniform mat4 gbufferModelView;
uniform mat4 gbufferModelViewInverse;
uniform mat4 shadowModelView;
uniform mat4 shadowProjection;
uniform vec3 shadowLightPosition;

varying vec2 texcoord;
varying vec2 lmcoord;
varying vec4 glcolor;
varying vec3 viewPos;
varying vec3 shadowPos;
varying float ndotl;

void litVertex(vec3 playerPos, bool flatShade) {
    texcoord = (gl_TextureMatrix[0] * gl_MultiTexCoord0).xy;
    lmcoord = (gl_TextureMatrix[1] * gl_MultiTexCoord1).xy;
    glcolor = gl_Color;
    vec4 vp = gbufferModelView * vec4(playerPos, 1.0);
    viewPos = vp.xyz;
    gl_Position = gl_ProjectionMatrix * vp;
    vec3 normal = normalize(gl_NormalMatrix * gl_Normal);
    vec3 light = normalize(shadowLightPosition);
    float nl = dot(normal, light);
    ndotl = flatShade ? 1.0 : clamp(nl * 1.4, 0.0, 1.0);
    vec3 worldNormal = mat3(gbufferModelViewInverse) * normal;
    float bias = flatShade ? 0.05 : 0.03 + 0.08 * (1.0 - clamp(nl, 0.0, 1.0));
    vec3 biased = playerPos + worldNormal * bias;
    vec4 sp = shadowProjection * (shadowModelView * vec4(biased, 1.0));
    sp.xy = distortShadow(sp.xy);
    shadowPos = sp.xyz * 0.5 + 0.5;
    shadowPos.z -= 0.0005;
}

#endif
