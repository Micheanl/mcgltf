ivec2 cellAt(sampler2D data, int index) {
    int width = textureSize(data, 0).x;
    return ivec2(index % width, index / width);
}

#ifndef FLOAT_TEXELS
float unpackValue(vec4 sampleBytes) {
    vec4 bytes = round(sampleBytes * 255.0);
#if __VERSION__ >= 330
    uvec4 u = uvec4(bytes);
    return uintBitsToFloat(u.x | (u.y << 8) | (u.z << 16) | (u.w << 24));
#else
    float exponent = mod(bytes.w, 128.0) * 2.0 + floor(bytes.z / 128.0);
    float mantissa = dot(vec3(bytes.xy, mod(bytes.z, 128.0)), vec3(1.0, 256.0, 65536.0));
    float signBit = bytes.w < 128.0 ? 1.0 : -1.0;
    return exponent == 0.0 ? 0.0 : signBit * (1.0 + mantissa / 8388608.0) * exp2(exponent - 127.0);
#endif
}
#endif

vec4 readData(sampler2D data, int index) {
#ifdef FLOAT_TEXELS
    return texelFetch(data, cellAt(data, index), 0);
#else
    ivec2 at = cellAt(data, index * 4);
    vec4 values;
    for (int i = 0; i < 4; ++i) {
        values[i] = unpackValue(texelFetch(data, at + ivec2(i, 0), 0));
    }
    return values;
#endif
}

float readComponent(sampler2D data, int offset, int index) {
#ifdef FLOAT_TEXELS
    return readData(data, offset + index / 4)[index & 3];
#else
    return unpackValue(texelFetch(data, cellAt(data, offset * 4 + index), 0));
#endif
}

mat4 readMatrix(sampler2D data, int start) {
    return mat4(readData(data, start), readData(data, start + 1),
                readData(data, start + 2), readData(data, start + 3));
}
