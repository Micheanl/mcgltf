vec3 linearRgb(vec3 rgb) {
    return mix(pow((rgb + 0.055) / 1.055, vec3(2.4)), rgb / 12.92, lessThanEqual(rgb, vec3(0.04045)));
}

vec3 displayRgb(vec3 rgb) {
    return mix(1.055 * pow(rgb, vec3(1.0 / 2.4)) - 0.055, rgb * 12.92,
               lessThanEqual(rgb, vec3(0.0031308)));
}

const int CLAMP_EDGE = 1;
const int MIRROR_REPEAT = 2;
const int MIN_LINEAR = 16;
const int MAG_LINEAR = 32;

int wrapPixel(int i, int size, int mode) {
    if (mode == CLAMP_EDGE) return clamp(i, 0, size - 1);
    int period = mode == MIRROR_REPEAT ? 2 * size : size;
    int j = i >= 0 ? i % period : period - 1 - ((-1 - i) % period);
    return j < size ? j : period - j - 1;
}

ivec2 address(ivec2 pixel, ivec2 size, ivec2 wrap) {
    return ivec2(wrapPixel(pixel.x, size.x, wrap.x), wrapPixel(pixel.y, size.y, wrap.y));
}

vec4 fetchColor(sampler2D image, ivec2 pixel, bool srgb) {
    vec4 color = texelFetch(image, pixel, 0);
    if (srgb) color.rgb = linearRgb(color.rgb);
    return color;
}

vec4 sampleRegionMap(sampler2D image, vec3 coordinates, ivec2 origin, ivec2 size, bool srgb) {
    int state = int(round(coordinates.z)) - 1;
    if (state < 0) return vec4(1.0);
    ivec2 wrap = ivec2(state & 3, (state >> 2) & 3);
    vec2 pixel = coordinates.xy * vec2(size);
    bool filterLinear = (state & MAG_LINEAR) != 0;
    if (filterLinear != ((state & MIN_LINEAR) != 0)) {
        vec2 dx = dFdx(pixel);
        vec2 dy = dFdy(pixel);
        if (max(dot(dx, dx), dot(dy, dy)) > 1.0) filterLinear = !filterLinear;
    }
    if (!filterLinear) {
        return fetchColor(image, origin + address(ivec2(floor(pixel)), size, wrap), srgb);
    }
    pixel -= 0.5;
    ivec2 start = ivec2(floor(pixel));
    ivec2 lo = origin + address(start, size, wrap);
    ivec2 hi = origin + address(start + 1, size, wrap);
    vec2 blend = fract(pixel);
    vec4 a = mix(fetchColor(image, lo, srgb), fetchColor(image, ivec2(hi.x, lo.y), srgb), blend.x);
    vec4 b = mix(fetchColor(image, ivec2(lo.x, hi.y), srgb), fetchColor(image, hi, srgb), blend.x);
    return mix(a, b, blend.y);
}

vec4 sampleMap(sampler2D image, vec3 coordinates) {
    return sampleRegionMap(image, coordinates, ivec2(0), textureSize(image, 0), false);
}
