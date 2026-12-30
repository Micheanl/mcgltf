uniform sampler2D Sampler3;
uniform sampler2D Sampler4;

vec4 readData(sampler2D data, int index) {
    int width = textureSize(data, 0).x;
#ifdef FLOAT_TEXELS
    return texelFetch(data, ivec2(index % width, index / width), 0);
#else
    vec4 values;
    for (int i = 0; i < 4; ++i) {
        int at = 4 * index + i;
        vec4 bytes = round(texelFetch(data, ivec2(at % width, at / width), 0) * 255.0);
#if __VERSION__ >= 330
        uvec4 u = uvec4(bytes);
        values[i] = uintBitsToFloat(u.r | (u.g << 8) | (u.b << 16) | (u.a << 24));
#else
        float exponent = mod(bytes.a, 128.0) * 2.0 + floor(bytes.b / 128.0);
        float mantissa = dot(vec3(bytes.rg, mod(bytes.b, 128.0)), vec3(1.0, 256.0, 65536.0));
        float signBit = bytes.a < 128.0 ? 1.0 : -1.0;
        values[i] = exponent == 0.0 ? 0.0 : signBit * (1.0 + mantissa / 8388608.0) * exp2(exponent - 127.0);
#endif
    }
    return values;
#endif
}

mat4 poseMatrix(int start) {
    return mat4(readData(Sampler4, start), readData(Sampler4, start + 1),
                readData(Sampler4, start + 2), readData(Sampler4, start + 3));
}

void deform(inout vec3 position, inout vec3 normal, inout vec2 uv, inout ivec2 light) {
    ivec4 shape = ivec4(readData(Sampler4, 0));
    int groups = shape.x;
    int targets = shape.y;
    int joints = shape.z;
    int vertex = int(uv.x);
    int copyIndex = int(uv.y);
    int base = vertex * (1 + 2 * groups + 2 * targets);
    vec4 coords = readData(Sampler3, base);
    vec4 rect = readData(Sampler4, 1);
    vec3 angle = readData(Sampler4, 2).xyz;
    vec2 st = (shape.w == 0 ? coords.xy : coords.zw) * rect.zw;
    uv = rect.xy + mat2(angle.y, angle.x, -angle.x, angle.y) * st;

    int weights = 7 + 4 * joints;
    for (int i = 0; i < targets; ++i) {
        float w = readData(Sampler4, weights + i / 4)[i & 3];
        if (w != 0.0) {
            int at = base + 1 + 2 * groups + 2 * i;
            position += w * readData(Sampler3, at).xyz;
            normal += w * readData(Sampler3, at + 1).xyz;
        }
    }

    int transforms = weights + (targets + 3) / 4;
    mat4 model = poseMatrix(transforms + 4 * copyIndex);
    if (joints != 0) {
        mat4 skin = mat4(0.0);
        float total = 0.0;
        for (int i = 0; i < groups; ++i) {
            ivec4 joint = ivec4(readData(Sampler3, base + 1 + 2 * i));
            vec4 influence = readData(Sampler3, base + 2 + 2 * i);
            for (int j = 0; j < 4; ++j) {
                if (influence[j] > 0.0 && joint[j] < joints) {
                    skin += poseMatrix(7 + 4 * joint[j]) * influence[j];
                    total += influence[j];
                }
            }
        }
        if (total > 0.0) model *= skin / total;
    }

    vec4 local = model * vec4(position, 1.0);
    int grid = int(angle.z);
    if (grid != 0) {
        ivec3 size = ivec3(readData(Sampler4, grid).xyz);
        ivec3 cell = clamp(ivec3((poseMatrix(grid + 1) * local).xyz), ivec3(0), size - 1);
        int offset = (cell.z * size.y + cell.y) * size.x + cell.x;
        int level = int(readData(Sampler4, grid + 5 + offset / 4)[offset & 3]);
        light = ivec2(level & 65535, level >> 16);
    }
    mat4 view = poseMatrix(3);
    position = (view * local).xyz;
    mat3 m = mat3(view) * mat3(model);
    mat3 cofactor = mat3(cross(m[1], m[2]), cross(m[2], m[0]), cross(m[0], m[1]));
    vec3 transformed = cofactor * normal;
    if (dot(m[0], cofactor[0]) < 0.0) transformed = -transformed;
    normal = dot(transformed, transformed) > 1e-18 ? normalize(transformed) : vec3(0.0, 1.0, 0.0);
}
