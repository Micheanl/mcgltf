#version 330
#extension GL_ARB_separate_shader_objects : require
#define EXPLICIT_LOCATIONS
#define VERTEX_STAGE

#include <minecraft:light.glsl>
#include <minecraft:fog.glsl>
#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>
#include <mcgltf:varying.glsl>
#include <mcgltf:table.glsl>
#include <mcgltf:deformation.glsl>
#include <mcgltf:entity.glsl>
