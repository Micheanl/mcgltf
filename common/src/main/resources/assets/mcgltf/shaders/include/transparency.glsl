uniform sampler2D Sampler7;

const float MASK = 1.0;
const float BLEND = 2.0;

float opacity(float sampled, float tint) {
    float alpha = 1.0;
    if (coverage.x == MASK) {
        if (sampled * tint < coverage.y) discard;
    } else if (coverage.x == BLEND) {
        alpha = sampled * tint;
    }
    if (coverage.z > 0.0) {
        float transmission = coverage.z;
        if (transmissionCoord.z > 0.0) transmission *= sampleMap(Sampler7, transmissionCoord).r;
        alpha *= 1.0 - clamp(transmission, 0.0, 1.0);
    }
    return clamp(alpha * ColorModulator.a, 0.0, 1.0);
}

#ifndef OIT
float lattice(ivec3 cell, int level, uint layer) {
    uvec3 v = uvec3(cell) ^ uvec3(uint(level), layer, gl_FrontFacing ? 1u : 0u);
    v = v * 1664525u + 1013904223u;
    v.x += v.y * v.z;
    v.y += v.z * v.x;
    v.z += v.x * v.y;
    v ^= v >> 16u;
    v.x += v.y * v.z;
    return float(v.x >> 8u) / 16777216.0;
}

float coverageSample() {
    vec3 point = coveragePosition.xyz;
    float width = max(length(dFdx(point)), length(dFdy(point)));
    uint layer = uint(round(coveragePosition.w)) ^ uint(round(coverage.y));
    if (!(width > 0.0)) return lattice(ivec3(gl_FragCoord.xy, 0), 0, layer);
    float lod = log2(width);
    int level = int(floor(lod));
    vec3 cell = point * exp2(-float(level));
    float fine = lattice(ivec3(floor(cell)), level, layer);
    float coarse = lattice(ivec3(floor(cell * 0.5)), level + 1, layer);
    float t = fract(lod);
    float x = mix(fine, coarse, t);
    float a = min(t, 1.0 - t);
    if (a == 0.0) return x;
    float b = 1.0 - a;
    if (x < a) return x * x / (2.0 * a * b);
    if (x > b) return 1.0 - (1.0 - x) * (1.0 - x) / (2.0 * a * b);
    return (x - 0.5 * a) / b;
}
#endif
