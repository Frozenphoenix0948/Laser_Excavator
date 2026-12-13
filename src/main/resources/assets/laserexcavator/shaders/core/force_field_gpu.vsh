#version 330

#moj_import <minecraft:fog.glsl>

layout(std140) uniform DynamicTransforms {
    mat4 ModelViewMat;
    vec4 ColorModulator;
    vec3 ModelOffset;
    mat4 TextureMat;
};
layout(std140) uniform Projection { mat4 ProjMat; };
layout(std140) uniform FieldFrame {
    mat4 FieldPose;
    vec4 CameraAndTime;
    vec4 Dimensions;
};
struct Field {
    vec4 minAndState;
    vec4 maxAndEnergy;
    vec4 originAndFacing;
};
layout(std140) uniform FieldInstances { Field fields[256]; };

in vec3 Position;
out vec4 vertexColor;
out float sphericalVertexDistance;
out float cylindricalVertexDistance;

void main() {
    Field field = fields[gl_InstanceID];
    vec3 lo = field.minAndState.xyz;
    vec3 hi = field.maxAndEnergy.xyz;
    vec3 origin = field.originAndFacing.xyz;
    bool energized = field.maxAndEnergy.w > 0.5;
    int state = int(field.minAndState.w + 0.5);
    int segment = int(Position.x + 0.5);
    float end = Position.y;
    float outerRadius = Dimensions.x;
    float coreRadius = Dimensions.y;
    float gridSpacing = max(1.0, Dimensions.z);
    vec3 camera = -CameraAndTime.xyz;
    vec3 nearest = clamp(camera, lo, hi);
    vec3 difference = camera - nearest;
    float distanceSq = dot(difference, difference);
    int lod = distanceSq < 6400.0 ? 0 : distanceSq < 25600.0 ? 1 : 2;
    vec3 a = vec3(0.0), b = vec3(0.0);
    vec3 color = vec3(1.0);
    bool visible = true;

    if (segment < 4) {
        vec3 outlineColor = state == 0 ? vec3(64.0, 242.0, 255.0) :
                            state == 1 ? vec3(255.0, 184.0, 64.0) :
                            state == 2 || state == 5 ? vec3(89.0, 255.0, 128.0) :
                            state == 3 ? vec3(51.0, 217.0, 255.0) : vec3(255.0, 77.0, 64.0);
        color = outlineColor / 255.0;
        if (segment == 0) { a = vec3(lo.x, hi.y, lo.z); b = vec3(hi.x, hi.y, lo.z); }
        if (segment == 1) { a = vec3(lo.x, hi.y, hi.z); b = vec3(hi.x, hi.y, hi.z); }
        if (segment == 2) { a = vec3(lo.x, hi.y, lo.z); b = vec3(lo.x, hi.y, hi.z); }
        if (segment == 3) { a = vec3(hi.x, hi.y, lo.z); b = vec3(hi.x, hi.y, hi.z); }
    } else if (segment < 8) {
        visible = !energized;
        int corner = segment - 4;
        float x = (corner & 1) == 0 ? lo.x : hi.x;
        float z = (corner & 2) == 0 ? lo.z : hi.z;
        a = vec3(x, lo.y, z);
        b = vec3(x, hi.y, z);
        color = state == 0 ? vec3(64.0, 242.0, 255.0) / 255.0 :
                state == 1 ? vec3(255.0, 184.0, 64.0) / 255.0 :
                state == 2 || state == 5 ? vec3(89.0, 255.0, 128.0) / 255.0 :
                state == 3 ? vec3(51.0, 217.0, 255.0) / 255.0 : vec3(255.0, 77.0, 64.0) / 255.0;
    } else if (segment < 11) {
        visible = energized && (segment == 8 || lod == 0);
        int facing = int(field.originAndFacing.w + 0.5);
        float progress = CameraAndTime.w;
        if ((facing & 1) != 0) progress = 1.0 - progress;
        float offset = segment == 8 ? 0.0 : segment == 9 ? -0.035 : 0.035;
        if (facing >= 2) {
            float z = mix(lo.z, hi.z, progress) + offset;
            a = vec3(lo.x, hi.y, z);
            b = vec3(hi.x, hi.y, z);
        } else {
            float x = mix(lo.x, hi.x, progress) + offset;
            a = vec3(x, hi.y, lo.z);
            b = vec3(x, hi.y, hi.z);
        }
        color = segment == 8 ? vec3(194.0, 242.0, 248.0) / 255.0 : vec3(112.0, 224.0, 250.0) / 255.0;
    } else if (segment < 43) {
        int corner = (segment - 11) / 8;
        int sub = (segment - 11) % 8;
        float x = (corner & 1) == 0 ? lo.x : hi.x;
        float z = (corner & 2) == 0 ? lo.z : hi.z;
        if (lod == 2) {
            visible = energized && sub == 0;
            a = vec3(x, lo.y, z);
            b = vec3(x, hi.y, z);
            color = vec3(220.0, 255.0, 255.0) / 255.0;
        } else if (sub < 4) {
            visible = energized;
            float dx = (sub == 0 || sub == 3) ? -outerRadius : outerRadius;
            float dz = (sub == 0 || sub == 1) ? -outerRadius : outerRadius;
            a = vec3(x + dx, lo.y, z + dz);
            b = vec3(x + dx, hi.y, z + dz);
            color = vec3(72.0, 200.0, 255.0) / 255.0;
        } else {
            visible = energized && (lod == 0 || sub == 4);
            float dx = lod == 1 ? 0.0 : ((sub == 4 || sub == 7) ? -coreRadius : coreRadius);
            float dz = lod == 1 ? 0.0 : ((sub == 4 || sub == 5) ? -coreRadius : coreRadius);
            a = vec3(x + dx, lo.y, z + dz);
            b = vec3(x + dx, hi.y, z + dz);
            color = vec3(220.0, 255.0, 255.0) / 255.0;
        }
    } else if (segment < 47) {
        int sub = segment - 43;
        visible = energized && (lod == 0 || sub == 0);
        float dx = lod == 0 ? ((sub == 0 || sub == 3) ? -0.03 : 0.03) : 0.0;
        float dz = lod == 0 ? ((sub == 0 || sub == 1) ? -0.03 : 0.03) : 0.0;
        a = vec3(origin.x + dx, origin.y + 1.0, origin.z + dz);
        b = vec3(origin.x + dx, hi.y, origin.z + dz);
        color = lod == 0 ? vec3(134.0, 240.0, 255.0) / 255.0 : vec3(166.0, 230.0, 238.0) / 255.0;
    } else {
        visible = energized;
        int slot = segment - 47;
        bool alongZ = slot < int(Dimensions.w + 0.5);
        int index = alongZ ? slot : slot - int(Dimensions.w + 0.5);
        float spacing = gridSpacing * float(lod == 0 ? 1 : lod == 1 ? 2 : 4);
        float location = (alongZ ? lo.x : lo.z) + float(index + 1) * spacing;
        visible = visible && location < (alongZ ? hi.x : hi.z) - 0.0001;
        if (alongZ) {
            a = vec3(location, hi.y, lo.z);
            b = vec3(location, hi.y, hi.z);
        } else {
            a = vec3(lo.x, hi.y, location);
            b = vec3(hi.x, hi.y, location);
        }
        color = lod == 0 ? vec3(68.0, 188.0, 232.0) / 255.0 :
                lod == 1 ? vec3(52.0, 154.0, 201.0) / 255.0 : vec3(42.0, 132.0, 176.0) / 255.0;
    }

    if (!visible) {
        gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
        vertexColor = vec4(0.0);
        sphericalVertexDistance = 0.0;
        cylindricalVertexDistance = 0.0;
        return;
    }
    vec3 worldRelative = (FieldPose * vec4(mix(a, b, end) + CameraAndTime.xyz, 1.0)).xyz;
    gl_Position = ProjMat * ModelViewMat * vec4(worldRelative, 1.0);
    vertexColor = vec4(color, 1.0);
    sphericalVertexDistance = fog_spherical_distance(worldRelative);
    cylindricalVertexDistance = fog_cylindrical_distance(worldRelative);
}
