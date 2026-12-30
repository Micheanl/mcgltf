#ifdef EXPLICIT_LOCATIONS
#define SLOT(index) layout(location = index)
#else
#define SLOT(index)
#endif

SLOT(0) in vec3 Position;
SLOT(1) in vec4 Color;
SLOT(2) in vec2 UV0;
SLOT(3) in ivec2 UV1;
SLOT(4) in ivec2 UV2;
SLOT(5) in vec3 Normal;

#ifdef SINGLE_FOG_DISTANCE
uniform mat4 ProjMat;
uniform mat4 ModelViewMat;
uniform vec3 Light0_Direction;
uniform vec3 Light1_Direction;
uniform int FogShape;
out float vertexDistance;
#else
SLOT(0) out float sphericalVertexDistance;
SLOT(1) out float cylindricalVertexDistance;
#endif

#ifdef PER_FACE_LIGHTING
SLOT(2) out vec4 vertexPerFaceColorBack;
SLOT(3) out vec4 vertexPerFaceColorFront;
#else
SLOT(2) out vec4 vertexColor;
#endif

#ifndef EMISSIVE
SLOT(4) out vec4 lightMapColor;
#ifndef OIT_ALPHA_ONLY
uniform sampler2D Sampler2;
#endif
#endif
#ifndef NO_OVERLAY
SLOT(5) out vec4 overlayColor;
#ifndef OIT_ALPHA_ONLY
uniform sampler2D Sampler1;
#endif
#endif
SLOT(6) out vec2 texCoord0;

void main() {
    vec3 point = Position;
    vec3 normal = Normal;
    ivec2 light = UV2;
    vec2 uv = UV0;
    deform(point, normal, uv, light);
    gl_Position = ProjMat * (ModelViewMat * vec4(point, 1.0));
    texCoord0 = uv;

#ifdef SINGLE_FOG_DISTANCE
    vertexDistance = fog_distance(point, FogShape);
#else
    cylindricalVertexDistance = fog_cylindrical_distance(point);
    sphericalVertexDistance = fog_spherical_distance(point);
#endif

#ifdef PER_FACE_LIGHTING
    vec2 incoming = minecraft_compute_light(Light0_Direction, Light1_Direction, normal);
    vertexPerFaceColorFront = minecraft_mix_light_separate(incoming, Color);
    vertexPerFaceColorBack = minecraft_mix_light_separate(-incoming, Color);
#elif defined(NO_CARDINAL_LIGHTING)
    vertexColor = Color;
#else
    vertexColor = minecraft_mix_light(Light0_Direction, Light1_Direction, normal, Color);
#endif

#ifndef OIT_ALPHA_ONLY
#ifndef NO_OVERLAY
    overlayColor = texelFetch(Sampler1, UV1, 0);
#endif
#ifndef EMISSIVE
#ifdef FILTERED_LIGHTMAP
    lightMapColor = sample_lightmap(Sampler2, light);
#else
    lightMapColor = texelFetch(Sampler2, light / 16, 0);
#endif
#endif
#endif
}
