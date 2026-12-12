R"(
#version 450

// P3FG, проход 2: поиск движения. Одна рабочая группа (64 потока) на блок 8x8 карты яркости (1/4 кадра).
// Перебор смещений +-6 (169 вариантов, по 2-3 на поток), SAD, минимум через общую память.
// Результат: xy = смещение содержимого prev -> cur в пикселях полного кадра, z = уверенность 0..1.

layout(push_constant) uniform const_buffer
{
    uvec2 lumaSize;
    uvec2 blockCount;
};

layout(set = 0, binding = 0) uniform sampler2D LumaPrev;
layout(set = 0, binding = 1) uniform sampler2D LumaCur;
layout(set = 0, binding = 2, rgba16f) uniform writeonly image2D MotionOut;

const int R = 6;
const int SIDE = 2 * R + 1;      // 13
const int COUNT = SIDE * SIDE;   // 169

shared uint g_best[64];
shared uint g_zero;

float fetch_l(sampler2D s, ivec2 p)
{
    p = clamp(p, ivec2(0), ivec2(lumaSize) - ivec2(1));
    return texelFetch(s, p, 0).r;
}

layout(local_size_x = 64) in;
void main()
{
    uint tid = gl_LocalInvocationID.x;
    ivec2 block = ivec2(gl_WorkGroupID.xy);
    if (block.x >= int(blockCount.x) || block.y >= int(blockCount.y)) return;
    ivec2 origin = block * 8;

    if (tid == 0u) g_zero = 0xFFFFFFFFu;
    barrier();

    uint best = 0xFFFFFFFFu;
    for (uint c = tid; c < uint(COUNT); c += 64u)
    {
        ivec2 d = ivec2(int(c) % SIDE - R, int(c) / SIDE - R);
        float sad = 0.0;
        for (int y = 0; y < 8; ++y)
        {
            for (int x = 0; x < 8; ++x)
            {
                ivec2 p = origin + ivec2(x, y);
                sad += abs(fetch_l(LumaCur, p) - fetch_l(LumaPrev, p - d));
            }
        }
        // cur(p) ~ prev(p - d). Лёгкий штраф за длину вектора, чтобы шум не давал случайных смещений.
        uint cost = uint(sad) + uint(abs(d.x) + abs(d.y)) * 4u;
        if (d == ivec2(0)) atomicMin(g_zero, uint(sad));
        best = min(best, (cost << 8) | c);
    }
    g_best[tid] = best;
    barrier();

    for (uint s = 32u; s > 0u; s >>= 1)
    {
        if (tid < s) g_best[tid] = min(g_best[tid], g_best[tid + s]);
        barrier();
    }

    if (tid == 0u)
    {
        uint key = g_best[0];
        uint c = key & 255u;
        ivec2 d = ivec2(int(c) % SIDE - R, int(c) / SIDE - R);
        float avg = float(key >> 8) / 64.0;          // средняя ошибка на пиксель, шкала 0..255
        float avg_zero = float(g_zero) / 64.0;

        // Почти статичный блок: вектор нулевой (не плодим дрожание).
        if (avg_zero < 2.5 || avg_zero <= avg + 1.0) { d = ivec2(0); avg = avg_zero; }

        float conf = 1.0 - smoothstep(10.0, 30.0, avg);
        imageStore(MotionOut, block, vec4(vec2(d) * 4.0, conf, 0.0));
    }
}
)"
