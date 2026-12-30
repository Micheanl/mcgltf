#version 330
#extension GL_ARB_separate_shader_objects : require

#define FILTERED_LIGHTMAP
#define EXPLICIT_LOCATIONS

#include <minecraft:light.glsl>
#include <minecraft:fog.glsl>
#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>
#include <minecraft:sample_lightmap.glsl>
#include <mcgltf:deformation.glsl>
#include <mcgltf:entity.glsl>
