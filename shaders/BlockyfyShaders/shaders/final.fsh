#version 120

#include "/lib/settings.glsl"

uniform sampler2D colortex0;

varying vec2 texcoord;

void main() {
    vec3 c = texture2D(colortex0, texcoord).rgb;
    float l = dot(c, vec3(0.2126, 0.7152, 0.0722));
    c = mix(vec3(l), c, SATURATION);
    c = (c - 0.5) * CONTRAST + 0.5;
    vec2 d = texcoord - 0.5;
    c *= 1.0 - VIGNETTE * dot(d, d) * 1.6;
    gl_FragColor = vec4(clamp(c, 0.0, 1.0), 1.0);
}
