#version 120

#include "/lib/lit.fsh.glsl"

void main() {
    vec4 color = litColor();
    if (color.a < 0.1) {
        discard;
    }
    color.rgb = applyFog(color.rgb, viewPos);
    gl_FragData[0] = color;
}
