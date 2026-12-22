#version 120

#include "/lib/lit.fsh.glsl"

uniform vec3 cameraPosition;
uniform vec3 skyColor;
uniform float frameTimeCounter;

varying float isWater;
varying vec3 worldNormal;

float waterHeight(vec2 p) {
    float t = frameTimeCounter;
    float h = sin(p.x * 1.3 + t * 1.6) * 0.5 + sin(p.y * 1.7 - t * 1.3) * 0.5;
    h += sin((p.x + p.y) * 2.9 + t * 2.1) * 0.25 + sin((p.x - p.y) * 3.7 - t * 1.7) * 0.2;
    return h;
}

void main() {
    if (isWater < 0.5) {
        vec4 color = litColor();
        if (color.a < 0.02) {
            discard;
        }
        color.rgb = applyFog(color.rgb, viewPos);
        gl_FragData[0] = color;
        return;
    }
    vec4 tex = texture2D(gtexture, texcoord) * glcolor;
    vec3 playerPos = (gbufferModelViewInverse * vec4(viewPos, 1.0)).xyz;
    vec3 world = playerPos + cameraPosition;
    vec3 n = normalize(worldNormal);
    if (n.y > 0.5) {
        float e = 0.08;
        float h = waterHeight(world.xz);
        float hx = waterHeight(world.xz + vec2(e, 0.0));
        float hz = waterHeight(world.xz + vec2(0.0, e));
        n = normalize(vec3((h - hx) / e * 0.035, 1.0, (h - hz) / e * 0.035));
    }
    vec3 dir = normalize(playerPos);
    float fres = pow(1.0 - clamp(dot(-dir, n), 0.0, 1.0), 4.0);
    float shadow = sampleShadow(shadowPos);
    vec3 color = shadeLight(tex.rgb * vec3(0.85, 0.95, 1.0), lmcoord, shadow, 1.0);
    float sky = skyAmount(lmcoord);
    vec3 refl = mix(fogColor, skyColor, 0.5) * texture2D(lightmap, lmcoord).rgb;
    color = mix(color, refl, fres * 0.6 * sky);
    float alpha = mix(WATER_ALPHA, 0.95, fres);
#ifdef WATER_SPECULAR
    vec3 l = normalize(mat3(gbufferModelViewInverse) * shadowLightPosition);
    float spec = pow(max(dot(reflect(dir, n), l), 0.0), 90.0) * shadow * lightFade() * sky * (1.0 - rainStrength);
    float day = smoothstep(0.0, 0.2, sunUp());
    color += vec3(1.0, 0.95, 0.85) * spec * mix(0.25, 1.6, day);
    alpha = min(1.0, alpha + spec);
#endif
    color = applyFog(color, viewPos);
    gl_FragData[0] = vec4(color, alpha);
}
