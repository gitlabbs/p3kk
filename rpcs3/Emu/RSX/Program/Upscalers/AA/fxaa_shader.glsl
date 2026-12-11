R"(
#version 450

// Post-process FXAA for PS3K, a compute pass run after the upscaler.
//
// The edge search and blend follow Timothy Lottes' public FXAA algorithm (the "console" variant:
// luma contrast gate, edge direction from the four diagonal neighbours, two-tap and four-tap
// blends along that direction, pick the one that stays inside the local luma range). Written out
// here as a compute shader; no NVIDIA source is used.

layout(push_constant) uniform const_buffer
{
    uvec2 dstSize;     // output extent (bounds check)
    vec2 uvOffset;     // displayed region inside the source texture, normalised
    vec2 uvScale;
    vec2 invSrcSize;   // 1 / source texture size
    float strength;    // 0..1 blend of the filtered result
};

layout(set = 0, binding = 0) uniform sampler2D InputTexture;
layout(set = 0, binding = 1, rgba8) uniform writeonly image2D OutputTexture;

#define EDGE_MIN   (1.0 / 24.0)
#define EDGE_RATIO (1.0 / 8.0)
#define REDUCE_MIN (1.0 / 128.0)
#define REDUCE_MUL (1.0 / 8.0)
#define SPAN_MAX   8.0

vec3 fetch(vec2 uv)
{
    // keep taps inside the displayed picture, never in the padding around it
    vec2 lo = uvOffset + 0.5 * invSrcSize;
    vec2 hi = uvOffset + uvScale - 0.5 * invSrcSize;
    return textureLod(InputTexture, clamp(uv, lo, hi), 0.0).rgb;
}

float luma(vec3 c)
{
    return dot(c, vec3(0.299, 0.587, 0.114));
}

layout(local_size_x = 8, local_size_y = 8) in;
void main()
{
    uvec2 pos = gl_GlobalInvocationID.xy;
    if (pos.x >= dstSize.x || pos.y >= dstSize.y) return;

    vec2 uv = uvOffset + ((vec2(pos) + 0.5) / vec2(dstSize)) * uvScale;
    vec2 px = invSrcSize;

    vec3 rgbM  = fetch(uv);
    vec3 rgbNW = fetch(uv + vec2(-1.0, -1.0) * px);
    vec3 rgbNE = fetch(uv + vec2( 1.0, -1.0) * px);
    vec3 rgbSW = fetch(uv + vec2(-1.0,  1.0) * px);
    vec3 rgbSE = fetch(uv + vec2( 1.0,  1.0) * px);

    float lM  = luma(rgbM);
    float lNW = luma(rgbNW);
    float lNE = luma(rgbNE);
    float lSW = luma(rgbSW);
    float lSE = luma(rgbSE);

    float lMin = min(lM, min(min(lNW, lNE), min(lSW, lSE)));
    float lMax = max(lM, max(max(lNW, lNE), max(lSW, lSE)));

    // flat area: nothing to smooth
    if ((lMax - lMin) < max(EDGE_MIN, lMax * EDGE_RATIO))
    {
        imageStore(OutputTexture, ivec2(pos), vec4(rgbM, 1.0));
        return;
    }

    vec2 dir;
    dir.x = -((lNW + lNE) - (lSW + lSE));
    dir.y =  ((lNW + lSW) - (lNE + lSE));

    float dirReduce = max((lNW + lNE + lSW + lSE) * (0.25 * REDUCE_MUL), REDUCE_MIN);
    float rcpDirMin = 1.0 / (min(abs(dir.x), abs(dir.y)) + dirReduce);
    dir = clamp(dir * rcpDirMin, vec2(-SPAN_MAX), vec2(SPAN_MAX)) * px;

    vec3 rgbA = 0.5 * (fetch(uv + dir * (1.0 / 3.0 - 0.5)) + fetch(uv + dir * (2.0 / 3.0 - 0.5)));
    vec3 rgbB = rgbA * 0.5 + 0.25 * (fetch(uv + dir * -0.5) + fetch(uv + dir * 0.5));

    float lB = luma(rgbB);
    vec3 filtered = (lB < lMin || lB > lMax) ? rgbA : rgbB;

    imageStore(OutputTexture, ivec2(pos), vec4(mix(rgbM, filtered, strength), 1.0));
}
)"
