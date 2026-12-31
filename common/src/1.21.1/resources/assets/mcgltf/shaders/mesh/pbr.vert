#version 460 core

struct PackedVertex {
    vec4 positionU;
    vec4 normalV;
    vec4 tangent;
    vec4 colorUv1;
};

struct Meshlet {
    vec4 sphere;
    vec4 cone;
    vec4 apex;
    uvec4 layoutInfo;
};

struct Instance {
    mat4 modelView;
    mat4 normalMat;
    vec4 lightInfo;
};

layout(std430, binding = 0) readonly buffer Vertices {
    PackedVertex vertices[];
};

layout(std430, binding = 1) readonly buffer Meshlets {
    Meshlet meshlets[];
};

layout(std430, binding = 2) readonly buffer VertexIndices {
    uint vertexIndices[];
};

layout(std430, binding = 3) readonly buffer TriangleIndices {
    uint triangleIndices[];
};

layout(std430, binding = 4) readonly buffer Instances {
    Instance instances[];
};

layout(std430, binding = 5) readonly buffer Tasks {
    uvec2 tasks[];
};

uniform mat4 projMat;
uniform vec4 frustumPlanes[6];
uniform int cullMode;
uniform int vertexOffset;

out VertexData {
    vec3 viewPos;
    vec3 normal;
    vec4 tangent;
    vec2 uv0;
    vec2 uv1;
    vec4 color;
    vec4 light;
} vOut;

void main() {
    uint id = uint(gl_VertexID);
    uint taskId = id / 288u;
    uint rem = id - taskId * 288u;
    uint triIdx = rem / 3u;
    uint corner = rem - triIdx * 3u;

    uvec2 task = tasks[taskId];
    Meshlet m = meshlets[task.x];
    uint tCount = m.layoutInfo.w;
    if (triIdx >= tCount) {
        gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
        return;
    }

    Instance inst = instances[task.y];
    vec3 center = (inst.modelView * vec4(m.sphere.xyz, 1.0)).xyz;
    float sx = dot(inst.modelView[0].xyz, inst.modelView[0].xyz);
    float sy = dot(inst.modelView[1].xyz, inst.modelView[1].xyz);
    float sz = dot(inst.modelView[2].xyz, inst.modelView[2].xyz);
    float radius = m.sphere.w * sqrt(max(sx, max(sy, sz)));
    for (int p = 0; p < 6; ++p) {
        if (dot(frustumPlanes[p].xyz, center) + frustumPlanes[p].w < -radius) {
            gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
            return;
        }
    }

    mat3 nMat = mat3(inst.normalMat);
    float orient = inst.normalMat[0][3];
    if (cullMode == 0 && orient > 0.0 && m.cone.w < 1.0) {
        vec3 apex = (inst.modelView * vec4(m.apex.xyz, 1.0)).xyz;
        float apexLen = length(apex);
        if (apexLen > 1e-6) {
            vec3 axis = normalize(nMat * m.cone.xyz);
            if (dot(apex / apexLen, axis) >= m.cone.w) {
                gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
                return;
            }
        }
    }

    uint tri = triangleIndices[m.layoutInfo.y + triIdx];
    bool flip = orient < 0.0;
    uint mapped = flip && corner > 0u ? (3u - corner) : corner;
    uint localVertex = (tri >> (mapped * 8u)) & 255u;
    PackedVertex pv = vertices[int(vertexIndices[m.layoutInfo.x + localVertex]) - vertexOffset];

    vec4 viewPos = inst.modelView * vec4(pv.positionU.xyz, 1.0);
    gl_Position = projMat * viewPos;
    vOut.viewPos = viewPos.xyz;
    vec3 n = nMat * pv.normalV.xyz;
    float nLen = length(n);
    vOut.normal = nLen > 1e-6 ? n / nLen : vec3(0.0, 1.0, 0.0);
    vec3 tang = mat3(inst.modelView) * pv.tangent.xyz;
    float tLen = length(tang);
    vOut.tangent = vec4(tLen > 1e-6 ? tang / tLen : vec3(1.0, 0.0, 0.0), pv.tangent.w * orient);
    vOut.uv0 = vec2(pv.positionU.w, pv.normalV.w);
    vOut.uv1 = pv.colorUv1.xy;
    vOut.color = unpackUnorm4x8(floatBitsToUint(pv.colorUv1.z));
    vOut.light = inst.lightInfo;
}
