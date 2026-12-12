#ifndef INC_SETTINGS_GLSL
#define INC_SETTINGS_GLSL

#define SHADOW_STRENGTH 0.55 // [0.35 0.45 0.55 0.65 0.75]
#define SHADOW_SOFT
#define WAVING_PLANTS
#define WAVING_LEAVES
#define WAVING_SPEED 1.0 // [0.5 0.75 1.0 1.25 1.5]
#define WAVING_AMOUNT 1.0 // [0.5 0.75 1.0 1.5 2.0]
#define SUN_WARMTH 1.0 // [0.0 0.5 1.0 1.5]
#define WATER_ALPHA 0.72 // [0.55 0.65 0.72 0.8 0.9]
#define WATER_SPECULAR
#define SATURATION 1.12 // [1.0 1.05 1.12 1.2 1.3]
#define CONTRAST 1.06 // [1.0 1.03 1.06 1.1 1.15]
#define VIGNETTE 0.25 // [0.0 0.15 0.25 0.35 0.5]
#define DISTANCE_HAZE 0.15 // [0.0 0.1 0.15 0.25]

const int shadowMapResolution = 1024; // [512 1024 1536 2048]
const float shadowDistance = 80.0; // [48.0 64.0 80.0 96.0 128.0]
const bool shadowHardwareFiltering = true;
const float sunPathRotation = -25.0; // [-40.0 -30.0 -25.0 -15.0 0.0 15.0 25.0]
const float ambientOcclusionLevel = 1.0;

#endif
