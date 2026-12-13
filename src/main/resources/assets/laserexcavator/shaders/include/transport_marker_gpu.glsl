layout(std140) uniform DynamicTransforms {
    mat4 ModelViewMat;
    vec4 ColorModulator;
    vec3 ModelOffset;
    mat4 TextureMat;
};
layout(std140) uniform Projection { mat4 ProjMat; };

layout(std140) uniform TransportFrame {
    mat4 TransportPose;
    vec4 CameraAndTime;
    vec4 CameraRightAndPeriod;
    vec4 CameraUpAndMaxDistanceSq;
    vec4 Reserved;
};
struct Owner { vec4 worldOrigin; };
struct Transport {
    vec4 sourceAndStart;
    vec4 trajectory;
    vec4 phaseSpeeds;
    vec4 endAndColor;
};
layout(std140) uniform TransportOwners { Owner owners[256]; };
layout(std140) uniform TransportInstances { Transport transports[TRANSPORT_PAGE_SIZE]; };
// Sixteen packed (block,sky) brightness samples, 4 bytes per uint.
layout(std140) uniform TransportLights { uvec4 transportLights[TRANSPORT_PAGE_SIZE]; };

float curve(float x);

vec2 unpackBrightness(uint encoded) {
    // The low/high nibbles encode block/sky light (0..15).
    // Integer extraction avoids float modulo and division per sample.
    return vec2(float(encoded & 15u), float((encoded >> 4u) & 15u));
}

vec2 pathLight(uvec4 packedSamples, int phaseStart, float fraction, int points) {
    float idx = clamp(fraction, 0.0, 1.0) * float(points - 1);
    int first = int(floor(idx));
    int last = min(first + 1, points - 1);
    int a = phaseStart + first, b = phaseStart + last;
    uint sa = (packedSamples[a >> 2] >> uint((a & 3) * 8)) & 255u;
    uint sb = (packedSamples[b >> 2] >> uint((b & 3) * 8)) & 255u;
    return mix(unpackBrightness(sa), unpackBrightness(sb), fract(idx));
}

vec2 transportBrightness(uvec4 samples, float age, float liftEnd,
                         float fieldEnd, float totalEnd,
                         float liftSpeed, float fieldSpeed, float descentSpeed) {
    if (age < liftEnd)
        return pathLight(samples, 0, curve(age * liftSpeed), 8);
    if (age < fieldEnd)
        return pathLight(samples, 8, curve((age - liftEnd) * fieldSpeed), 4);
    return pathLight(samples, 12, curve((age - fieldEnd) * descentSpeed), 4);
}


in vec3 Position;
out vec4 vertexColor;
out float sphericalVertexDistance;
out float cylindricalVertexDistance;

float curve(float x) {
    x = clamp(x, 0.0, 1.0);
    return x * x * (3.0 - 2.0 * x);
}

void main() {
    Transport item = transports[gl_InstanceID];
    float age = mod(CameraAndTime.w - item.sourceAndStart.w + CameraRightAndPeriod.w,
                    CameraRightAndPeriod.w);
    float liftEnd = item.phaseSpeeds.w;
    float fieldEnd = item.endAndColor.x;
    float totalTicks = item.endAndColor.y;
    vec3 pos = item.sourceAndStart.xyz;
    if (age < liftEnd) {
        pos.y += item.trajectory.x * curve(age * item.phaseSpeeds.x);
    } else if (age < fieldEnd) {
        float blend = curve((age - liftEnd) * item.phaseSpeeds.y);
        pos.x += item.trajectory.y * blend;
        pos.y += item.trajectory.x;
        pos.z += item.trajectory.z * blend;
    } else {
        pos.x = 0.5;
        pos.z = 0.5;
        pos.y += item.trajectory.x + item.trajectory.w
                 * curve((age - fieldEnd) * item.phaseSpeeds.z);
    }

    int ownerIndex = int(item.endAndColor.w + 0.5);
    vec3 worldPos = owners[ownerIndex].worldOrigin.xyz + pos;
    vec3 cameraRelative = worldPos + CameraAndTime.xyz;
    bool visible = age < totalTicks
                   && dot(cameraRelative, cameraRelative) <= CameraUpAndMaxDistanceSq.w;
    if (!visible) {
        gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
        vertexColor = vec4(0.0);
        sphericalVertexDistance = 0.0;
        cylindricalVertexDistance = 0.0;
        return;
    }

    // The template's four corners form a camera-facing opaque colored marker.
    vec3 position = cameraRelative + Position.x * CameraRightAndPeriod.xyz
                                   + Position.y * CameraUpAndMaxDistanceSq.xyz;
    vec3 relative = (TransportPose * vec4(position, 1.0)).xyz;
    gl_Position = ProjMat * ModelViewMat * vec4(relative, 1.0);

    vec2 brightness = transportBrightness(transportLights[gl_InstanceID], age,
            liftEnd, fieldEnd, totalTicks, item.phaseSpeeds.x,
            item.phaseSpeeds.y, item.phaseSpeeds.z);
    // Legacy marker brightness: 35% base + 3% per maximum light level.
    float shade = (35.0 + 3.0 * max(brightness.x, brightness.y)) * 0.01;
    int rgb = int(item.endAndColor.z);
    vertexColor = vec4(vec3(float((rgb >> 16) & 255),
                            float((rgb >> 8) & 255),
                            float(rgb & 255)) * (shade / 255.0), 1.0);
    sphericalVertexDistance = fog_spherical_distance(relative);
    cylindricalVertexDistance = fog_cylindrical_distance(relative);
}

