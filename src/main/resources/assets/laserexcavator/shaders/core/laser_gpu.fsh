#version 150

#moj_import <laserexcavator:gpu_fog.glsl>

uniform mat4 ModelViewMat;
uniform vec4 ColorModulator;
in vec4 vertexColor;
in float sphericalVertexDistance;
in float cylindricalVertexDistance;
out vec4 fragColor;

void main() {
    fragColor = apply_fog(vertexColor * ColorModulator, sphericalVertexDistance, cylindricalVertexDistance);
}
