#version 330
#extension GL_ARB_separate_shader_objects : require
#define EXPLICIT_LOCATIONS
#define FILTERED_LIGHTMAP
#define PHYSICAL
#define TRANSMISSION

#include <minecraft:fog.glsl>
#include <minecraft:light.glsl>
#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>
#include <minecraft:sample_lightmap.glsl>
#include <mcgltf:varying.glsl>
#include <mcgltf:table.glsl>
#include <mcgltf:sampling.glsl>
#include <mcgltf:lighting.glsl>
#include <mcgltf:material.glsl>
#include <mcgltf:microfacet.glsl>
#include <mcgltf:environment.glsl>
#include <mcgltf:refraction.glsl>
#include <mcgltf:physical.glsl>
