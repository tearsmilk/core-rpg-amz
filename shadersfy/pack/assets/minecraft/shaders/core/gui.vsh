#version 330
#extension GL_ARB_separate_shader_objects : require

layout(std140) uniform DynamicTransforms {
    mat4 ModelViewMat;
    mat4 TextureMat;
    vec4 ColorModulator;
    vec3 ModelOffset;
};
layout(std140) uniform Projection {
    mat4 ProjMat;
};

layout(location = 0) in vec3 Position;
layout(location = 1) in vec4 Color;

layout(location = 0) out vec4 vertexColor;
layout(location = 1) flat out int sfKind;
layout(location = 2) out vec4 sfP0;
layout(location = 3) out vec4 sfP1;
layout(location = 4) out vec4 sfP2;
layout(location = 5) out vec4 sfP3;
layout(location = 6) out vec2 sfPos;
layout(location = 7) flat out float sfScreenW;

const float SF_TAB_PAD_X = 3.0;
const float SF_TAB_PAD_Y = 2.0;
const float SF_BOARD_PAD_X = 2.0;

int sf_kind(vec4 color, vec3 pos, float screenW) {
    ivec4 k = ivec4(round(color * 255.0));
    if (k.r == 0 && k.g == 0 && k.b == 0) {
        if (k.a == 128) {
            return 1;
        }
        if (k.a == 102 || k.a == 76) {
            return abs(pos.x - (screenW - 1.0)) < 0.6 || pos.x < screenW - 1.0 ? (k.a == 102 ? 3 : 4) : 0;
        }
    }
    if (k == ivec4(255, 255, 255, 32)) {
        return 2;
    }
    if (k == ivec4(255, 255, 255, 255)) {
        return 5;
    }
    return 0;
}

void main() {
    vec3 pos = Position;
    float screenW = 2.0 / ProjMat[0][0];
    int corner = gl_VertexIndex % 4;
    int kind = sf_kind(Color, Position, screenW);
    sfKind = kind;
    vec4 own = vec4(Position.xy, 0.0, 1.0);
    sfP0 = corner == 0 ? own : vec4(0.0);
    sfP1 = corner == 1 ? own : vec4(0.0);
    sfP2 = corner == 2 ? own : vec4(0.0);
    sfP3 = corner == 3 ? own : vec4(0.0);
    if (kind == 1) {
        pos.x += pos.x > screenW * 0.5 ? SF_TAB_PAD_X : -SF_TAB_PAD_X;
        int slot = int(round(pos.y)) % 9;
        if (slot == 0) {
            pos.y -= SF_TAB_PAD_Y;
        } else if (slot == 3) {
            pos.y += SF_TAB_PAD_Y;
        }
    } else if (kind == 3 || kind == 4) {
        if (pos.x < screenW - 1.5) {
            pos.x -= SF_BOARD_PAD_X;
        }
    }
    sfPos = pos.xy;
    sfScreenW = screenW;
    gl_Position = ProjMat * ModelViewMat * vec4(pos, 1.0);
    vertexColor = Color;
}
