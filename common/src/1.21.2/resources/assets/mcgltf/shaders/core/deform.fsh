#version 150
#define SINGLE_FOG_DISTANCE

#moj_import <minecraft:fog.glsl>

uniform vec4 ColorModulator;
uniform float FogStart;
uniform float FogEnd;
uniform vec4 FogColor;

#moj_import <mcgltf:varying.glsl>
#moj_import <mcgltf:table.glsl>
#moj_import <mcgltf:sampling.glsl>
#moj_import <mcgltf:transparency.glsl>
#moj_import <mcgltf:lighting.glsl>
#moj_import <mcgltf:surface.glsl>
