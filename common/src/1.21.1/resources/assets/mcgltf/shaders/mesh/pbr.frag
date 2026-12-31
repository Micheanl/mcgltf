#version 460 core

layout(binding = 0) uniform sampler2D baseColorMap;
layout(binding = 1) uniform sampler2D metallicRoughnessMap;
layout(binding = 2) uniform sampler2D normalMap;
layout(binding = 3) uniform sampler2D occlusionMap;
layout(binding = 4) uniform sampler2D emissiveMap;
layout(binding = 5) uniform sampler2D brdfLut;
layout(binding = 6) uniform sampler2D lightMap;
layout(binding = 7) uniform sampler2D overlayMap;
layout(binding = 8) uniform sampler2DShadow shadowMap;
layout(binding = 9) uniform sampler2D radianceMap;
layout(binding = 10) uniform sampler2D irradianceMap;
layout(binding = 11) uniform sampler2D sceneColorMap;
layout(binding = 12) uniform sampler2D sceneDepthMap;

uniform vec4 baseColorFactor;
uniform vec4 emissiveFactor;
uniform vec4 mrnoFactor;
uniform vec4 alphaParams;
uniform vec4 uvOffsetScale[5];
uniform vec4 uvRotSet[5];
uniform vec4 sunDirVis;
uniform vec4 skyColor;
uniform mat3 viewToWorld;
uniform vec4 fogParams;
uniform vec4 fogColor;
uniform mat4 shadowMatrix;
uniform vec4 shadowParams;
uniform mat4 projMat;
uniform vec4 extCoat;
uniform vec4 extSheen;
uniform vec4 extAnisoIrid;
uniform vec4 extOptics;
uniform vec4 extScatter;
uniform int pbrMode;
uniform int packEncoding;
uniform int envReady;
uniform int sceneReady;
uniform int outRoles[5];

in VertexData {
    vec3 viewPos;
    vec3 normal;
    vec4 tangent;
    vec2 uv0;
    vec2 uv1;
    vec4 color;
    vec4 light;
} vIn;

layout(location = 0) out vec4 fragOut0;
layout(location = 1) out vec4 fragOut1;
layout(location = 2) out vec4 fragOut2;
layout(location = 3) out vec4 fragOut3;
layout(location = 4) out vec4 fragOut4;

const float PI = 3.14159265359;

vec3 toLinear(vec3 c) {
    return mix(pow((c + 0.055) / 1.055, vec3(2.4)), c / 12.92, lessThanEqual(c, vec3(0.04045)));
}

vec3 toSrgb(vec3 c) {
    c = clamp(c, 0.0, 1.0);
    return mix(1.055 * pow(c, vec3(1.0 / 2.4)) - 0.055, c * 12.92, lessThanEqual(c, vec3(0.0031308)));
}

vec2 environmentUv(vec3 dir) {
    float phi = atan(dir.z, dir.x);
    float theta = acos(clamp(dir.y, -1.0, 1.0));
    return vec2(phi / (2.0 * PI) + 0.5, theta / PI);
}

vec3 conductor(int id) {
    const vec3 f0[8] = vec3[8](
        vec3(0.531229, 0.512357, 0.495829),
        vec3(0.944230, 0.776102, 0.373402),
        vec3(0.912298, 0.913851, 0.919681),
        vec3(0.555597, 0.554537, 0.554779),
        vec3(0.925952, 0.720902, 0.504154),
        vec3(0.632484, 0.625937, 0.641479),
        vec3(0.678849, 0.642401, 0.588410),
        vec3(0.962000, 0.949468, 0.922116)
    );
    return id >= 230 && id <= 237 ? f0[id - 230] : vec3(1.0);
}

vec2 transformUv(int slot) {
    vec2 uv = uvRotSet[slot].z > 0.5 ? vIn.uv1 : vIn.uv0;
    vec2 scaled = uv * uvOffsetScale[slot].zw;
    float s = uvRotSet[slot].x;
    float c = uvRotSet[slot].y;
    return uvOffsetScale[slot].xy + vec2(c * scaled.x - s * scaled.y, s * scaled.x + c * scaled.y);
}

float filteredRoughness(float roughness, vec3 n) {
    vec3 dx = dFdx(n);
    vec3 dy = dFdy(n);
    float variance = min(0.04, 0.12 * (dot(dx, dx) + dot(dy, dy)));
    float alpha = roughness * roughness;
    return sqrt(sqrt(min(1.0, alpha * alpha + variance)));
}

float distributionGgx(float nh, float a2) {
    float d = (nh * a2 - nh) * nh + 1.0;
    return a2 / max(PI * d * d, 1e-7);
}

float distributionAniso(float nh, float th, float bh, float at, float ab) {
    float a2 = at * ab;
    vec3 v = vec3(ab * th, at * bh, a2 * nh);
    float v2 = dot(v, v);
    float w2 = a2 / max(v2, 1e-7);
    return a2 * w2 * w2 / PI;
}

float visibilitySmith(float nv, float nl, float a2) {
    float gv = nl * sqrt(nv * nv * (1.0 - a2) + a2);
    float gl = nv * sqrt(nl * nl * (1.0 - a2) + a2);
    return 0.5 / max(gv + gl, 1e-5);
}

vec3 fresnelSchlick(float vh, vec3 f0) {
    float f = pow(clamp(1.0 - vh, 0.0, 1.0), 5.0);
    return f0 + (1.0 - f0) * f;
}

vec3 thinFilmFresnel(vec3 f0, float vh, float thickness, float ior) {
    float cosTheta = sqrt(max(0.0, 1.0 - (1.0 - vh * vh) / (ior * ior)));
    float opd = 2.0 * ior * thickness * cosTheta;
    vec3 phase = cos(2.0 * PI * opd / vec3(650.0, 510.0, 475.0));
    return clamp(f0 * (1.0 + 0.45 * phase) + 0.12 * max(phase, vec3(0.0)), vec3(0.0), vec3(1.0));
}

float charlieD(float roughness, float nh) {
    float invR = 1.0 / max(roughness, 0.07);
    float sin2h = max(1.0 - nh * nh, 1e-4);
    return (2.0 + invR) * pow(sin2h, invR * 0.5) / (2.0 * PI);
}

vec2 sampleBrdf(float nv, float roughness) {
    vec4 encoded = texture(brdfLut, vec2(clamp(nv, 0.0, 1.0), clamp(roughness, 0.0, 1.0)));
    return encoded.rg * (256.0 / 257.0) + encoded.ba / 257.0;
}

vec3 decodePackColor(vec3 c) {
    if (packEncoding == 1) return c * c * 4.0;
    if (packEncoding == 2) return max(c, vec3(0.0)) * 4.0;
    if (packEncoding == 3) return pow(max(c, vec3(0.0)), vec3(2.2));
    return toLinear(c);
}

vec3 encodePackColor(vec3 linearColor) {
    if (packEncoding == 1) return sqrt(max(linearColor * 0.25, vec3(0.0)));
    if (packEncoding == 2) return max(linearColor * 0.25, vec3(0.0));
    if (packEncoding == 3) return pow(max(linearColor, vec3(0.0)), vec3(1.0 / 2.2));
    return toSrgb(linearColor);
}

float sampleIrisShadow(vec3 playerPos, vec3 worldNormal, float nl) {
    if (shadowParams.z < 0.5) return 1.0;
    vec3 offsetPos = playerPos + worldNormal * (0.04 + 0.08 * (1.0 - nl));
    vec4 clip = shadowMatrix * vec4(offsetPos, 1.0);
    if (abs(clip.w) < 1e-6) return 1.0;
    vec3 sp = clip.xyz / clip.w;
    float distb = length(sp.xy);
    float bias = shadowParams.x;
    float distort = distb * bias + (1.0 - bias);
    sp.xy /= max(distort, 1e-4);
    sp.z *= 0.2;
    sp = sp * 0.5 + 0.5;
    float edge = 0.5 - max(abs(sp.x - 0.5), abs(sp.y - 0.5));
    if (edge <= 0.0 || sp.z <= 0.0 || sp.z >= 1.0) return 1.0;

    float depthBias = (0.00045 + 0.0009 * (1.0 - nl)) * max(distort, 0.25);
    float refZ = sp.z - depthBias;
    float texel = shadowParams.y * 1.25;
    const vec2 offsets[9] = vec2[9](
        vec2( 0.0,  0.0),
        vec2( 0.0,  1.0),
        vec2( 0.7,  0.7),
        vec2( 1.0,  0.0),
        vec2( 0.7, -0.7),
        vec2( 0.0, -1.0),
        vec2(-0.7, -0.7),
        vec2(-1.0,  0.0),
        vec2(-0.7,  0.7)
    );
    float sum = 0.0;
    for (int i = 0; i < 9; ++i) {
        sum += texture(shadowMap, vec3(sp.xy + offsets[i] * texel, refZ));
    }
    return mix(1.0, sum / 9.0, smoothstep(0.0, 0.06, edge));
}

vec3 fallbackEnvironment(vec3 worldDir, vec3 sky, vec3 ambient, float roughness, vec3 sunWorld, vec3 sunLight) {
    float horizon = smoothstep(-0.25, 0.65, worldDir.y);
    vec3 ground = ambient * 0.55;
    vec3 zenith = mix(sky * 0.9 + ambient * 0.2, sky * 1.35 + vec3(0.06, 0.08, 0.12), smoothstep(0.0, 0.9, worldDir.y));
    vec3 env = mix(ground, zenith, horizon);
    float sunDot = max(dot(worldDir, sunWorld), 0.0);
    float sunTight = mix(48.0, 4.0, roughness);
    env += sunLight * pow(sunDot, sunTight) * mix(1.25, 0.12, roughness);
    return mix(env, ambient, roughness * roughness * 0.85);
}

vec3 sampleScreenReflection(vec3 origin, vec3 reflView, float roughness, vec3 fallback) {
    if (sceneReady == 0 || roughness >= 0.45) return fallback;
    vec4 startClip = projMat * vec4(origin, 1.0);
    if (startClip.w <= 0.01) return fallback;
    vec4 deltaClip = projMat * vec4(reflView, 0.0);
    float stride = max(0.05, -origin.z * 0.06);
    float t = stride;
    for (int i = 0; i < 10; ++i) {
        vec4 clip = startClip + deltaClip * t;
        if (clip.w <= 0.01) break;
        vec3 ndc = clip.xyz / clip.w;
        vec2 uv = ndc.xy * 0.5 + 0.5;
        float edge = 0.5 - max(abs(uv.x - 0.5), abs(uv.y - 0.5));
        if (edge <= 0.0) break;
        float sceneZ = textureLod(sceneDepthMap, uv, 0.0).r;
        float rayZ = ndc.z * 0.5 + 0.5;
        float diff = rayZ - sceneZ;
        if (sceneZ < 0.9999 && diff > 0.0 && diff < 0.035) {
            vec3 hitColor = decodePackColor(textureLod(sceneColorMap, uv, roughness * 4.0).rgb);
            hitColor = clamp(hitColor, vec3(0.0), vec3(12.0));
            float fade = smoothstep(0.0, 0.12, edge) * (1.0 - smoothstep(0.15, 0.45, roughness));
            return mix(fallback, hitColor, fade * 0.75);
        }
        t += stride;
        stride *= 1.45;
    }
    return fallback;
}

vec2 encodeBslNormal(vec3 n) {
    float f = sqrt(max(n.z * 8.0 + 8.0, 1e-5));
    return n.xy / f + 0.5;
}

vec4 packSlotValue(int role, vec4 colorOut, vec3 viewNormal, vec3 worldNormal, float skyFactor) {
    if (role == 1) return colorOut;
    if (role == 2) return vec4(0.0, 0.0, 0.25, 1.0);
    if (role == 3) return vec4(encodeBslNormal(viewNormal), float(gl_FragCoord.z < 1.0), 1.0);
    if (role == 4) return vec4(0.0, 254.0 / 255.0, skyFactor, 1.0);
    if (role == 5) return vec4(worldNormal, 0.0);
    if (role == 6) return vec4(0.0, 0.0, 0.0, 1.0);
    return vec4(0.0);
}

void main() {
    int mapMask = int(alphaParams.w + 0.5);
    vec2 baseUv = transformUv(0);
    vec4 base = baseColorFactor * vIn.color;
    if ((mapMask & 1) != 0) {
        vec4 tex = texture(baseColorMap, baseUv);
        base.rgb *= toLinear(tex.rgb);
        base.a *= tex.a;
    }
    int mode = int(alphaParams.y + 0.5);
    if (mode == 1 && base.a < alphaParams.x) discard;
    float alpha = mode == 2 ? base.a : 1.0;

    vec4 overlay = texelFetch(overlayMap, ivec2(vIn.light.zw), 0);
    vec2 lightCoord = clamp((vIn.light.xy + 8.0) / 256.0, 0.5 / 16.0, 15.5 / 16.0);
    vec3 worldLight = toLinear(texture(lightMap, lightCoord).rgb);
    vec3 blockLight = toLinear(texture(lightMap, vec2(lightCoord.x, 0.5 / 16.0)).rgb);
    float skyFactor = clamp(vIn.light.y / 240.0, 0.0, 1.0);

    vec3 geoN = normalize(vIn.normal);
    if (!gl_FrontFacing) geoN = -geoN;
    vec3 n = geoN;
    vec3 t = normalize(vIn.tangent.xyz - geoN * dot(geoN, vIn.tangent.xyz));
    vec3 b = cross(geoN, t) * (gl_FrontFacing ? vIn.tangent.w : -vIn.tangent.w);

    vec3 result;
    if (alphaParams.z > 0.5) {
        result = base.rgb;
    } else {
        float metallic = mrnoFactor.x;
        float roughness = mrnoFactor.y;
        float occlusion = 1.0;
        vec3 f0 = vec3(0.04);
        vec3 backDiffuse = extScatter.rgb * extScatter.w;
        vec3 emissive = emissiveFactor.rgb;

        if (pbrMode == 1) {
            metallic = 0.0;
            roughness = 1.0;
            if ((mapMask & 2) != 0) {
                vec4 spec = texture(metallicRoughnessMap, baseUv);
                roughness = max(0.045, 1.0 - spec.r);
                int matId = int(spec.g * 255.0 + 0.5);
                if (matId >= 230) {
                    metallic = 1.0;
                    f0 = base.rgb * conductor(matId);
                } else {
                    f0 = vec3(max(0.02, spec.g));
                    float scatter = max(0.0, (spec.b * 255.0 - 65.0) / 190.0);
                    backDiffuse += base.rgb * scatter;
                }
                if (spec.a < 254.5 / 255.0) {
                    emissive = base.rgb * min(1.0, spec.a * (255.0 / 254.0)) * 2.5;
                }
            }
            if ((mapMask & 4) != 0) {
                vec4 nmTex = texture(normalMap, baseUv);
                vec3 nm = vec3(nmTex.xy * 2.0 - 1.0, 0.0);
                if (nm.x + nm.y > -1.999) {
                    if (dot(nm.xy, nm.xy) > 1.0) nm.xy = normalize(nm.xy);
                    nm.z = sqrt(max(0.0, 1.0 - dot(nm.xy, nm.xy)));
                    n = normalize(t * nm.x + b * nm.y + geoN * nm.z);
                    occlusion = nmTex.b;
                }
            }
        } else if (pbrMode == 2) {
            metallic = 0.0;
            roughness = 1.0;
            if ((mapMask & 2) != 0) {
                vec4 spec = texture(metallicRoughnessMap, baseUv);
                roughness = max(0.045, 1.0 - spec.r);
                metallic = spec.g;
                f0 = mix(vec3(0.04), base.rgb, metallic);
                emissive = base.rgb * spec.b * 2.5;
            }
            if ((mapMask & 4) != 0) {
                vec3 nm = texture(normalMap, baseUv).xyz * 2.0 - 1.0;
                if (nm.x + nm.y > -1.999) {
                    n = normalize(t * nm.x + b * nm.y + geoN * nm.z);
                }
            }
        } else {
            if ((mapMask & 2) != 0) {
                vec4 mr = texture(metallicRoughnessMap, transformUv(1));
                roughness *= mr.g;
                metallic *= mr.b;
            }
            metallic = clamp(metallic, 0.0, 1.0);
            float ior = max(1.0, extOptics.y);
            float dielecF0 = pow((ior - 1.0) / (ior + 1.0), 2.0);
            f0 = mix(vec3(dielecF0), base.rgb, metallic);
            if ((mapMask & 4) != 0) {
                vec3 nm = texture(normalMap, transformUv(2)).xyz * 2.0 - 1.0;
                nm.xy *= mrnoFactor.z;
                n = normalize(t * nm.x + b * nm.y + geoN * nm.z);
            }
            if ((mapMask & 8) != 0) {
                float occ = texture(occlusionMap, transformUv(3)).r;
                occlusion = 1.0 + mrnoFactor.w * (occ - 1.0);
            }
            if ((mapMask & 16) != 0) {
                emissive *= toLinear(texture(emissiveMap, transformUv(4)).rgb);
            }
        }

        roughness = clamp(filteredRoughness(clamp(roughness, 0.045, 1.0), n), 0.045, 1.0);
        vec3 v = normalize(-vIn.viewPos);
        float nv = max(dot(n, v), 1e-4);
        float transmission = clamp(extOptics.x, 0.0, 1.0);
        vec3 diffuseColor = base.rgb * (1.0 - metallic) * (1.0 - transmission);
        float a = roughness * roughness;
        float a2 = a * a;

        vec3 sunView = normalize(sunDirVis.xyz);
        vec3 sunWorld = normalize(viewToWorld * sunView);
        vec3 worldN = normalize(viewToWorld * n);
        vec3 playerPos = viewToWorld * vIn.viewPos;
        float rawNl = dot(n, sunView);
        float nl = max(rawNl, 0.0);
        float shadowVis = sampleIrisShadow(playerPos, worldN, nl);

        vec3 skyLin = toLinear(max(skyColor.rgb, vec3(0.0)));
        float sunVis = sunDirVis.w * skyFactor * shadowVis;
        vec3 sunLight = max(vec3(0.0), worldLight - blockLight) * sunVis * 2.2;
        vec3 ambient = max(worldLight * mix(0.42, 0.68, shadowVis), blockLight * 0.88);

        vec3 anisoT = t;
        vec3 anisoB = b;
        float aniso = extAnisoIrid.x;
        if (aniso > 0.001) {
            float ang = extAnisoIrid.y;
            float ca = cos(ang);
            float sa = sin(ang);
            anisoT = normalize(t * ca + b * sa);
            anisoB = cross(n, anisoT);
        }

        vec3 direct = vec3(0.0);
        if (nl > 0.0 && max(sunLight.r, max(sunLight.g, sunLight.b)) > 1e-4) {
            vec3 h = normalize(v + sunView);
            float nh = max(dot(n, h), 0.0);
            float vh = max(dot(v, h), 0.0);
            float d = aniso > 0.001
                    ? distributionAniso(nh, dot(anisoT, h), dot(anisoB, h), mix(a, 1.0, aniso * aniso), a)
                    : distributionGgx(nh, a2);
            float vis = visibilitySmith(nv, nl, a2);
            vec3 f = fresnelSchlick(vh, f0);
            if (extAnisoIrid.z > 0.001) {
                f = mix(f, thinFilmFresnel(f, vh, extAnisoIrid.w, 1.3), extAnisoIrid.z);
            }
            vec3 spec = d * vis * f;
            vec3 diff = diffuseColor * (1.0 - f) / PI;
            direct += (diff + spec) * sunLight * nl * PI;
            if (extSheen.w > 0.001) {
                direct += extSheen.rgb * charlieD(extSheen.w, nh) * 0.25 * sunLight * nl;
            }
            if (extOptics.z > 0.001) {
                direct += base.rgb * extOptics.z * pow(max(dot(v, sunView), 0.0), 24.0) * sunLight * nl;
            }
        } else if (rawNl < 0.0) {
            direct += backDiffuse * (-rawNl) * sunLight;
        }

        vec3 fillDir = normalize(vec3(0.2, 0.85, 0.45));
        float nlFill = max(dot(n, fillDir), 0.0);
        if (nlFill > 0.0) {
            vec3 hFill = normalize(v + fillDir);
            float nhFill = max(dot(n, hFill), 0.0);
            float vhFill = max(dot(v, hFill), 0.0);
            vec3 fFill = fresnelSchlick(vhFill, f0);
            vec3 specFill = distributionGgx(nhFill, a2) * visibilitySmith(nv, nlFill, a2) * fFill;
            direct += specFill * (ambient * 0.35 + blockLight * 0.45) * nlFill * PI;
        }

        vec2 lut = sampleBrdf(nv, roughness);
        vec3 first = f0 * lut.x + lut.y;
        float loss = clamp(1.0 - lut.x - lut.y, 0.0, 1.0);
        vec3 fAvg = f0 + (1.0 - f0) / 21.0;
        vec3 multi = first * fAvg * loss / max(vec3(1e-5), 1.0 - fAvg * loss);
        vec3 energy = min(vec3(1.0), first + multi);

        vec3 reflView = reflect(-v, n);
        vec3 reflWorld = normalize(viewToWorld * reflView);
        vec3 envSpec;
        vec3 envDiff;
        if (envReady != 0) {
            float skyScale = mix(0.22, 1.0, skyFactor * skyFactor);
            envSpec = textureLod(radianceMap, environmentUv(reflWorld), roughness * 5.0).rgb * skyScale + blockLight * 0.35;
            envDiff = texture(irradianceMap, environmentUv(worldN)).rgb * skyScale * 0.65 + ambient * 0.65;
        } else {
            envSpec = fallbackEnvironment(reflWorld, skyLin * skyFactor, ambient, roughness, sunWorld, sunLight);
            envDiff = mix(ambient * 0.85, max(ambient, skyLin * skyFactor * 0.75 + blockLight), smoothstep(-0.3, 0.7, worldN.y));
        }
        envSpec = sampleScreenReflection(vIn.viewPos + n * 0.01, reflView, roughness, envSpec);
        vec3 indirect = (first * envSpec + multi * envDiff + (1.0 - energy) * diffuseColor * envDiff) * occlusion;
        if (extSheen.w > 0.001) {
            indirect += extSheen.rgb * pow(1.0 - nv, mix(5.0, 1.0, extSheen.w)) * envDiff * occlusion;
        }

        result = direct + indirect + emissive;

        if (transmission > 0.001 && sceneReady != 0) {
            vec3 refr = refract(-v, n, 1.0 / max(1.0, extOptics.y));
            vec4 refrClip = projMat * vec4(vIn.viewPos + refr * max(0.05, extOptics.w), 1.0);
            vec2 refrUv = clamp(refrClip.xy / max(refrClip.w, 1e-4) * 0.5 + 0.5, vec2(0.002), vec2(0.998));
            vec3 bg = decodePackColor(textureLod(sceneColorMap, refrUv, roughness * 4.0).rgb);
            result += base.rgb * transmission * (1.0 - energy) * bg;
        }

        if (extCoat.x > 0.001) {
            float coatRough = clamp(filteredRoughness(max(0.045, extCoat.y), geoN), 0.045, 1.0);
            float ca2 = coatRough * coatRough * coatRough * coatRough;
            float coatNv = max(dot(geoN, v), 1e-4);
            float coatF = 0.04 + 0.96 * pow(1.0 - coatNv, 5.0);
            vec3 coatSpec = vec3(0.0);
            float coatNl = max(dot(geoN, sunView), 0.0);
            if (coatNl > 0.0) {
                vec3 h = normalize(v + sunView);
                float nh = max(dot(geoN, h), 0.0);
                coatSpec += distributionGgx(nh, ca2) * visibilitySmith(coatNv, coatNl, ca2) * coatF * sunLight * coatNl * PI;
            }
            vec3 coatRefl = normalize(viewToWorld * reflect(-v, geoN));
            vec3 coatEnv = envReady != 0
                    ? textureLod(radianceMap, environmentUv(coatRefl), coatRough * 5.0).rgb * mix(0.22, 1.0, skyFactor * skyFactor)
                    : fallbackEnvironment(coatRefl, skyLin * skyFactor, ambient, coatRough, sunWorld, sunLight);
            coatSpec += coatEnv * coatF;
            result = result * (1.0 - extCoat.x * coatF) + coatSpec * extCoat.x;
        }
    }

    float dist = fogParams.z > 0.5 ? max(length(vIn.viewPos.xz), abs(vIn.viewPos.y)) : length(vIn.viewPos);
    float fogFactor = fogParams.y > fogParams.x
            ? smoothstep(fogParams.x, fogParams.y, dist) * fogParams.w : 0.0;
    result = mix(result, toLinear(fogColor.rgb), clamp(fogFactor, 0.0, 1.0));
    result = mix(toLinear(overlay.rgb), result, overlay.a);

    vec4 colorOut = vec4(encodePackColor(result), alpha);
    vec3 worldNormal = normalize(viewToWorld * n);
    fragOut0 = packSlotValue(outRoles[0], colorOut, n, worldNormal, skyFactor);
    fragOut1 = packSlotValue(outRoles[1], colorOut, n, worldNormal, skyFactor);
    fragOut2 = packSlotValue(outRoles[2], colorOut, n, worldNormal, skyFactor);
    fragOut3 = packSlotValue(outRoles[3], colorOut, n, worldNormal, skyFactor);
    fragOut4 = packSlotValue(outRoles[4], colorOut, n, worldNormal, skyFactor);
}
