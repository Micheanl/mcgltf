uniform sampler2D Sampler9;
SLOT(0) out vec4 fragColor;

vec2 integratedGgx(float nv, float roughness) {
    int state = CLAMP_EDGE | (CLAMP_EDGE << 2) | MIN_LINEAR | MAG_LINEAR;
    vec4 encoded = sampleMap(Sampler9, vec3(nv, roughness, float(state + 1)));
    return encoded.rg * (256.0 / 257.0) + encoded.ba / 257.0;
}

vec3 splitSum(vec2 lut, vec3 f0, vec3 f90, vec3 incident, vec3 diffuse, out vec3 energy) {
    vec3 first = f0 * lut.x + f90 * lut.y;
    float loss = clamp(1.0 - lut.x - lut.y, 0.0, 1.0);
    vec3 average = f0 + (f90 - f0) / 21.0;
    vec3 multiple = first * average * loss / max(vec3(1e-5), 1.0 - average * loss);
    energy = min(vec3(1.0), first + multiple);
    return first * incident + multiple * diffuse;
}

vec3 specularDirection(Surface s, vec3 v) {
    vec3 n = s.normal;
    if (s.anisotropy > 0.0) {
        vec3 projected = v - s.bitangent * dot(v, s.bitangent);
        float weight = 1.0 - s.anisotropy * (1.0 - s.roughness);
        n = unitVector(mix(projected, n, weight * weight * weight * weight), n);
    }
    return reflect(-v, n);
}

vec3 indirect(Surface s, Lobes layers, vec3 v, out float transmission) {
    float nv = clamp(dot(s.normal, v), 0.0, 1.0);
    vec3 irradiance = diffuseLight(s.normal);
    vec3 incident = reflection(s.normal, specularDirection(s, v), s.roughness);
    if (s.retro > 0.0) {
        vec3 returned = reflection(s.normal, specularDirection(s, reflect(-v, s.normal)), s.roughness);
        incident = mix(incident, returned, s.retro);
    }
    vec3 reflectance = s.f0;
    if (s.film.x > 0.0) {
        reflectance = mix(reflectance, thinFilm(s.f0, nv, s.film.z, s.film.y), s.film.x);
    }
    vec3 energy;
    vec3 reflected = splitSum(integratedGgx(nv, s.roughness), reflectance, s.f90, incident, irradiance, energy);
    float remaining = 1.0 - peak(energy);
    vec3 diffuse = layers.front * irradiance;
    if (peak(layers.back) > 0.0) {
        diffuse += layers.back * diffuseLight(-s.normal);
    }
    vec3 result = reflected + remaining * diffuse;
    result = result * layers.underSheen + irradiance * layers.cloth;
    float throughCoat = 1.0;
    if (s.coat > 0.0) {
        float cv = clamp(dot(s.coatNormal, v), 0.0, 1.0);
        vec3 coatIncident = reflection(s.coatNormal, reflect(-v, s.coatNormal), s.coatRoughness);
        vec3 coatEnergy;
        vec3 coat = splitSum(integratedGgx(cv, s.coatRoughness), vec3(0.04), vec3(1.0),
                             coatIncident, irradiance, coatEnergy);
        throughCoat = 1.0 - s.coat * coatEnergy.r;
        result = result * throughCoat + coat * s.coat;
    }
    transmission = layers.transmission * remaining * layers.underSheen * throughCoat;
    return result * (s.occlusion * scene.occlusion);
}

vec3 directLighting(Surface s, Lobes layers, vec3 v) {
    vec3 result = vec3(0.0);
    if (peak(scene.sunlight) > 0.0) {
        vec3 incoming = direct(s, layers, v, scene.sun);
        if (peak(incoming) > 0.0) {
            vec3 bias = dot(s.normal, scene.sun) < 0.0 ? -s.normal : s.normal;
            result += incoming * scene.sunlight * (PI * 0.5 * sunVisibility(bias));
        }
    }
    if (peak(scene.blockLight) > 0.0) {
        result += scene.blockLight * direct(s, layers, v, scene.blockDirection) * (PI * 0.5);
    }
    if (illumination.w > 0) {
        mat3 basis = mat3(ModelViewMat * readMatrix(Sampler4, VIEW_MATRIX));
        int cursor = 0;
        vec3 direction;
        vec3 radiance;
        while (nextLight(cursor, vec3(0.0), direction, radiance)) {
            vec3 l = unitVector(basis * direction, s.normal);
            result += radiance * direct(s, layers, v, l);
        }
    }
    return result;
}

float visibility() {
    vec4 black = vec4(0.0, 0.0, 0.0, FogColor.a);
#ifdef SINGLE_FOG_DISTANCE
    return linear_fog(vec4(1.0), fog_distance(viewPosition, FogShape), FogStart, FogEnd, black).r;
#else
    return apply_fog(vec4(1.0), fog_spherical_distance(viewPosition), fog_cylindrical_distance(viewPosition),
                     FogEnvironmentalStart, FogEnvironmentalEnd, FogRenderDistanceStart, FogRenderDistanceEnd, black).r;
#endif
}

void main() {
    readScene();
    Surface s = readSurface();
    if (s.coverage <= 0.0) discard;
    vec3 v = unitVector(-viewPosition, vec3(0.0, 0.0, 1.0));
    Lobes layers = splitLight(s, v);
    float transmission;
    vec3 light = indirect(s, layers, v, transmission);
    light += directLighting(s, layers, v);
    light += s.emission * layers.underCoat;
    // Captured radiance has already passed through the world's fog.
    vec3 result = mix(linearRgb(FogColor.rgb) * (1.0 - transmission), light, visibility());
#ifdef TRANSMISSION
    if (transmission > 0.0) result += refraction(s, v) * s.color * transmission;
#endif
    result = mix(linearRgb(overlayColor.rgb), result, overlayColor.a);
    if (s.coverage < 1.0) result = mix(sceneColor(scene.uv), result, s.coverage);
    fragColor = vec4(encodeScene(result), 1.0);
}
