uniform sampler2D Sampler7;
uniform sampler2D Sampler10;
uniform sampler2D Sampler11;

struct Scene {
    ivec2 size;
    vec2 uv;
    vec2 axis;
    vec2 ndc;
    float depthScale;
    vec4 probe;
    vec4 shadow;
    vec3 sky;
    vec3 ambient;
    vec3 sun;
    vec3 sunlight;
    vec3 blockDirection;
    vec3 blockLight;
    vec3 uniformLight;
    float occlusion;
};

Scene scene;

void readScene() {
    scene.size = textureSize(Sampler7, 0);
    scene.uv = gl_FragCoord.xy / vec2(scene.size);
    vec4 projected = ProjMat * vec4(viewPosition, 1.0);
    vec3 ndc = projected.xyz / max(projected.w, 1e-8);
    scene.ndc = ndc.xy;
    scene.axis = 0.5 * sign(vec2(dFdx(ndc.x), dFdy(ndc.y)));
    // Compare the actual projection with the window depth instead of assuming a backend or reversed Z.
    float z = gl_FragCoord.z;
    scene.depthScale = abs(z - ndc.z) < abs(2.0 * z - 1.0 - ndc.z) ? 1.0 : 2.0;
    vec4 illuminant = readData(Sampler4, SKY);
    vec4 sky = readData(Sampler4, SKY + 1);
    scene.probe = readData(Sampler4, SKY + 2);
    scene.shadow = readData(Sampler4, SKY + 3);
    scene.sky = linearRgb(max(sky.rgb, vec3(0.0)));
    int first = int(abs(lightCoord.w));
    vec3 gradient = vec3(0.0);
    vec3 light = lightCoord.xyz;
    if (illumination.x > 0) light = sampleRegion(first, gradient);
    scene.occlusion = light.z / 255.0;
    vec3 world = linearRgb(worldLight(light, first));
    vec3 block = light.x > 0.0 ? linearRgb(lightMap(vec2(light.x, 0.0))) : vec3(0.0);
    scene.sun = unitVector(mat3(ModelViewMat) * illuminant.xyz, vec3(0.0, 1.0, 0.0));
    float visibility = smoothstep(0.0, 0.15, illuminant.y) * illuminant.w * clamp(light.y / 240.0, 0.0, 1.0);
    scene.sunlight = max(vec3(0.0), world - block) * visibility;
    // One Minecraft light level spans 16 packed units. The trilinear derivative reuses the same eight texels.
    float directional = clamp(length(gradient) / 16.0, 0.0, 1.0);
    vec3 local = light.x > 0.0 ? max(vec3(0.0), world - linearRgb(lightMap(vec2(0.0, light.y)))) : vec3(0.0);
    scene.blockDirection = unitVector(mat3(ModelViewMat) * gradient, vec3(0.0, 1.0, 0.0));
    scene.blockLight = local * directional;
    scene.uniformLight = local * (1.0 - directional);
    scene.ambient = max(vec3(0.0), world - (scene.sunlight + scene.blockLight) * 0.5);
}

vec3 decodeScene(vec3 color) {
    return scene.probe.w == 0.0 ? linearRgb(max(color, vec3(0.0))) : color;
}

vec3 encodeScene(vec3 color) {
    return scene.probe.w == 0.0 ? displayRgb(max(color, vec3(0.0))) : color;
}

ivec2 scenePixel(vec2 uv) {
    return clamp(ivec2(uv * vec2(scene.size)), ivec2(0), scene.size - 1);
}

vec3 sceneColor(vec2 uv) {
    return decodeScene(texelFetch(Sampler7, scenePixel(uv), 0).rgb);
}

float sceneDepth(vec2 uv) {
    float window = texelFetch(Sampler8, scenePixel(uv), 0).r;
    float ndc = 1.0 + (window - 1.0) * scene.depthScale;
    float denominator = ndc * ProjMat[2].w - ProjMat[2].z;
    return abs(denominator) < 1e-10 ? 1e30 : (ndc * ProjMat[3].w - ProjMat[3].z) / denominator;
}

vec2 screenPoint(vec4 projected) {
    return scene.uv + scene.axis * (projected.xy / max(projected.w, 1e-8) - scene.ndc);
}

float margin(vec2 uv) {
    return 0.5 - max(abs(uv.x - 0.5), abs(uv.y - 0.5));
}

vec2 panorama(vec3 world) {
    float longitude = dot(world.xz, world.xz) > 1e-12 ? atan(world.z, world.x) : 0.0;
    return vec2(fract((longitude + scene.probe.y) / (2.0 * PI) + 0.5),
                acos(clamp(world.y, -1.0, 1.0)) / PI);
}

vec3 probeLight(vec3 color) {
    return (scene.probe.z == 0.0 ? linearRgb(color) : color) * scene.probe.x;
}

vec3 environmentLight(vec3 direction, float roughness) {
    vec3 world = transpose(mat3(ModelViewMat)) * direction;
    if (scene.probe.x > 0.0) {
        vec2 size = vec2(textureSize(Sampler6, 0));
        float lod = roughness * floor(log2(max(size.x, size.y)));
        return probeLight(textureLod(Sampler6, panorama(world), lod).rgb);
    }
    float horizon = smoothstep(-0.3, 0.8, world.y);
    vec3 ground = scene.ambient * scene.occlusion;
    vec3 sky = max(scene.sky, scene.ambient) * scene.occlusion;
    return mix(mix(ground, sky, horizon), scene.ambient, roughness * roughness);
}

vec3 diffuseLight(vec3 normal) {
    if (scene.probe.x <= 0.0) {
        if (peak(scene.uniformLight) <= 0.0) return scene.ambient;
        vec3 n = transpose(mat3(ModelViewMat)) * normal;
        float shading = minecraft_mix_light(Light0_Direction, Light1_Direction, n, vec4(1.0)).r;
        return max(vec3(0.0), scene.ambient - scene.uniformLight * (1.0 - shading));
    }
    if (scene.shadow.w == 0.0) return environmentLight(normal, 1.0);
    vec2 st = panorama(transpose(mat3(ModelViewMat)) * normal);
    return probeLight(textureLod(Sampler11, st, 0.0).rgb);
}

bool screenHit(vec3 origin, vec3 ray, float lengthLimit, int steps, out vec2 hit, out float confidence) {
    if (scene.size.x <= 1 || scene.size.y <= 1) {
        hit = scene.uv;
        confidence = 0.0;
        return false;
    }
    vec4 start = ProjMat * vec4(origin, 1.0);
    vec4 delta = ProjMat * vec4(ray, 0.0);
    float stride = max(0.01, -origin.z * 2.0 / float(scene.size.y));
    float previous = 0.0;
    float t = stride;
    for (int i = 0; i < steps && t < lengthLimit; ++i) {
        vec4 projected = start + delta * t;
        if (projected.w <= 0.0) break;
        vec2 uv = screenPoint(projected);
        if (margin(uv) <= 0.0) break;
        float gap = -(origin.z + t * ray.z) - sceneDepth(uv);
        if (gap >= 0.0) {
            float low = previous;
            float high = t;
            for (int k = 0; k < 4; ++k) {
                float mid = 0.5 * (low + high);
                vec2 probe = screenPoint(start + delta * mid);
                float distance = -(origin.z + mid * ray.z) - sceneDepth(probe);
                if (distance < 0.0) {
                    low = mid;
                } else {
                    high = mid;
                    gap = distance;
                    uv = probe;
                }
            }
            float tolerance = max(0.02, -origin.z * 4.0 / float(scene.size.y));
            if (gap > tolerance) break;
            hit = uv;
            confidence = smoothstep(0.0, 0.05, margin(uv)) * (1.0 - smoothstep(0.0, tolerance, gap));
            return true;
        }
        previous = t;
        t += stride;
        stride *= 1.55;
    }
    hit = scene.uv;
    confidence = 0.0;
    return false;
}

vec3 reflection(vec3 normal, vec3 ray, float roughness) {
    vec3 fallback = environmentLight(ray, roughness);
    if (roughness >= 0.6 || dot(normal, ray) <= 0.0) return fallback;
    vec2 hit;
    float confidence;
    vec3 origin = viewPosition + normal * max(0.002, -viewPosition.z / float(scene.size.y));
    if (!screenHit(origin, ray, max(8.0, -viewPosition.z * 4.0), 16, hit, confidence)) return fallback;
    vec3 color = sceneColor(hit);
    if (roughness > 0.12) {
        vec2 radius = (roughness * roughness * 0.025 * float(scene.size.y)) / vec2(scene.size);
        vec2 dx = vec2(radius.x, 0.0);
        vec2 dy = vec2(0.0, radius.y);
        color = (2.0 * color + sceneColor(hit + dx) + sceneColor(hit - dx)
                 + sceneColor(hit + dy) + sceneColor(hit - dy)) / 6.0;
    }
    return mix(fallback, color, confidence * (1.0 - smoothstep(0.2, 0.6, roughness)));
}

float visibilityAt(vec2 uv, float depth) {
    ivec2 size = textureSize(Sampler10, 0);
    ivec2 texel = clamp(ivec2(uv * vec2(size)), ivec2(0), size - 1);
    float stored = texelFetch(Sampler10, texel, 0).r;
    return step((depth - stored) * scene.shadow.x, scene.shadow.y);
}

float sunVisibility(vec3 n) {
    if (scene.shadow.x != 0.0) {
        vec4 clip = readMatrix(Sampler4, SKY + 4) * vec4(viewPosition, 1.0);
        if (clip.w > 0.0) {
            vec3 uvz = clip.xyz / clip.w;
            if (margin(uvz.xy) > 0.0 && uvz.z >= 0.0 && uvz.z <= 1.0) {
                if (scene.shadow.z == 0.0) return visibilityAt(uvz.xy, uvz.z);
                vec2 stepSize = scene.shadow.z / vec2(textureSize(Sampler10, 0));
                float sum = 0.0;
                for (int y = -1; y <= 1; ++y) {
                    for (int x = -1; x <= 1; ++x) {
                        sum += visibilityAt(uvz.xy + stepSize * vec2(x, y), uvz.z);
                    }
                }
                return sum / 9.0;
            }
        }
    }
    vec2 hit;
    float confidence;
    vec3 origin = viewPosition + n * max(0.003, -viewPosition.z / float(scene.size.y));
    return screenHit(origin, scene.sun, 2.0, 10, hit, confidence) ? 1.0 - confidence : 1.0;
}
