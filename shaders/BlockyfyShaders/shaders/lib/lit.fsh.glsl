#ifndef INC_LIT_FSH_GLSL
#define INC_LIT_FSH_GLSL

#include "/lib/settings.glsl"
#include "/lib/lighting.glsl"
#include "/lib/fog.glsl"

uniform sampler2D gtexture;

varying vec2 texcoord;
varying vec2 lmcoord;
varying vec4 glcolor;
varying vec3 viewPos;
varying vec3 shadowPos;
varying float ndotl;

vec4 litColor() {
    vec4 color = texture2D(gtexture, texcoord) * glcolor;
    float shadow = ndotl > 0.0 ? sampleShadow(shadowPos) : 0.0;
    color.rgb = shadeLight(color.rgb, lmcoord, shadow, ndotl);
    return color;
}

#endif
