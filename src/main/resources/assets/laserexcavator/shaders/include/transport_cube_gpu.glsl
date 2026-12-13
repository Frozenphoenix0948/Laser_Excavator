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
    vec4 Reserved;       // block half-size ratio, item ratio, marker scale, cube distance squared
    vec4 LodDistanceSq;
    vec4 BatchParams;
    vec4 CubeRotation; // global block cube cos/sin shared by all instances
};
struct Owner { vec4 worldOrigin; };
struct Transport { vec4 sourceAndStart; vec4 trajectory; vec4 phaseSpeeds; vec4 endAndColor; };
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


// 4 corners per face, face index 0=Z side, 1=X side, 2=top/bottom.
// Just 12 vertices per nearby candidate; distant pages never submit them.
in vec3 Position;
out vec4 vertexColor;
out vec2 spriteUV;
flat out int spriteAtlas;
out float sphericalVertexDistance;
out float cylindricalVertexDistance;

float curve(float x) {
    x = clamp(x, 0.0, 1.0);
    return x * x * (3.0 - 2.0 * x);
}
void hideVertex() {
    gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
    vertexColor = vec4(0.0);
    spriteUV = vec2(0.0);
    spriteAtlas = 0;
    sphericalVertexDistance = 0.0;
    cylindricalVertexDistance = 0.0;
}

void main() {
    Transport item = transports[gl_InstanceID];
    vec4 uv = uvRects[gl_InstanceID];
    // Item billboards, marker-only records, and expired/distant blocks do not
    // emit cube geometry. No CPU per-instance distance classification.
    if (uv.x < 0.0) { hideVertex(); return; }
    float age = mod(CameraAndTime.w - item.sourceAndStart.w + CameraRightAndPeriod.w,
                    CameraRightAndPeriod.w);
    if (age >= item.endAndColor.y) { hideVertex(); return; }
    vec3 pos = item.sourceAndStart.xyz;
    if (age < item.phaseSpeeds.w) {
        pos.y += item.trajectory.x * curve(age * item.phaseSpeeds.x);
    } else if (age < item.endAndColor.x) {
        float t = curve((age - item.phaseSpeeds.w) * item.phaseSpeeds.y);
        pos.x += item.trajectory.y * t;
        pos.y += item.trajectory.x;
        pos.z += item.trajectory.z * t;
    } else {
        pos.x = 0.5;
        pos.z = 0.5;
        pos.y += item.trajectory.x + item.trajectory.w *
                 curve((age - item.endAndColor.x) * item.phaseSpeeds.z);
    }
    int ownerIndex = int(item.endAndColor.w + 0.5);
    vec3 cameraRelative = owners[ownerIndex].worldOrigin.xyz + pos + CameraAndTime.xyz;
    float distanceSq = dot(cameraRelative, cameraRelative);
    if (distanceSq >= Reserved.w || distanceSq > CameraUpAndMaxDistanceSq.w) {
        hideVertex();
        return;
    }

    // Same Y-axis block rotation for all blocks as Legacy; uses global render time,
    // so instance records never need rotation uploads.
    float c = CubeRotation.x, s = CubeRotation.y;
    // Transform camera-to-block direction into the rotating local cube basis.
    float localCamX =  c * (-cameraRelative.x) - s * (-cameraRelative.z);
    float localCamZ =  s * (-cameraRelative.x) + c * (-cameraRelative.z);
    float h = Reserved.x * length(CameraRightAndPeriod.xyz);
    vec3 local;
    vec3 localNormal;
    int face = int(Position.z + 0.5);
    if (face == 0) { // nearest of North and South
        local = vec3(Position.x, Position.y, localCamZ >= 0.0 ? 1.0 : -1.0);
        localNormal = vec3(0.0, 0.0, local.z);
    } else if (face == 1) { // nearest of East and West
        local = vec3(localCamX >= 0.0 ? 1.0 : -1.0, Position.y, Position.x);
        localNormal = vec3(local.x, 0.0, 0.0);
    } else { // nearer of Up and Down
        local = vec3(Position.x, -cameraRelative.y >= 0.0 ? 1.0 : -1.0, Position.y);
        localNormal = vec3(0.0, local.y, 0.0);
    }
    vec3 rotated = vec3(c * local.x + s * local.z, local.y,
                        -s * local.x + c * local.z) * h;
    vec3 relative = (TransportPose * vec4(cameraRelative + rotated, 1.0)).xyz;
    gl_Position = ProjMat * ModelViewMat * vec4(relative, 1.0);
    // Source block texture is reused on all three sides as in Legacy.
    vec2 corner = (Position.xy + vec2(1.0)) * 0.5;
    spriteUV = vec2(mix(uv.x, uv.z, corner.x), mix(uv.w, uv.y, corner.y));
    spriteAtlas = 1;
    vec2 brightness = transportBrightness(transportLights[gl_InstanceID], age,
            item.phaseSpeeds.w, item.endAndColor.x, item.endAndColor.y,
            item.phaseSpeeds.x, item.phaseSpeeds.y, item.phaseSpeeds.z);
    vec3 worldNormal = normalize(vec3(c * localNormal.x + s * localNormal.z,
                                      localNormal.y,
                                     -s * localNormal.x + c * localNormal.z));
    vec3 directional = minecraft_mix_light(Light0_Direction, Light1_Direction,
                                           worldNormal, vec4(1.0)).rgb;
    vertexColor = vec4(sampledWorldLight(brightness) * directional, 1.0);
    sphericalVertexDistance = fog_spherical_distance(relative);
    cylindricalVertexDistance = fog_cylindrical_distance(relative);
}

