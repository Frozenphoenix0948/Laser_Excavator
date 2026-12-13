#version 330

#moj_import <minecraft:fog.glsl>

layout(std140) uniform DynamicTransforms {
    mat4 ModelViewMat;
    vec4 ColorModulator;
    vec3 ModelOffset;
    mat4 TextureMat;
};
layout(std140) uniform Projection { mat4 ProjMat; };
layout(std140) uniform LaserFrame {
    mat4 LaserPose;
    vec4 CameraAndTime;
    vec4 LodDistances;
};
struct Owner {
    vec4 topAndOuter;
    vec4 coreAndMid;
};
struct Laser {
    vec4 lowerAndStart;
    vec4 animationAndOwner;
};
layout(std140) uniform LaserOwners { Owner owners[256]; };
layout(std140) uniform LaserInstances { Laser lasers[256]; };

in vec3 Position;
out vec4 vertexColor;
out float sphericalVertexDistance;
out float cylindricalVertexDistance;

void main() {
    Laser laser = lasers[gl_InstanceID];
    Owner owner = owners[int(laser.animationAndOwner.y + 0.5)];
    vec3 low = laser.lowerAndStart.xyz;
    vec3 camera = -CameraAndTime.xyz;
    float highY = owner.topAndOuter.x;
    float clampedY = clamp(camera.y, min(low.y, highY), max(low.y, highY));
    vec3 closest = vec3(low.x, clampedY, low.z);
    vec3 delta = closest - camera;
    float distanceSq = dot(delta, delta);
    int lod = distanceSq < LodDistances.x ? 0 : distanceSq < LodDistances.y ? 1 : 2;
    int density = int(laser.animationAndOwner.z + 0.5);
    int segment = int(Position.x + 0.5);
    float endpoint = Position.y;
    float age = mod(CameraAndTime.w - laser.lowerAndStart.w + LodDistances.z, LodDistances.z);
    float invDuration = laser.animationAndOwner.x;
    float progress = clamp(age * invDuration, 0.0, 1.0);
    bool visible = invDuration > 0.0 && progress < 1.0;
    if (lod == 1 && (density & 1) == 0) visible = false;
    if (lod == 2 && (density & 2) == 0) visible = false;
    if (lod == 1 && segment >= 3) visible = false;
    if (lod == 2 && segment >= 1) visible = false;

    if (!visible) {
        gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
        vertexColor = vec4(0.0);
        sphericalVertexDistance = 0.0;
        cylindricalVertexDistance = 0.0;
        return;
    }

    float pulse = 0.5 + 0.5 * sin(progress * 12.56637061436);
    float radius = 0.038 + 0.010 * pulse;
    vec2 offset = vec2(0.0);
    vec3 color = vec3(owner.topAndOuter.w, 1.0, owner.coreAndMid.x);
    // Segment zero always contains the white core, even at FAR LOD.
    if (segment != 0) {
        if (lod == 1) {
            vec2 toLaser = low.xz - camera.xz;
            float distance = length(toLaser);
            vec2 right = distance > 1.0e-5 ? vec2(-toLaser.y, toLaser.x) / distance : vec2(1.0, 0.0);
            offset = right * (segment == 1 ? -owner.coreAndMid.w : owner.coreAndMid.w);
            int green = int(clamp((0.75 + 0.15 * pulse) * 255.0, 0.0, 255.0));
            float sideGreen = float(max(178, green * 4 / 5)) / 255.0;
            color = vec3(owner.coreAndMid.y, sideGreen, owner.coreAndMid.z);
        } else {
            float sx = segment == 1 || segment == 4 ? -1.0 : 1.0;
            float sz = segment == 1 || segment == 2 ? -1.0 : 1.0;
            offset = vec2(sx, sz) * radius;
            int green = int(clamp((0.82 + 0.12 * pulse) * 255.0, 0.0, 255.0));
            color = vec3(owner.topAndOuter.y, float(green) / 255.0, owner.topAndOuter.z);
        }
    }
    vec3 p = vec3(low.x + offset.x,
                  mix(low.y - (segment == 0 ? 0.02 : 0.0), highY + (segment == 0 ? 0.02 : 0.0), endpoint),
                  low.z + offset.y);
    vec3 relative = (LaserPose * vec4(p + CameraAndTime.xyz, 1.0)).xyz;
    gl_Position = ProjMat * ModelViewMat * vec4(relative, 1.0);
    vertexColor = vec4(color, 1.0);
    sphericalVertexDistance = fog_spherical_distance(relative);
    cylindricalVertexDistance = fog_cylindrical_distance(relative);
}
