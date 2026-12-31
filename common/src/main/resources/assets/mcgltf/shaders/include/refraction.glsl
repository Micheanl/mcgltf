#ifdef TRANSMISSION
// Ignore foreground objects when a distorted ray or rough sample crosses a silhouette.
vec4 transmittedSample(vec2 uv, float front) {
    if (margin(uv) < 0.0) return vec4(0.0);
    float distance = sceneDepth(uv);
    if (distance < front) return vec4(0.0);
    return vec4(sceneColor(uv), 1.0);
}

vec3 transmittedLight(vec2 uv, float blur, vec3 ray) {
    float front = -viewPosition.z;
    vec4 center = transmittedSample(uv, front);
    if (center.a == 0.0 && margin(uv) >= 0.0) {
        // The exit landed on an occluder. Search back towards the visible entry.
        vec2 visible = scene.uv;
        vec2 hidden = uv;
        for (int i = 0; i < 4; ++i) {
            vec2 midpoint = (visible + hidden) * 0.5;
            if (sceneDepth(midpoint) >= front) visible = midpoint;
            else hidden = midpoint;
        }
        uv = visible;
        center = vec4(sceneColor(uv), 1.0);
    }
    float radius = 0.5 * (exp2(blur * log2(float(max(scene.size.x, scene.size.y)))) - 1.0);
    vec4 sum = center * 2.0;
    if (radius > 0.5) {
        vec2 scale = vec2(radius) / vec2(scene.size);
        // Equal-area disk samples with a golden-angle rotation.
        vec2 axis = vec2(1.0, 0.0);
        const mat2 rotation = mat2(-0.73736888, 0.67549029, -0.67549029, -0.73736888);
        for (int tap = 0; tap < 12; ++tap) {
            float r = sqrt((float(tap) + 0.5) / 12.0);
            sum += transmittedSample(uv + axis * scale * r, front);
            axis = rotation * axis;
        }
    }
    float fade = smoothstep(0.0, max(1e-6, min(0.03, length(uv - scene.uv))), margin(uv));
    vec3 sampleColor = sum.rgb / max(sum.a, 1.0);
    if (fade >= 1.0 && sum.a > 0.0) return sampleColor;
    return mix(environmentLight(ray, blur), sampleColor, sum.a > 0.0 ? fade : 0.0);
}

vec3 traceVolume(Surface s, vec3 v, float ior) {
    float eta = gl_FrontFacing || s.thickness == 0.0 ? 1.0 / ior : ior;
    vec3 ray = refract(-v, s.normal, eta);
    if (dot(ray, ray) < 1e-10) return reflection(s.normal, reflect(-v, s.normal), s.roughness);
    float travel = pathLength(ray, s.thickness);
    vec4 exitPoint = ProjMat * vec4(viewPosition + ray * travel, 1.0);
    float blur = s.roughness * clamp(2.0 * (ior - 1.0), 0.0, 1.0);
    vec3 background = exitPoint.w > 0.0 ? transmittedLight(screenPoint(exitPoint), blur, ray)
                                       : environmentLight(ray, blur);
    return background * exp(-opticalDepth(s.medium, travel));
}

vec3 refraction(Surface s, vec3 v) {
    float spread = (s.ior - 1.0) * 0.025 * s.dispersion;
    if (spread <= 0.0 || s.thickness == 0.0) return traceVolume(s, v, s.ior);
    return vec3(traceVolume(s, v, max(1.0, s.ior - spread)).r,
                traceVolume(s, v, s.ior).g,
                traceVolume(s, v, s.ior + spread).b);
}
#endif
