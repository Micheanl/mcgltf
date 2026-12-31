#version 330
#define FILTERED_LIGHTMAP
#define PHYSICAL

#moj_import <minecraft:fog.glsl>
#moj_import <minecraft:light.glsl>
#moj_import <minecraft:dynamictransforms.glsl>
#moj_import <minecraft:projection.glsl>
#moj_import <minecraft:sample_lightmap.glsl>
#moj_import <mcgltf:varying.glsl>
#moj_import <mcgltf:table.glsl>
#moj_import <mcgltf:sampling.glsl>
#moj_import <mcgltf:lighting.glsl>
#moj_import <mcgltf:material.glsl>
#moj_import <mcgltf:microfacet.glsl>
#moj_import <mcgltf:environment.glsl>
#moj_import <mcgltf:refraction.glsl>
#moj_import <mcgltf:physical.glsl>
