uniform sampler2D Sampler0;
uniform sampler2D Sampler4;

const float PI = 3.141592653589793;
const int VIEW_MATRIX = 4;
const int FACTORS = VIEW_MATRIX + 4;
const int MAPS = FACTORS + FACTOR_COUNT;
const int SKY = MAPS + CHANNEL_SIZE * CHANNEL_COUNT;

const int BASE_COLOR = 0;
const int METALLIC_ROUGHNESS = 1;
const int NORMAL_MAP = 2;
const int OCCLUSION = 3;
const int EMISSIVE = 4;
const int CLEARCOAT = 5;
const int COAT_ROUGHNESS = 6;
const int COAT_NORMAL = 7;
const int SHEEN_COLOR = 8;
const int SHEEN_ROUGHNESS = 9;
const int SPECULAR = 10;
const int SPECULAR_COLOR = 11;
const int TRANSMISSION_MAP = 12;
const int THICKNESS = 13;
const int IRIDESCENCE = 14;
const int FILM_THICKNESS = 15;
const int ANISOTROPY = 16;
const int DIFFUSE_TRANSMISSION = 17;
const int TRANSMITTED_COLOR = 18;
const int SPECULAR_GLOSSINESS = 19;
const int RETROREFLECTION = 20;
const int SCATTER_STRENGTH = 21;
const int MULTISCATTER_COLOR = 22;

struct Surface {
    vec3 color;
    float coverage;
    vec3 emission;
    float occlusion;
    vec3 normal;
    vec3 tangent;
    vec3 bitangent;
    vec2 alpha;
    float roughness;
    float anisotropy;
    vec3 f0;
    vec3 f90;
    float dielectric;
    float coat;
    float coatRoughness;
    vec3 coatNormal;
    vec3 sheen;
    float sheenRoughness;
    float ior;
    vec3 film;
    float transmission;
    float thickness;
    float dispersion;
    vec4 medium;
    float retro;
    vec4 diffuseTransmission;
    vec4 scatter;
    float phase;
};

int channels = 0;

float peak(vec3 v) {
    return max(max(v.x, v.y), v.z);
}

vec3 unitVector(vec3 v, vec3 fallback) {
    float squared = dot(v, v);
    return squared > 1e-20 ? v * inversesqrt(squared) : fallback;
}

bool mapped(int channel) {
    return (channels & (1 << channel)) != 0;
}

vec4 factor(int index) {
    return readData(Sampler4, FACTORS + index);
}

vec4 layer(int channel, bool srgb, out vec2 st, out bool primary) {
    st = uvPairs[0].xy;
    primary = true;
    if (!mapped(channel)) return vec4(1.0);
    int start = MAPS + CHANNEL_SIZE * channel;
    vec4 transform = readData(Sampler4, start);
    vec4 rotation = readData(Sampler4, start + 1);
    ivec4 region = ivec4(readData(Sampler4, start + 2));
    int slot = int(rotation.z);
    if (slot < 0 || slot >= 8 || any(lessThanEqual(region.zw, ivec2(0)))) return vec4(1.0);
    vec4 pair = uvPairs[slot / 2];
    vec2 uv = (slot & 1) == 0 ? pair.xy : pair.zw;
    primary = slot == 0 && rotation.x == 0.0 && rotation.y == 1.0 && all(greaterThan(transform.zw, vec2(0.0)));
    st = transform.xy + mat2(rotation.y, rotation.x, -rotation.x, rotation.y) * (uv * transform.zw);
    return sampleRegionMap(Sampler0, vec3(st, rotation.w), region.xy, region.zw, srgb);
}

vec4 layer(int channel) {
    vec2 st;
    bool primary;
    bool srgb = channel == BASE_COLOR || channel == EMISSIVE || channel == SPECULAR_COLOR ||
                channel == SHEEN_COLOR || channel == TRANSMITTED_COLOR || channel == SPECULAR_GLOSSINESS ||
                channel == MULTISCATTER_COLOR;
    return layer(channel, srgb, st, primary);
}

mat3 tangentFrame(vec3 n, vec2 uv, bool primary) {
    vec3 t = viewTangent.xyz;
    float handedness = sign(viewTangent.w);
    if (!primary || handedness == 0.0) {
        vec3 px = dFdx(viewPosition);
        vec3 py = dFdy(viewPosition);
        vec2 dx = dFdx(uv);
        vec2 dy = dFdy(uv);
        float orientation = dx.x * dy.y - dx.y * dy.x;
        if (abs(orientation) > 1e-20) {
            t = (px * dy.y - py * dx.y) * sign(orientation);
            vec3 b = (py * dx.x - px * dy.x) * sign(orientation);
            handedness = sign(dot(cross(viewNormal, t), b));
        }
    }
    vec3 axis = abs(n.z) < 0.999 ? vec3(0.0, 0.0, 1.0) : vec3(0.0, 1.0, 0.0);
    t = unitVector(t - n * dot(n, t), normalize(cross(axis, n)));
    if (!gl_FrontFacing) t = -t;
    return mat3(t, cross(n, t) * (handedness < 0.0 ? -1.0 : 1.0), n);
}

vec3 mappedNormal(int channel, float scale, vec3 n) {
    if (!mapped(channel)) return n;
    vec2 uv;
    bool primary;
    vec3 sampleNormal = 2.0 * layer(channel, false, uv, primary).xyz - 1.0;
    sampleNormal.xy *= scale;
    return unitVector(tangentFrame(n, uv, primary) * sampleNormal, n);
}

void anisotropy(inout Surface s, vec2 parameters) {
    vec2 uv = uvPairs[0].xy;
    bool primary = true;
    vec2 direction = vec2(1.0, 0.0);
    float strength = parameters.x;
    if (strength > 0.0 && mapped(ANISOTROPY)) {
        vec3 control = layer(ANISOTROPY, false, uv, primary).xyz;
        direction = control.xy * 2.0 - 1.0;
        strength *= control.z;
    }
    mat3 frame = tangentFrame(s.normal, uv, primary);
    float c = cos(parameters.y);
    float r = sin(parameters.y);
    direction = mat2(c, r, -r, c) * direction;
    vec3 t = frame[0] * direction.x + frame[1] * direction.y;
    s.tangent = unitVector(t, frame[0]);
    s.bitangent = cross(s.normal, s.tangent);
    s.anisotropy = dot(t, t) > 1e-20 ? clamp(strength, 0.0, 1.0) : 0.0;
    float alpha = s.roughness * s.roughness;
    s.alpha = vec2(mix(alpha, 1.0, s.anisotropy * s.anisotropy), alpha);
}

Surface readSurface() {
    channels = int(readComponent(Sampler4, 1, 0));
    Surface s;
    vec4 base = factor(0) * vertexColor * layer(BASE_COLOR);
    vec4 coverage = factor(3);
    s.color = max(vec3(0.0), base.rgb * ColorModulator.rgb);
    s.coverage = coverage.y == 2.0 ? base.a : coverage.y == 1.0 ? step(coverage.x, base.a) : 1.0;
    s.coverage = clamp(s.coverage * ColorModulator.a, 0.0, 1.0);
    vec4 emission = factor(1);
    s.emission = emission.rgb * emission.a * layer(EMISSIVE).rgb;
    vec4 properties = factor(2);
    s.occlusion = mix(1.0, layer(OCCLUSION).r, properties.w);
    vec3 geometric = unitVector(viewNormal, vec3(0.0, 0.0, 1.0)) * (gl_FrontFacing ? 1.0 : -1.0);
    s.normal = mappedNormal(NORMAL_MAP, properties.z, geometric);
    vec4 coat = factor(4);
    s.coat = clamp(coat.x * layer(CLEARCOAT).r, 0.0, 1.0);
    s.coatRoughness = clamp(coat.y * layer(COAT_ROUGHNESS).g, 0.045, 1.0);
    s.coatNormal = s.coat > 0.0 ? mappedNormal(COAT_NORMAL, coat.z, geometric) : geometric;
    s.ior = max(1.0, coat.w);
    vec4 sheen = factor(5);
    s.sheen = sheen.rgb * layer(SHEEN_COLOR).rgb;
    s.sheenRoughness = clamp(sheen.a * layer(SHEEN_ROUGHNESS).a, 0.045, 1.0);
    vec4 back = factor(11);
    if (back.a != 0.0) {
        vec4 gloss = factor(12) * layer(SPECULAR_GLOSSINESS);
        s.roughness = clamp(1.0 - gloss.a, 0.045, 1.0);
        s.f0 = gloss.rgb;
        s.f90 = vec3(1.0);
        s.dielectric = 1.0;
    } else {
        vec4 mr = layer(METALLIC_ROUGHNESS);
        float metal = clamp(properties.x * mr.b, 0.0, 1.0);
        s.roughness = clamp(properties.y * mr.g, 0.045, 1.0);
        vec4 specular = factor(6);
        float strength = specular.w * layer(SPECULAR).a;
        float ratio = (s.ior - 1.0) / (s.ior + 1.0);
        vec3 dielectric = min(vec3(1.0), ratio * ratio * specular.rgb * layer(SPECULAR_COLOR).rgb);
        s.f0 = mix(dielectric * strength, s.color, metal);
        s.f90 = vec3(mix(strength, 1.0, metal));
        s.dielectric = 1.0 - metal;
    }
    s.medium = factor(7);
    vec4 optics = factor(8);
    s.transmission = clamp(optics.x * layer(TRANSMISSION_MAP).r, 0.0, 1.0);
    s.thickness = max(0.0, optics.y * layer(THICKNESS).g);
    s.dispersion = max(0.0, optics.z);
    s.retro = clamp(optics.w * layer(RETROREFLECTION).r, 0.0, 1.0);
    vec4 film = factor(9);
    float thickness = mix(film.z, film.w, layer(FILM_THICKNESS).g);
    s.film = vec3(thickness > 0.0 ? film.x * layer(IRIDESCENCE).r : 0.0, film.y, thickness);
    vec4 effects = factor(10);
    anisotropy(s, effects.xy);
    s.diffuseTransmission = vec4(back.rgb * layer(TRANSMITTED_COLOR).rgb, effects.w * layer(DIFFUSE_TRANSMISSION).a);
    vec4 scatter = factor(13);
    s.scatter = vec4(scatter.rgb * layer(MULTISCATTER_COLOR).rgb, effects.z * layer(SCATTER_STRENGTH).a);
    s.phase = clamp(scatter.a, -0.9999, 0.9999);
    return s;
}
