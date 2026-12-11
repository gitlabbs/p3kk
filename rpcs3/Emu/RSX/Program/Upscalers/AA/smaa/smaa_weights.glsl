R"(
#version 450

// SMAA 1x, pass 2: blending weight calculation. Port of SMAABlendingWeightCalculationPS from
// iryoku/smaa (MIT, see LICENSE.txt), without the diagonal-pattern detection (the "HIGH" preset
// minus SMAA_DISABLE_DIAG_DETECTION is a later step) and with 16 search steps and corner
// rounding 25. Reads the edge mask, the area table and the search table; writes RGBA8 weights.

layout(push_constant) uniform const_buffer
{
    uvec2 dstSize;   // picture size (same as the edge mask)
};

layout(set = 0, binding = 0) uniform sampler2D EdgesTexture;
layout(set = 0, binding = 1) uniform sampler2D AreaTexture;
layout(set = 0, binding = 2) uniform sampler2D SearchTexture;
layout(set = 0, binding = 3, rgba8) uniform writeonly image2D WeightsTexture;

#define SMAA_MAX_SEARCH_STEPS 16
#define SMAA_CORNER_ROUNDING 25
#define SMAA_CORNER_ROUNDING_NORM (float(SMAA_CORNER_ROUNDING) / 100.0)
#define SMAA_AREATEX_MAX_DISTANCE 16
#define SMAA_AREATEX_PIXEL_SIZE (1.0 / vec2(160.0, 560.0))
#define SMAA_AREATEX_SUBTEX_SIZE (1.0 / 7.0)
#define SMAA_SEARCHTEX_SIZE vec2(66.0, 33.0)
#define SMAA_SEARCHTEX_PACKED_SIZE vec2(64.0, 16.0)

// (1/w, 1/h, w, h)
vec4 metrics()
{
    return vec4(1.0 / vec2(dstSize), vec2(dstSize));
}

vec2 edgeAt(vec2 uv)
{
    return textureLod(EdgesTexture, uv, 0.0).rg;
}

float searchLength(vec2 e, float offset)
{
    vec2 scale = SMAA_SEARCHTEX_SIZE * vec2(0.5, -1.0);
    vec2 bias = SMAA_SEARCHTEX_SIZE * vec2(offset, 1.0);
    scale += vec2(-1.0, 1.0);
    bias += vec2(0.5, -0.5);
    scale *= 1.0 / SMAA_SEARCHTEX_PACKED_SIZE;
    bias *= 1.0 / SMAA_SEARCHTEX_PACKED_SIZE;
    return textureLod(SearchTexture, scale * e + bias, 0.0).r;
}

float searchXLeft(vec2 texcoord, float end)
{
    vec2 e = vec2(0.0, 1.0);
    while (texcoord.x > end && e.g > 0.8281 && e.r == 0.0)
    {
        e = edgeAt(texcoord);
        texcoord = -vec2(2.0, 0.0) * metrics().xy + texcoord;
    }
    float offset = -(255.0 / 127.0) * searchLength(e, 0.0) + 3.25;
    return metrics().x * offset + texcoord.x;
}

float searchXRight(vec2 texcoord, float end)
{
    vec2 e = vec2(0.0, 1.0);
    while (texcoord.x < end && e.g > 0.8281 && e.r == 0.0)
    {
        e = edgeAt(texcoord);
        texcoord = vec2(2.0, 0.0) * metrics().xy + texcoord;
    }
    float offset = -(255.0 / 127.0) * searchLength(e, 0.5) + 3.25;
    return -metrics().x * offset + texcoord.x;
}

float searchYUp(vec2 texcoord, float end)
{
    vec2 e = vec2(1.0, 0.0);
    while (texcoord.y > end && e.r > 0.8281 && e.g == 0.0)
    {
        e = edgeAt(texcoord);
        texcoord = -vec2(0.0, 2.0) * metrics().xy + texcoord;
    }
    float offset = -(255.0 / 127.0) * searchLength(e.gr, 0.0) + 3.25;
    return metrics().y * offset + texcoord.y;
}

float searchYDown(vec2 texcoord, float end)
{
    vec2 e = vec2(1.0, 0.0);
    while (texcoord.y < end && e.r > 0.8281 && e.g == 0.0)
    {
        e = edgeAt(texcoord);
        texcoord = vec2(0.0, 2.0) * metrics().xy + texcoord;
    }
    float offset = -(255.0 / 127.0) * searchLength(e.gr, 0.5) + 3.25;
    return -metrics().y * offset + texcoord.y;
}

vec2 area(vec2 dist, float e1, float e2, float offset)
{
    vec2 texcoord = vec2(SMAA_AREATEX_MAX_DISTANCE) * round(4.0 * vec2(e1, e2)) + dist;
    texcoord = SMAA_AREATEX_PIXEL_SIZE * texcoord + 0.5 * SMAA_AREATEX_PIXEL_SIZE;
    texcoord.y = SMAA_AREATEX_SUBTEX_SIZE * offset + texcoord.y;
    return textureLod(AreaTexture, texcoord, 0.0).rg;
}

void detectHorizontalCorner(inout vec2 weights, vec4 texcoord, vec2 d)
{
    vec2 leftRight = step(d.xy, d.yx);
    vec2 rounding = (1.0 - SMAA_CORNER_ROUNDING_NORM) * leftRight;
    rounding /= leftRight.x + leftRight.y;

    vec2 factor = vec2(1.0);
    factor.x -= rounding.x * textureLodOffset(EdgesTexture, texcoord.xy, 0.0, ivec2(0, 1)).r;
    factor.x -= rounding.y * textureLodOffset(EdgesTexture, texcoord.zw, 0.0, ivec2(1, 1)).r;
    factor.y -= rounding.x * textureLodOffset(EdgesTexture, texcoord.xy, 0.0, ivec2(0, -2)).r;
    factor.y -= rounding.y * textureLodOffset(EdgesTexture, texcoord.zw, 0.0, ivec2(1, -2)).r;

    weights *= clamp(factor, 0.0, 1.0);
}

void detectVerticalCorner(inout vec2 weights, vec4 texcoord, vec2 d)
{
    vec2 leftRight = step(d.xy, d.yx);
    vec2 rounding = (1.0 - SMAA_CORNER_ROUNDING_NORM) * leftRight;
    rounding /= leftRight.x + leftRight.y;

    vec2 factor = vec2(1.0);
    factor.x -= rounding.x * textureLodOffset(EdgesTexture, texcoord.xy, 0.0, ivec2(1, 0)).g;
    factor.x -= rounding.y * textureLodOffset(EdgesTexture, texcoord.zw, 0.0, ivec2(1, 1)).g;
    factor.y -= rounding.x * textureLodOffset(EdgesTexture, texcoord.xy, 0.0, ivec2(-2, 0)).g;
    factor.y -= rounding.y * textureLodOffset(EdgesTexture, texcoord.zw, 0.0, ivec2(-2, 1)).g;

    weights *= clamp(factor, 0.0, 1.0);
}

layout(local_size_x = 8, local_size_y = 8) in;
void main()
{
    ivec2 p = ivec2(gl_GlobalInvocationID.xy);
    if (p.x >= int(dstSize.x) || p.y >= int(dstSize.y)) return;

    vec4 m = metrics();
    vec2 texcoord = (vec2(p) + 0.5) * m.xy;
    vec2 pixcoord = texcoord * m.zw;

    // Offsets the vertex shader computes in the original.
    vec4 offset0 = m.xyxy * vec4(-0.25, -0.125, 1.25, -0.125) + texcoord.xyxy;
    vec4 offset1 = m.xyxy * vec4(-0.125, -0.25, -0.125, 1.25) + texcoord.xyxy;
    vec4 offset2 = m.xxyy * (vec4(-2.0, 2.0, -2.0, 2.0) * float(SMAA_MAX_SEARCH_STEPS)) + vec4(offset0.xz, offset1.yw);

    vec4 weights = vec4(0.0);
    vec2 e = textureLod(EdgesTexture, texcoord, 0.0).rg;

    if (e.g > 0.0)
    {
        // Edge at north
        vec2 d;
        vec3 coords;
        coords.x = searchXLeft(offset0.xy, offset2.x);
        coords.y = offset1.y;
        d.x = coords.x;

        float e1 = textureLod(EdgesTexture, coords.xy, 0.0).r;

        coords.z = searchXRight(offset0.zw, offset2.y);
        d.y = coords.z;

        d = abs(round(m.zz * d - pixcoord.xx));
        vec2 sqrt_d = sqrt(d);

        float e2 = textureLodOffset(EdgesTexture, coords.zy, 0.0, ivec2(1, 0)).r;

        weights.rg = area(sqrt_d, e1, e2, 0.0);

        coords.y = texcoord.y;
        detectHorizontalCorner(weights.rg, coords.xyzy, d);
    }

    if (e.r > 0.0)
    {
        // Edge at west
        vec2 d;
        vec3 coords;
        coords.y = searchYUp(offset1.xy, offset2.z);
        coords.x = offset0.x;
        d.x = coords.y;

        float e1 = textureLod(EdgesTexture, coords.xy, 0.0).g;

        coords.z = searchYDown(offset1.zw, offset2.w);
        d.y = coords.z;

        d = abs(round(m.ww * d - pixcoord.yy));
        vec2 sqrt_d = sqrt(d);

        float e2 = textureLodOffset(EdgesTexture, coords.xz, 0.0, ivec2(0, 1)).g;

        weights.ba = area(sqrt_d, e1, e2, 0.0);

        coords.x = texcoord.x;
        detectVerticalCorner(weights.ba, coords.xyxz, d);
    }

    imageStore(WeightsTexture, p, weights);
}
)"
