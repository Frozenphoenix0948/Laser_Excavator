uniform float FogStart;
uniform float FogEnd;
uniform int FogShape;
uniform vec4 FogColor;
float fog_spherical_distance(vec3 p) { return length(p); }
float fog_cylindrical_distance(vec3 p) { return max(length(p.xz), abs(p.y)); }
vec4 apply_fog(vec4 color, float spherical, float cylindrical) {
    float distance = FogShape == 0 ? spherical : cylindrical;
    float factor = smoothstep(FogStart, max(FogStart + 0.001, FogEnd), distance) * FogColor.a;
    return vec4(mix(color.rgb, FogColor.rgb, factor), color.a);
}
