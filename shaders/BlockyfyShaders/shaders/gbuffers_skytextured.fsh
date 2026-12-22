#version 120

uniform sampler2D gtexture;

varying vec2 texcoord;
varying vec4 glcolor;

void main() {
    gl_FragData[0] = texture2D(gtexture, texcoord) * glcolor;
}
