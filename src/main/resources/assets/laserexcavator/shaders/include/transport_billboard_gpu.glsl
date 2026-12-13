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
    vec4 Reserved;       // block size ratio, item size ratio, small marker scale, cube distance squared
    vec4 LodDistanceSq;  // block taper start, large marker, small marker, batch start
    vec4 BatchParams;
    vec4 CubeRotation; // global block cube cos/sin shared by all instances    // min/max marker ratio, exponent, inverse squared range, unused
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

layout(std140) uniform TransportUvRects { vec4 uvRects[TRANSPORT_PAGE_SIZE]; };
uniform sampler2D Sampler2; // Minecraft's current 16x16 world lightmap

vec3 sampledWorldLight(vec2 levels) {
    // Minecraft lightmap UVs are packed in 0..240 (each level * 16), NOT
    // raw block/sky levels. Use vanilla's sampling helper so gamma/daytime
    // effects and texture-filtering follow the normal entity render path.
    // Slightly brighten only textured transports, leaving sky levels and
    // untextured marker lighting unchanged.
    levels.x = min(15.0, levels.x + 1.0);
    ivec2 packedUv = ivec2(clamp(floor(levels * 16.0 + 0.5), 0.0, 240.0));
    return sample_lightmap(Sampler2, packedUv).rgb;
}


in vec3 Position;
out vec4 vertexColor;
out vec2 spriteUV;
flat out int spriteAtlas; // 0: marker, 1: block atlas, 2: item atlas
out float sphericalVertexDistance;
out float cylindricalVertexDistance;

float curve(float x) {
    x = clamp(x, 0.0, 1.0);
    return x * x * (3.0 - 2.0 * x);
}

void hideVertex() {
    // Outside clip space: GPU skips rasterization, including textures and fog.
    gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
    vertexColor = vec4(0.0);
    spriteAtlas = 0;
    spriteUV = vec2(0.0);
    sphericalVertexDistance = 0.0;
    cylindricalVertexDistance = 0.0;
}

// A stable per-transport hash for distant-marker density reduction.
// The same record receives the same decision until its camera distance changes.
float stableMarkerHash(Transport item, vec3 worldOrigin) {
    // Distinguish identical transport trajectories from different excavators.
    // World origin is already in the owner UBO: no additional uploads.
    uvec3 v = floatBitsToUint(item.sourceAndStart.xyz + worldOrigin);
    uint h = v.x * 0x9E3779B9u ^ v.y * 0x85EBCA6Bu ^ v.z * 0xC2B2AE35u;
    h ^= floatBitsToUint(item.sourceAndStart.w) * 0x27D4EB2Du;
    h ^= h >> 16;
    h *= 0x7FEB352Du;
    h ^= h >> 15;
    h *= 0x846CA68Bu;
    h ^= h >> 16;
    return float(h & 0x00FFFFFFu) / 16777216.0;
}

void main() {
    Transport item = transports[gl_InstanceID];
    float age = mod(CameraAndTime.w - item.sourceAndStart.w + CameraRightAndPeriod.w,
                    CameraRightAndPeriod.w);
    vec3 pos = item.sourceAndStart.xyz;
    if (age < item.phaseSpeeds.w) {
        pos.y += item.trajectory.x * curve(age * item.phaseSpeeds.x);
    } else if (age < item.endAndColor.x) {
        float blend = curve((age - item.phaseSpeeds.w) * item.phaseSpeeds.y);
        pos.x += item.trajectory.y * blend;
        pos.y += item.trajectory.x;
        pos.z += item.trajectory.z * blend;
    } else {
        pos.x = 0.5;
        pos.z = 0.5;
        pos.y += item.trajectory.x + item.trajectory.w
                 * curve((age - item.endAndColor.x) * item.phaseSpeeds.z);
    }

    int ownerIndex = int(item.endAndColor.w + 0.5);
    vec3 cameraRelative = owners[ownerIndex].worldOrigin.xyz + pos + CameraAndTime.xyz;
    float distanceSq = dot(cameraRelative, cameraRelative);
    if (age >= item.endAndColor.y || distanceSq > CameraUpAndMaxDistanceSq.w) {
        hideVertex();
        return;
    }

    // No CPU LOD classification, no per-frame position/LOD uploads.
    vec4 uv = uvRects[gl_InstanceID];
    bool blockTransport = uv.x >= 0.0;
    // Nearby blocks render exclusively in the separate 12-vertex GPU cube pass.
    // Both decisions use the same distanceSq and threshold, so no duplicated quads.
    if (blockTransport && distanceSq < Reserved.w) {
        hideVertex();
        return;
    }
    bool itemSprite = uv.x < 0.0 && uv.x > -5.1;
    bool textured = blockTransport ? distanceSq < LodDistanceSq.y
                                  : itemSprite && distanceSq < LodDistanceSq.z;
    spriteAtlas = 0;
    float sizeMultiplier = 1.0;
    if (textured) {
        spriteAtlas = uv.x < -3.5 ? 2 : 1;
        float u0 = blockTransport ? uv.x : (spriteAtlas == 2 ? -4.0 - uv.x : -2.0 - uv.x);
        vec2 corner = (Position.xy + vec2(1.0)) * 0.5;
        spriteUV = vec2(mix(u0, uv.z, corner.x), mix(uv.w, uv.y, corner.y));
        if (blockTransport) {
            // Full size through first half of the block billboard range, then taper.
            float shrinkBlend = clamp((distanceSq - LodDistanceSq.x) /
                    max(0.0001, LodDistanceSq.y - LodDistanceSq.x), 0.0, 1.0);
            sizeMultiplier = mix(Reserved.x, 1.0, shrinkBlend);
        } else {
            // Items remain textured until the small-marker boundary.
            float itemShrink = clamp((distanceSq - LodDistanceSq.y) /
                    max(0.0001, LodDistanceSq.z - LodDistanceSq.y), 0.0, 1.0);
            sizeMultiplier = mix(Reserved.y, Reserved.z, itemShrink);
        }
    } else {
        sizeMultiplier = distanceSq < LodDistanceSq.z ? 1.0 : Reserved.z;
        spriteUV = vec2(0.0);
        // GPU-only stochastic thinning across the far marker range. The per-
        // excavator target counts in Legacy are approximated as a fraction here;
        // unlike Legacy this needs no per-frame CPU selection or membership tree.
        if (distanceSq > LodDistanceSq.w) {
            float t = clamp((distanceSq - LodDistanceSq.w) * BatchParams.z, 0.0, 1.0);
            float density = mix(1.0, BatchParams.x, pow(t, BatchParams.y));
            if (stableMarkerHash(item, owners[ownerIndex].worldOrigin.xyz) >= density) {
                hideVertex();
                return;
            }
        }
    }

    vec2 quad = Position.xy;
    if (textured && !blockTransport) {
        // GPU-driven in-plane item spin; no record uploads for rotation.
        float angle = age * 0.055 + item.sourceAndStart.w * 0.037;
        float c = cos(angle);
        float s = sin(angle);
        quad = vec2(c * quad.x - s * quad.y, s * quad.x + c * quad.y);
    }
    vec3 position = cameraRelative + sizeMultiplier * (
                    quad.x * CameraRightAndPeriod.xyz
                  + quad.y * CameraUpAndMaxDistanceSq.xyz);
    vec3 relative = (TransportPose * vec4(position, 1.0)).xyz;
    gl_Position = ProjMat * ModelViewMat * vec4(relative, 1.0);

    vec2 brightness = transportBrightness(transportLights[gl_InstanceID], age,
            item.phaseSpeeds.w, item.endAndColor.x, item.endAndColor.y,
            item.phaseSpeeds.x, item.phaseSpeeds.y, item.phaseSpeeds.z);
    if (spriteAtlas != 0) {
        // Match vanilla entity directional lighting using the actual billboard
        // normal rather than forcing every face to maximum directional light.
        vec3 normal = normalize(cross(CameraRightAndPeriod.xyz,
                                      CameraUpAndMaxDistanceSq.xyz));
        vec3 directional = minecraft_mix_light(Light0_Direction, Light1_Direction,
                                               normal, vec4(1.0)).rgb;
        vertexColor = vec4(sampledWorldLight(brightness) * directional, 1.0);
    } else {
        // Match Legacy's intentionally dimmer untextured markers.
        float shade = (35.0 + 3.0 * max(brightness.x, brightness.y)) * 0.01;
        int rgb = int(item.endAndColor.z);
        vertexColor = vec4(vec3(float((rgb >> 16) & 255),
                                float((rgb >> 8) & 255),
                                float(rgb & 255)) * (shade / 255.0), 1.0);
    }
    sphericalVertexDistance = fog_spherical_distance(relative);
    cylindricalVertexDistance = fog_cylindrical_distance(relative);
}

