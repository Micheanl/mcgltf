// RenderMesh spectral fit, directional sheen albedo and two-flux volume model.
vec3 spectralColor(vec4 bands) {
    vec3 xyz = bands.xyz + vec3(bands.w, 0.0, 0.0);
    return vec3(dot(xyz, vec3(3.2404542, -1.5371385, -0.4985314)),
                dot(xyz, vec3(-0.9692660, 1.8760108, 0.0415560)),
                dot(xyz, vec3(0.0556434, -0.2040259, 1.0572252)));
}

vec3 thinFilm(vec3 substrate, float nv, float thickness, float filmIor) {
    float eta = mix(1.0, filmIor, smoothstep(0.0, 0.03, thickness));
    float cosine = sqrt(max(0.0, 1.0 - (1.0 - nv * nv) / (eta * eta)));
    float outer = (eta - 1.0) / (eta + 1.0);
    vec3 base = sqrt(clamp(substrate, 0.0, 0.9999));
    vec3 inner = (base - outer) / (1.0 - base * outer);
    float front = mix(outer * outer, 1.0, pow(1.0 - nv, 5.0));
    vec3 rear = mix(inner * inner, vec3(1.0), pow(1.0 - cosine, 5.0));
    vec3 bounce = clamp(front * rear, 1e-5, 0.9999);
    float through = 1.0 - front;
    vec3 reflected = through * through * rear / (1.0 - bounce);
    float phase = min(100.0, (0.0125663706 * thickness * cosine) * eta);
    vec4 wave = cos(phase * vec4(1.6810, 1.7953, 2.2084, 2.2399));
    vec4 spread = exp2((-phase * phase) * vec4(0.0062436956, 0.0134237003, 0.0095392439, 0.0065328117));
    const vec4 gain = vec4(0.8465900, 1.0002219, 1.0011225, 0.1538683);
    vec3 polarity = mix(vec3(-1.0), vec3(1.0), lessThan(base, vec3(outer)));
    vec3 first = spectralColor(gain * spread * wave * polarity.xyzx);
    spread *= spread;
    vec3 second = spectralColor(gain * spread * spread * (2.0 * wave * wave - 1.0));
    vec3 interference = first * sqrt(bounce) + second * bounce;
    return clamp(front + reflected + 2.0 * (reflected - through) * interference, 0.0, 1.0);
}

float sheenEnergy(float nv, float roughness) {
    float f = sqrt(nv / roughness);
    vec4 r = vec4(1.0, roughness, roughness * roughness, roughness * roughness * roughness);
    float energy = dot(r, vec4(-0.258442, -0.719758, -5.639808, 3.821057));
    energy = energy * f + dot(r, vec4(0.656896, 2.086272, 7.985640, -6.133588));
    energy = energy * f + dot(r, vec4(-2.173666, -0.976857, -3.221910, 2.800273));
    energy = energy * f + dot(r, vec4(-0.475230, 0.572611, -0.365408, -0.140747));
    energy = energy * f + dot(r, vec4(-1.322602, 0.016748, 1.127153, -0.470561));
    return exp2(energy) / roughness;
}

vec3 singleAlbedo(vec3 color, float g) {
    vec3 s = 4.09712 + color * 4.20863 - sqrt(9.59217 + color * (41.6808 + 17.7126 * color));
    s = mix(clamp(s, 0.0, 1.0), vec3(1.0), lessThanEqual(color, vec3(0.0)));
    return clamp((1.0 - s * s) / (1.0 - g * s * s), 0.0, 1.0);
}

void slabFlux(vec3 opticalDepth, vec3 albedo, float g, out vec3 front, out vec3 back) {
    vec3 loss = 1.0 - albedo;
    vec3 swapRate = 0.5 * (1.0 - g) * albedo;
    vec3 rate = sqrt(loss * (loss + 2.0 * swapRate));
    vec3 t = exp(-rate * opticalDepth);
    vec3 integral = mix((1.0 - t * t) / max(rate, vec3(1e-7)), 2.0 * opticalDepth,
        lessThan(rate * opticalDepth, vec3(1e-4)));
    vec3 scale = 1.0 / (1.0 + t * t + (loss + swapRate) * integral);
    front = swapRate * integral * scale;
    back = max(2.0 * t * scale - exp(-opticalDepth), vec3(0.0));
    back = mix(back, vec3(0.0), equal(albedo, vec3(0.0)));
}

float power5(float x) {
    float a = x * x;
    return a * a * x;
}

vec3 fresnel(Surface s, float cosine) {
    vec3 f = mix(s.f0, s.f90, power5(1.0 - cosine));
    if (s.film.x > 0.0) {
        vec3 film = thinFilm(s.f0, cosine, s.film.z, s.film.y);
        f = mix(f, film, s.film.x);
    }
    return clamp(f, 0.0, 1.0);
}

float pathLength(vec3 ray, float thickness) {
    vec3 local = objectFromView * ray;
    float squared = dot(local, local);
    return squared > 1e-30 ? thickness * inversesqrt(squared) : 0.0;
}

vec3 opticalDepth(vec4 medium, float distance) {
    if (distance <= 0.0 || medium.w >= 1e30) return vec3(0.0);
    vec3 color = clamp(medium.rgb, vec3(1e-30), vec3(1.0));
    return min(vec3(1e6), -log(color) * (distance / max(medium.w, 1e-30)));
}

struct Lobes {
    vec3 front;
    vec3 back;
    vec3 cloth;
    float underSheen;
    float underCoat;
    float transmission;
};

Lobes splitLight(Surface s, vec3 v) {
    Lobes layers;
    float diffuse = s.dielectric * (1.0 - s.transmission);
    float back = clamp(s.diffuseTransmission.a, 0.0, 1.0);
    vec3 depth = opticalDepth(s.medium, pathLength(s.normal, s.thickness));
    layers.front = s.color * (diffuse * (1.0 - back));
    layers.back = s.diffuseTransmission.rgb * exp(-depth) * (diffuse * back);
    layers.transmission = s.transmission * s.dielectric;
    if (s.scatter.a > 0.0 && layers.transmission > 0.0) {
        vec3 color = clamp(s.scatter.rgb * s.scatter.a, 0.0, 1.0);
        vec3 reflected;
        vec3 transmitted;
        if (s.thickness > 0.0) {
            slabFlux(depth, singleAlbedo(color, s.phase), s.phase, reflected, transmitted);
        } else {
            reflected = color * (0.5 - 0.5 * s.phase);
            transmitted = color - reflected;
        }
        layers.front += layers.transmission * reflected;
        layers.back += layers.transmission * transmitted;
        if (s.thickness == 0.0) layers.transmission *= 1.0 - s.scatter.a;
    }
    layers.cloth = vec3(0.0);
    layers.underSheen = 1.0;
    if (peak(s.sheen) > 0.0) {
        float nv = max(dot(s.normal, v), 0.0);
        float reflectance = clamp(sheenEnergy(nv, s.sheenRoughness), 0.0, 1.0);
        layers.cloth = s.sheen * reflectance;
        layers.underSheen = 1.0 - peak(layers.cloth);
    }
    float nv = clamp(dot(s.coatNormal, v), 0.0, 1.0);
    layers.underCoat = 1.0 - s.coat * (0.04 + 0.96 * power5(1.0 - nv));
    return layers;
}

// D and height-correlated Smith visibility. The common 1/pi is applied once per light.
float ggx(float alpha, float nv, float nl, float nh) {
    float a2 = alpha * alpha;
    float d = (1.0 - nh * nh) + a2 * nh * nh;
    float gv = nl * sqrt(a2 + nv * nv * (1.0 - a2));
    float gl = nv * sqrt(a2 + nl * nl * (1.0 - a2));
    return a2 / (d * d) * (0.5 / max(gv + gl, 1e-6));
}

vec2 localPlane(Surface s, vec3 direction) {
    return vec2(dot(s.tangent, direction), dot(s.bitangent, direction));
}

float anisotropicGgx(Surface s, vec3 v, vec3 l, vec3 h, float nv, float nl, float nh) {
    vec2 slope = localPlane(s, h) / s.alpha;
    float d = dot(slope, slope) + nh * nh;
    float distribution = 1.0 / max(s.alpha.x * s.alpha.y * d * d, 1e-10);
    float gv = nl * length(vec3(localPlane(s, v) * s.alpha, nv));
    float gl = nv * length(vec3(localPlane(s, l) * s.alpha, nl));
    return distribution * (0.5 / max(gv + gl, 1e-6));
}

vec3 reflected(Surface s, vec3 diffuse, vec3 v, vec3 l, float nv, float nl) {
    vec3 h = unitVector(v + l, s.normal);
    float nh = clamp(dot(s.normal, h), 0.0, 1.0);
    float vh = clamp(dot(v, h), 0.0, 1.0);
    float highlight = s.anisotropy > 0.0 ? anisotropicGgx(s, v, l, h, nv, nl, nh) : ggx(s.alpha.y, nv, nl, nh);
    vec3 f = fresnel(s, vh);
    return (diffuse * (1.0 - peak(f)) + f * highlight) * nl;
}

vec3 direct(Surface s, Lobes lobes, vec3 v, vec3 l) {
    float nv = clamp(dot(s.normal, v), 1e-4, 1.0);
    float nl = dot(s.normal, l);
    vec3 result = lobes.back * (max(-nl, 0.0) * (1.0 - peak(fresnel(s, nv))));
    vec3 h = unitVector(v + l, s.normal);
    if (nl > 0.0) {
        result = reflected(s, lobes.front, v, l, nv, nl);
        if (s.retro > 0.0) {
            vec3 delta = nv * v - nl * l;
            float width = s.alpha.y;
            float d = mix(width, 1.0, min(1.0, dot(delta, delta)));
            vec3 retro = reflected(s, lobes.front * (width / (d * d)), reflect(-v, s.normal), l, nv, nl);
            result = mix(result, retro, s.retro);
        }
        if (peak(s.sheen) > 0.0) {
            float nh = max(0.0, dot(s.normal, h));
            float invAlpha = 1.0 / (s.sheenRoughness * s.sheenRoughness);
            float charlie = (2.0 + invAlpha) * pow(max(0.0, 1.0 - nh * nh), 0.5 * invAlpha);
            float visibility = 0.125 / max(nl + nv - nl * nv, 1e-5);
            float reflectedSheen = sheenEnergy(nl, s.sheenRoughness);
            float weight = min(lobes.underSheen, 1.0 - peak(s.sheen) * min(1.0, reflectedSheen));
            result = result * weight + s.sheen * (nl * charlie * visibility / max(1.0, reflectedSheen));
        }
    }
    if (s.coat > 0.0) {
        result *= lobes.underCoat;
        float cl = max(dot(s.coatNormal, l), 0.0);
        if (cl > 0.0) {
            float cv = clamp(dot(s.coatNormal, v), 1e-4, 1.0);
            float ch = clamp(dot(s.coatNormal, h), 0.0, 1.0);
            float f = 0.04 + 0.96 * power5(1.0 - clamp(dot(v, h), 0.0, 1.0));
            result += vec3(cl * s.coat * f * ggx(s.coatRoughness * s.coatRoughness, cv, cl, ch));
        }
    }
    return result / PI;
}
