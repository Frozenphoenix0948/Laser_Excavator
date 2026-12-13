#version 150

#moj_import <laserexcavator:gpu_fog.glsl>

uniform mat4 ModelViewMat;
uniform vec4 ColorModulator;
uniform sampler2D Sampler0; // minecraft block atlas, bound once per pass
uniform sampler2D Sampler1; // minecraft item atlas, bound once per pass
in vec4 vertexColor;
in vec2 spriteUV;
flat in int spriteAtlas;
in float sphericalVertexDistance;
in float cylindricalVertexDistance;
out vec4 fragColor;

vec4 sampleAtlas(sampler2D atlas, vec2 uv) {
    ivec2 size = textureSize(atlas, 0);
    return texelFetch(atlas, clamp(ivec2(floor(uv * vec2(size))), ivec2(0), size - 1), 0);
}

void main() {
    vec4 source = vertexColor;
    if (spriteAtlas == 1) {
        vec4 texel = sampleAtlas(Sampler0, spriteUV);
        if (texel.a < 0.1) discard;
        source = vec4(texel.rgb * vertexColor.rgb, 1.0);
    } else if (spriteAtlas == 2) {
        vec4 texel = sampleAtlas(Sampler1, spriteUV);
        if (texel.a < 0.1) discard;
        source = vec4(texel.rgb * vertexColor.rgb, 1.0);
    }
    fragColor = apply_fog(source * ColorModulator, sphericalVertexDistance, cylindricalVertexDistance);
}
