uniform sampler2D Sampler3;
uniform sampler2D Sampler4;

const int ENTITY_COORDINATES = 3;
const int VIEW_MATRIX = ENTITY_COORDINATES + 1;
const int MATERIAL = VIEW_MATRIX + 4;
#ifdef PHYSICAL
const int MATERIAL_SIZE = FACTOR_COUNT + CHANNEL_COUNT * CHANNEL_SIZE + SKY_SIZE;
#else
const int MATERIAL_SIZE = 9;
#endif
const int HAS_EFFECTS = 1;
const int HAS_LIGHTING = 2;
const int POINT = 4;
const int LINE = 8;
const int STROKE = POINT | LINE;
const int UV_SHIFT = 4;

int parameters(ivec4 shape) {
    return MATERIAL + ((shape.w & HAS_EFFECTS) == 0 ? 0 : MATERIAL_SIZE);
}

int paletteStart(ivec4 shape) {
    return parameters(shape) + ((shape.w & STROKE) == 0 ? 0 : 1);
}

int transformStart(ivec4 shape) {
    return paletteStart(shape) + 4 * shape.z + (shape.y + 3) / 4;
}

int rowStride(ivec4 shape) {
    int stride = 1 + 2 * (shape.x + shape.y) + ((shape.w & LINE) == 0 ? 0 : 1) + (shape.w >> UV_SHIFT);
#ifdef PHYSICAL
    stride += 1 + shape.y;
#endif
    return stride;
}

vec3 transformedNormal(mat3 basis, vec3 normal) {
    mat3 cofactors = mat3(cross(basis[1], basis[2]), cross(basis[2], basis[0]), cross(basis[0], basis[1]));
    vec3 n = cofactors * normal;
    if (dot(basis[0], cofactors[0]) < 0.0) n = -n;
    return dot(n, n) > 0.0 ? normalize(n) : vec3(0.0, 1.0, 0.0);
}

vec2 coordinates(ivec4 shape, int vertex, int slot, vec2 primary) {
    if (slot == 0) return primary;
    if (slot < 0) return vec2(0.0);
    int stride = rowStride(shape);
    if (slot == 1) return readData(Sampler3, vertex * stride).zw;
    int first = (vertex + 1) * stride - (shape.w >> UV_SHIFT);
    vec4 pair = readData(Sampler3, first + (slot - 2) / 2);
    return (slot & 1) == 0 ? pair.xy : pair.zw;
}

vec3 mapCoordinates(int start, ivec4 shape, int vertex, vec2 primary) {
    vec4 transform = readData(Sampler4, start + 1);
    if (transform.w == 0.0 && start != 1) return vec3(0.0);
    vec4 rectangle = readData(Sampler4, start);
    vec2 uv = coordinates(shape, vertex, int(transform.z), primary) * rectangle.zw;
    vec2 point = rectangle.xy + mat2(transform.y, transform.x, -transform.x, transform.y) * uv;
    return vec3(point, transform.w);
}

void deform(ivec4 shape, ivec2 address, inout vec3 point, inout vec3 normal) {
    int groups = shape.x;
    int targets = shape.y;
    int joints = shape.z;
    int row = address.x * rowStride(shape);
    int base = row + ((shape.w & LINE) == 0 ? 0 : 1);
    int palette = paletteStart(shape);
    int weights = palette + 4 * joints;
#ifdef PHYSICAL
    int basis = base + 1 + 2 * (groups + targets);
    viewTangent = readData(Sampler3, basis);
#endif
    for (int i = 0; i < targets; ++i) {
        float w = readComponent(Sampler4, weights, i);
        if (w != 0.0) {
            int at = base + 1 + 2 * groups + 2 * i;
            point += w * readData(Sampler3, at).xyz;
#ifndef OIT_ALPHA_ONLY
            normal += w * readData(Sampler3, at + 1).xyz;
#ifdef PHYSICAL
            viewTangent.xyz += w * readData(Sampler3, basis + 1 + i).xyz;
#endif
#endif
        }
    }

    mat4 model = readMatrix(Sampler4, transformStart(shape) + 4 * address.y);
    if (joints != 0) {
        mat4 skin = mat4(0.0);
        float total = 0.0;
        for (int i = 0; i < groups; ++i) {
            ivec4 joint = ivec4(readData(Sampler3, base + 1 + 2 * i));
            vec4 influence = readData(Sampler3, base + 2 + 2 * i);
            for (int j = 0; j < 4; ++j) {
                if (influence[j] > 0.0 && joint[j] < joints) {
                    skin += readMatrix(Sampler4, palette + 4 * joint[j]) * influence[j];
                    total += influence[j];
                }
            }
        }
        if (total > 0.0) model *= skin / total;
    }
#ifdef PHYSICAL
    mat3 linear = mat3(model);
    float orientation = determinant(linear);
    viewTangent.xyz = linear * viewTangent.xyz;
    viewTangent.w *= sign(orientation);
    objectFromView = abs(orientation) > 1e-20 ? inverse(linear) : mat3(0.0);
#endif
    point = (model * vec4(point, 1.0)).xyz;
#ifndef OIT_ALPHA_ONLY
    normal = transformedNormal(mat3(model), normal);
#endif
}

#ifndef PHYSICAL
vec2 strokeOffset(ivec4 shape, ivec2 address, int corner, mat4 view, vec2 point) {
    float radius = readData(Sampler4, parameters(shape)).x;
    bool last = corner == 1 || corner == 2;
    float side = corner < 2 ? -1.0 : 1.0;
    vec2 square = vec2(last ? 1.0 : -1.0, side);
    if ((shape.w & POINT) != 0) return square * radius;

    int peer = address.x ^ 1;
    vec3 position = readData(Sampler3, peer * rowStride(shape) + 1).xyz;
    vec3 unusedNormal = vec3(0.0);
    deform(shape, ivec2(peer, address.y), position, unusedNormal);
    vec2 delta = (view * vec4(position, 1.0)).xy - point;
    if (dot(delta, delta) == 0.0) return square * radius;
    vec2 across = normalize(vec2(-delta.y, delta.x));
    return across * ((last ? -side : side) * radius);
}
#endif
