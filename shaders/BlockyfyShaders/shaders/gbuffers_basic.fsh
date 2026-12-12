#version 120

#include "/lib/settings.glsl"
#include "/lib/fog.glsl"

uniform sampler2D lightmap;

varying vec2 lmcoord;
varying vec4 glcolor;
varying vec3 viewPos;

void main() {
    vec4 color = glcolor;
    color.rgb *= texture2D(lightmap, lmcoord).rgb;
    color.rgb = applyFog(color.rgb, viewPos);
    gl_FragData[0] = color;
}
