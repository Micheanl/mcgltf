#ifndef OIT_ALPHA_ONLY
uniform sampler2D Sampler2;
uniform sampler2D Sampler6;
uniform sampler2D Sampler8;

vec3 lightCell(int start, int index) {
    int cell = int(readComponent(Sampler5, start, index));
    return vec3(cell & 255, (cell >> 8) & 255, cell >> 16);
}

vec3 lightPlane(int start, int base, int dx, int dy, vec2 blend, out vec2 gradient) {
    vec3 a = lightCell(start, base);
    vec3 b = lightCell(start, base + dx);
    vec3 c = lightCell(start, base + dy);
    vec3 d = lightCell(start, base + dy + dx);
    gradient.x = mix(b.x - a.x, d.x - c.x, blend.y);
    gradient.y = mix(c.x - a.x, d.x - b.x, blend.x);
    return mix(mix(a, b, blend.x), mix(c, d, blend.x), blend.y);
}

vec3 sampleRegion(int start, out vec3 gradient) {
    ivec3 size = illumination.xyz;
    vec3 pos = clamp(gridPosition - 0.5, vec3(0.0), vec3(size - 1));
    ivec3 cell = min(ivec3(pos), max(size - 2, ivec3(0)));
    ivec3 stride = ivec3(1, size.x, size.x * size.y);
    int index = cell.x + cell.y * stride.y + cell.z * stride.z;
    ivec3 stepSize = min(size - 1 - cell, ivec3(1)) * stride;
    vec3 blend = pos - vec3(cell);
    vec2 first;
    vec3 a = lightPlane(start, index, stepSize.x, stepSize.y, blend.xy, first);
    if (stepSize.z == 0) {
        gradient = vec3(first, 0.0);
        return a;
    }
    vec2 second;
    vec3 b = lightPlane(start, index + stepSize.z, stepSize.x, stepSize.y, blend.xy, second);
    gradient = vec3(mix(first, second, blend.z), b.x - a.x);
    return mix(a, b, blend.z);
}

vec3 sampleRegion(int start) {
    vec3 gradient;
    return sampleRegion(start, gradient);
}

vec3 lightMap(vec2 uv) {
#ifdef FILTERED_LIGHTMAP
    return sample_lightmap(Sampler2, ivec2(round(uv))).rgb;
#else
    ivec2 size = textureSize(Sampler2, 0);
    vec2 cell = clamp(uv / 16.0, vec2(0.0), vec2(size - 1));
    if (illumination.x == 0) return texelFetch(Sampler2, ivec2(cell), 0).rgb;
    return texture(Sampler2, (cell + 0.5) / vec2(size)).rgb;
#endif
}

bool nextLight(inout int cursor, vec3 normal, out vec3 direction, out vec3 radiance) {
    while (cursor < illumination.w) {
        int start = LIGHTS + LIGHT_STRIDE * cursor++;
        vec4 source = readData(Sampler5, start);
        vec4 axis = readData(Sampler5, start + 1);
        if (source.w < 0.0) {
            vec3 nearest = clamp(modelPosition, source.xyz, axis.xyz) - modelPosition;
            vec3 support = mix(source.xyz, axis.xyz, greaterThan(normal, vec3(0.0)));
            if ((dot(normal, normal) > 0.0 && dot(normal, support - modelPosition) <= 0.0) ||
                    (axis.w > 0.0 && dot(nearest, nearest) * axis.w * axis.w >= 1.0)) {
                cursor = int(-source.w);
            }
            continue;
        }
        direction = -axis.xyz;
        float attenuation = 1.0;
        if (source.w != 0.0) {
            vec3 delta = source.xyz - modelPosition;
            float distanceSq = dot(delta, delta);
            float relativeSq = distanceSq * axis.w * axis.w;
            if (distanceSq == 0.0 || relativeSq >= 1.0) continue;
            direction = delta * inversesqrt(distanceSq);
            attenuation = (1.0 - relativeSq * relativeSq) / distanceSq;
            if (source.w == 2.0) {
                vec2 cone = readData(Sampler5, start + 3).xy;
                float angle = -dot(direction, axis.xyz);
                float falloff = cone.x > cone.y ? clamp((angle - cone.y) / (cone.x - cone.y), 0.0, 1.0)
                                               : step(cone.y, angle);
                attenuation *= falloff * falloff;
            }
        }
        if (attenuation <= 0.0) continue;
        vec4 color = readData(Sampler5, start + 2);
        radiance = color.rgb * (color.a * attenuation);
        return true;
    }
    direction = vec3(0.0);
    radiance = vec3(0.0);
    return false;
}

vec3 worldLight(vec3 light, int first) {
    vec3 world = lightMap(light.xy);
    if (lightCoord.w < 0.0 && light.x > 0.0) {
        int cells = illumination.x * illumination.y * illumination.z;
        vec3 tint = sampleRegion(first + (cells + 3) / 4).bgr / 255.0;
        vec3 sky = lightMap(vec2(0.0, light.y));
        world = mix(sky, world, tint);
    }
    return world;
}

#ifndef PHYSICAL
vec3 sceneLight(vec3 normal) {
    vec3 sum = vec3(0.0);
    int cursor = 0;
    vec3 direction;
    vec3 radiance;
    while (nextLight(cursor, normal, direction, radiance)) {
        sum += radiance * max(dot(normal, direction), 0.0);
    }
    return sum / radians(180.0);
}

vec3 shade(vec3 albedo) {
    vec3 base = mix(overlayColor.rgb, albedo, overlayColor.a);
    if (emission.w != 0.0) return base;
    int first = int(abs(lightCoord.w));
    vec3 light = illumination.x == 0 ? lightCoord.xyz : sampleRegion(first);
    float ambient = light.z / 255.0;
    if (occlusionCoord.z > 0.0) {
        ambient *= mix(1.0, sampleMap(Sampler8, occlusionCoord).r, coverage.w);
    }
    float diffuse = gl_FrontFacing ? faceLight.x : faceLight.y;
    vec3 world = worldLight(light, first);
    vec3 color = base * world * (diffuse * ambient);
    if (illumination.w == 0 && !any(greaterThan(emission.rgb, vec3(0.0)))) return color;
    vec3 radiance = linearRgb(color);
    if (illumination.w > 0 && dot(modelNormal, modelNormal) > 0.0) {
        vec3 normal = normalize(gl_FrontFacing ? modelNormal : -modelNormal);
        radiance += linearRgb(base) * sceneLight(normal);
    }
    vec3 glow = emission.rgb;
    if (emissionCoord.z > 0.0) glow *= linearRgb(sampleMap(Sampler6, emissionCoord).rgb);
    return displayRgb(max(vec3(0.0), radiance + glow));
}
#endif
#endif
