#version 120

uniform float viewHeight;
uniform float viewWidth;
uniform mat4 gbufferModelView;
uniform mat4 gbufferProjectionInverse;
uniform vec3 fogColor;
uniform vec3 skyColor;

varying vec4 glcolor;
varying float starData;

float fogify(float x, float w) {
    return w / (x * x + w);
}

vec3 calcSkyColor(vec3 pos) {
    float upDot = dot(pos, gbufferModelView[1].xyz);
    vec3 top = skyColor * vec3(0.92, 0.97, 1.08);
    return mix(top, fogColor, fogify(max(upDot, 0.0), 0.22));
}

void main() {
    vec3 color;
    if (starData > 0.5) {
        color = glcolor.rgb;
    } else {
        vec4 pos = vec4(gl_FragCoord.xy / vec2(viewWidth, viewHeight) * 2.0 - 1.0, 1.0, 1.0);
        pos = gbufferProjectionInverse * pos;
        color = calcSkyColor(normalize(pos.xyz));
    }
    gl_FragData[0] = vec4(color, 1.0);
}
