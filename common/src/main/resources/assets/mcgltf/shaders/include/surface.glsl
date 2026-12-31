uniform sampler2D Sampler0;

#ifndef OIT_ALPHA_ONLY
SLOT(0) out vec4 fragColor;

vec4 fogged(vec4 color, vec4 fog) {
#ifdef SINGLE_FOG_DISTANCE
    return linear_fog(color, fogDistance.x, FogStart, FogEnd, fog);
#else
    return apply_fog(color, fogDistance.x, fogDistance.y, FogEnvironmentalStart, FogEnvironmentalEnd,
                     FogRenderDistanceStart, FogRenderDistanceEnd, fog);
#endif
}
#endif

void main() {
    vec4 texel = sampleMap(Sampler0, texCoord);
#ifndef OIT
    float threshold = coverage.x == BLEND || coverage.z > 0.0 || ColorModulator.a < 1.0 ? coverageSample() : 0.0;
#endif
    float alpha = opacity(texel.a, vertexColor.a);
#ifdef OIT_ALPHA_ONLY
    executeAlphaOnlyPhase(gl_FragCoord.z, alpha);
#else
#ifndef OIT
    if (alpha <= 0.0 || (alpha < 1.0 && alpha <= threshold)) discard;
    alpha = 1.0;
#endif
    vec3 albedo = texel.rgb;
    if (any(notEqual(vertexColor.rgb, vec3(1.0)))) {
        albedo = displayRgb(linearRgb(albedo) * max(vertexColor.rgb, vec3(0.0)));
    }
    albedo *= ColorModulator.rgb;
    vec4 color = vec4(shade(albedo), alpha);
#if defined(OIT_ACCUMULATE) && defined(FOG_AFTER_ACCUMULATION)
    color = sampleColorForAccumulation(color);
    fragColor = fogged(color, vec4(FogColor.rgb * color.a, FogColor.a));
#else
    color = fogged(color, FogColor);
#ifdef OIT_ACCUMULATE
    color = sampleColorForAccumulation(color);
#endif
    fragColor = color;
#endif
#endif
}
