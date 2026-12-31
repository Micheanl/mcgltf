#version 330
#extension GL_ARB_separate_shader_objects : require
#define EXPLICIT_LOCATIONS
#define FOG_AFTER_ACCUMULATION
#define FILTERED_LIGHTMAP

#include <minecraft:fog.glsl>
#include <minecraft:dynamictransforms.glsl>
#include <minecraft:sample_lightmap.glsl>
#include <minecraft:oit.glsl>
#include <mcgltf:varying.glsl>
#include <mcgltf:table.glsl>
#include <mcgltf:sampling.glsl>
#include <mcgltf:transparency.glsl>
#include <mcgltf:lighting.glsl>
#include <mcgltf:surface.glsl>
