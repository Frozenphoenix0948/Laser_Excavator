#version 330

#moj_import <minecraft:fog.glsl>

layout(std140) uniform DynamicTransforms {
    mat4 ModelViewMat;
    vec4 ColorModulator;
    vec3 ModelOffset;
    mat4 TextureMat;
};
uniform sampler2D Sampler0; // minecraft block atlas, bound once per pass
uniform sampler2D Sampler1; // minecraft item atlas, bound once per pass
in vec4 vertexColor;
in vec2 spriteUV;
flat in int spriteAtlas;
in float sphericalVertexDistance;
in float cylindricalVertexDistance;
out vec4 fragColor;

void main() {
    vec4 source = vertexColor;
    if (spriteAtlas == 1) {
        vec4 texel = texture(Sampler0, spriteUV);
        if (texel.a < 0.1) discard;
        source = vec4(texel.rgb * vertexColor.rgb, 1.0);
    } else if (spriteAtlas == 2) {
        vec4 texel = texture(Sampler1, spriteUV);
        if (texel.a < 0.1) discard;
        source = vec4(texel.rgb * vertexColor.rgb, 1.0);
    }
    fragColor = apply_fog(source * ColorModulator,
                          sphericalVertexDistance, cylindricalVertexDistance,
                          FogEnvironmentalStart, FogEnvironmentalEnd,
                          FogRenderDistanceStart, FogRenderDistanceEnd, FogColor);
}
