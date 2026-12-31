#version 150
#define SINGLE_FOG_DISTANCE
#define PHYSICAL
#define TRANSMISSION

#moj_import <minecraft:fog.glsl>
#moj_import <minecraft:light.glsl>

uniform mat4 ProjMat;
uniform mat4 ModelViewMat;
uniform int FogShape;
uniform vec3 Light0_Direction;
uniform vec3 Light1_Direction;
uniform vec4 ColorModulator;
uniform float FogStart;
uniform float FogEnd;
uniform vec4 FogColor;

#moj_import <mcgltf:varying.glsl>
#moj_import <mcgltf:table.glsl>
#moj_import <mcgltf:sampling.glsl>
#moj_import <mcgltf:lighting.glsl>
#moj_import <mcgltf:material.glsl>
#moj_import <mcgltf:microfacet.glsl>
#moj_import <mcgltf:environment.glsl>
#moj_import <mcgltf:refraction.glsl>
#moj_import <mcgltf:physical.glsl>
