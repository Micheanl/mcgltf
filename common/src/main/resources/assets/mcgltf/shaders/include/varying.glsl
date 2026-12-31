#ifdef EXPLICIT_LOCATIONS
#define SLOT(index) layout(location = index)
#else
#define SLOT(index)
#endif
#ifdef VERTEX_STAGE
#define LINK out
#else
#define LINK in
#endif

SLOT(0) LINK vec4 vertexColor;
#ifdef PHYSICAL
const int FACTOR_COUNT = 14;
const int CHANNEL_COUNT = 23;
const int CHANNEL_SIZE = 3;
const int SKY_SIZE = 8;
SLOT(1) LINK vec4 uvPairs[4];
SLOT(5) LINK vec4 overlayColor;
SLOT(6) LINK mat3 objectFromView;
SLOT(9) LINK vec4 viewTangent;
SLOT(10) LINK vec3 viewNormal;
SLOT(11) flat LINK ivec4 illumination;
SLOT(12) flat LINK vec4 lightCoord;
SLOT(13) LINK vec3 gridPosition;
SLOT(14) LINK vec3 modelPosition;
SLOT(15) LINK vec3 viewPosition;
#else
SLOT(1) LINK vec3 texCoord;
SLOT(2) LINK vec3 transmissionCoord;
SLOT(3) flat LINK vec4 coverage;

#ifndef OIT_ALPHA_ONLY
SLOT(4) LINK vec2 fogDistance;
SLOT(5) LINK vec4 overlayColor;
SLOT(6) LINK vec2 faceLight;
SLOT(7) flat LINK vec4 lightCoord;
SLOT(8) LINK vec3 emissionCoord;
SLOT(9) LINK vec3 occlusionCoord;
SLOT(10) flat LINK vec4 emission;
SLOT(11) flat LINK ivec4 illumination;
SLOT(12) LINK vec3 gridPosition;
SLOT(13) LINK vec3 modelPosition;
SLOT(14) LINK vec3 modelNormal;
#ifndef OIT
SLOT(15) LINK vec4 coveragePosition;
#endif
#endif
#endif

#ifndef OIT_ALPHA_ONLY
uniform sampler2D Sampler5;
const int LIGHTS = 1;
const int LIGHT_STRIDE = 4;
#endif
