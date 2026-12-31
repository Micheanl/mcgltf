SLOT(0) in vec3 Position;
SLOT(1) in vec4 Color;
SLOT(2) in vec2 UV0;
SLOT(3) in ivec2 UV1;
SLOT(4) in ivec2 UV2;
SLOT(5) in vec3 Normal;

#ifdef SINGLE_FOG_DISTANCE
uniform mat4 ProjMat;
uniform mat4 ModelViewMat;
#ifndef PHYSICAL
uniform vec3 Light0_Direction;
uniform vec3 Light1_Direction;
#endif
uniform int FogShape;
#endif
#if !defined(NO_OVERLAY) && !defined(OIT_ALPHA_ONLY)
uniform sampler2D Sampler1;
#endif

int elementIndex(ivec2 halves) {
    return (halves.x & 65535) | ((halves.y & 65535) << 16);
}

void main() {
    ivec4 shape = ivec4(readData(Sampler4, 0));
    vec3 point = Position;
    vec3 normal = Normal;
    ivec2 address = ivec2(elementIndex(UV1), elementIndex(UV2));
    bool stroke = (shape.w & STROKE) != 0;
    int corner = address.y & 3;
    if (stroke) address.y /= 4;
#ifdef EXPLICIT_LOCATIONS
    address.y += gl_InstanceIndex;
#else
    address.y += gl_InstanceID;
#endif
    deform(shape, address, point, normal);
    mat4 view = readMatrix(Sampler4, VIEW_MATRIX);
    vec4 transformed = view * vec4(point, 1.0);
#ifndef PHYSICAL
    if (stroke) transformed.xy += strokeOffset(shape, address, corner, view, transformed.xy);
#endif
    gl_Position = ProjMat * (ModelViewMat * transformed);

    vertexColor = Color;
#ifdef PHYSICAL
    int sets = int(readData(Sampler4, 1).y);
    for (int i = 0; i < 4; ++i) {
        uvPairs[i].xy = 2 * i < sets ? coordinates(shape, address.x, 2 * i, UV0) : vec2(0.0);
        uvPairs[i].zw = 2 * i + 1 < sets ? coordinates(shape, address.x, 2 * i + 1, UV0) : vec2(0.0);
    }
    mat3 basis = mat3(ModelViewMat * view);
    float orientation = determinant(basis);
    viewPosition = (ModelViewMat * transformed).xyz;
    viewNormal = transformedNormal(basis, normal);
    viewTangent.xyz = basis * viewTangent.xyz;
    viewTangent.w *= sign(orientation);
    objectFromView *= abs(orientation) > 1e-20 ? inverse(basis) : mat3(0.0);
#else
    texCoord = mapCoordinates(1, shape, address.x, UV0);
    bool hasMaterial = (shape.w & HAS_EFFECTS) != 0;
    coverage = vec4(0.0);
    transmissionCoord = vec3(0.0);
    if (hasMaterial) {
        vertexColor *= readData(Sampler4, MATERIAL + 8);
        coverage = readData(Sampler4, MATERIAL);
        if (coverage.z > 0.0) transmissionCoord = mapCoordinates(MATERIAL + 4, shape, address.x, UV0);
    }

#ifndef OIT_ALPHA_ONLY
    emission = vec4(0.0);
    emissionCoord = vec3(0.0);
    occlusionCoord = vec3(0.0);
    if (hasMaterial) {
        emission = readData(Sampler4, MATERIAL + 1);
        emissionCoord = mapCoordinates(MATERIAL + 2, shape, address.x, UV0);
        occlusionCoord = mapCoordinates(MATERIAL + 6, shape, address.x, UV0);
    }
    modelNormal = normal;
#ifndef OIT
    coveragePosition = vec4(Position, float(address.y));
#endif
#endif
#endif
#ifndef OIT_ALPHA_ONLY
    modelPosition = point;
    vec4 entity = readData(Sampler4, ENTITY_COORDINATES);
    lightCoord = vec4(entity.xy, 255.0, 0.0);
    illumination = ivec4(0);
    gridPosition = vec3(0.0);
    if ((shape.w & HAS_LIGHTING) != 0) {
        ivec4 header = ivec4(readData(Sampler5, 0));
        illumination.w = header.w;
        if (header.x > 0) {
            int grid = header.x == 1 ? 0 : address.y;
            int index = LIGHTS + LIGHT_STRIDE * header.w + grid;
            vec4 region = readData(Sampler5, index);
            if (region.x == 0.0) {
                lightCoord.xyz = region.yzw;
            } else {
                illumination.xyz = ivec3(region.xyz);
                lightCoord.w = region.w;
                int matrix = transformStart(shape) + 4 * (header.y + grid);
                gridPosition = (readMatrix(Sampler4, matrix) * vec4(point, 1.0)).xyz;
            }
        }
    }
#ifndef PHYSICAL
#ifdef SINGLE_FOG_DISTANCE
    fogDistance = vec2(fog_distance(transformed.xyz, FogShape));
#else
    fogDistance = vec2(fog_spherical_distance(transformed.xyz), fog_cylindrical_distance(transformed.xyz));
#endif
#endif
#ifdef NO_OVERLAY
    overlayColor = vec4(1.0);
#else
    overlayColor = texelFetch(Sampler1, ivec2(entity.zw), 0);
#endif
#ifndef PHYSICAL
    vec3 n = transformedNormal(mat3(view), normal);
#ifdef PER_FACE_LIGHTING
    vec2 incoming = minecraft_compute_light(Light0_Direction, Light1_Direction, n);
    faceLight = vec2(minecraft_mix_light_separate(incoming, vec4(1.0)).r,
                     minecraft_mix_light_separate(-incoming, vec4(1.0)).r);
#elif defined(NO_CARDINAL_LIGHTING)
    faceLight = vec2(1.0);
#else
    faceLight = vec2(minecraft_mix_light(Light0_Direction, Light1_Direction, n, vec4(1.0)).r,
                     minecraft_mix_light(Light0_Direction, Light1_Direction, -n, vec4(1.0)).r);
#endif
#endif
#endif
}
