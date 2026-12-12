R"(
#version 450

// P3FG, проход 3: промежуточный кадр на t = 0.5.
// Точка q берётся из prev в q - v/2 и из cur в q + v/2 (v из карты движения, билинейно).
// Низкая уверенность или резкое расхождение выборок: возвращаем cur (повтор настоящего кадра, без «призраков»).

layout(push_constant) uniform const_buffer
{
    uvec2 colorSize;
    uvec2 blockCount;
    float blockScale;   // пикселей полного кадра на блок карты движения (32)
    float minConf;
};

layout(set = 0, binding = 0) uniform sampler2D PrevColor;
layout(set = 0, binding = 1) uniform sampler2D CurColor;
layout(set = 0, binding = 2) uniform sampler2D MotionMap;
layout(set = 0, binding = 3, rgba8) uniform writeonly image2D OutputTexture;

layout(local_size_x = 8, local_size_y = 8) in;
void main()
{
    uvec2 pos = gl_GlobalInvocationID.xy;
    if (pos.x >= colorSize.x || pos.y >= colorSize.y) return;

    vec2 size = vec2(colorSize);
    vec2 q = vec2(pos) + 0.5;

    // Карта движения: центр блока b лежит в (b + 0.5) * blockScale.
    vec2 muv = q / (vec2(blockCount) * blockScale);
    vec4 m = texture(MotionMap, muv);
    vec2 v = m.xy;

    vec3 cur0 = texture(CurColor, q / size).rgb;
    vec3 prev0 = texture(PrevColor, q / size).rgb;
    vec3 a = texture(PrevColor, (q - 0.5 * v) / size).rgb;
    vec3 b = texture(CurColor, (q + 0.5 * v) / size).rgb;

    float diff = dot(abs(a - b), vec3(0.3333));
    float trust = smoothstep(minConf, minConf + 0.25, m.z) * (1.0 - smoothstep(0.12, 0.30, diff));

    vec3 moved = 0.5 * (a + b);
    vec3 fallback = cur0;
    // Нет движения (v == 0): простое усреднение даёт то же, что движение, и не страдает от шума.
    if (dot(v, v) < 0.01) { moved = 0.5 * (prev0 + cur0); trust = max(trust, 1.0 - smoothstep(0.12, 0.30, dot(abs(prev0 - cur0), vec3(0.3333)))); }

    imageStore(OutputTexture, ivec2(pos), vec4(mix(fallback, moved, trust), 1.0));
}
)"
