#version 120

#include "/lib/lit.fsh.glsl"

uniform vec4 entityColor;

void main() {
    vec4 color = litColor();
    if (color.a < 0.1) {
        discard;
    }
    color.rgb = mix(color.rgb, entityColor.rgb, entityColor.a);
    color.rgb = applyFog(color.rgb, viewPos);
    gl_FragData[0] = color;
}
