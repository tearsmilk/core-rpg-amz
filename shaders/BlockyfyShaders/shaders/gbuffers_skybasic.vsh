#version 120

varying vec4 glcolor;
varying float starData;

void main() {
    gl_Position = ftransform();
    glcolor = gl_Color;
    starData = float(gl_Color.r == gl_Color.g && gl_Color.g == gl_Color.b && gl_Color.r > 0.0);
}
