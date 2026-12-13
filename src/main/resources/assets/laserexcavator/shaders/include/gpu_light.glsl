const vec3 Light0_Direction = normalize(vec3(0.2, 1.0, -0.7));
const vec3 Light1_Direction = normalize(vec3(-0.2, 1.0, 0.7));
vec4 minecraft_mix_light(vec3 a, vec3 b, vec3 normal, vec4 color) {
    float light = min(1.0, (max(0.0, dot(a, normal)) + max(0.0, dot(b, normal))) * 0.6 + 0.4);
    return vec4(color.rgb * light, color.a);
}
vec4 sample_lightmap(sampler2D lightmap, ivec2 uv) {
    return texelFetch(lightmap, clamp(uv / 16, ivec2(0), ivec2(15)), 0);
}
