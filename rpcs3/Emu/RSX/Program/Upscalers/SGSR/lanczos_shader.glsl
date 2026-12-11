R"(
#version 450

// Lanczos2 (4x4) upscaler for PS3K, a compute pass sharing the SGSR binding and push-constant
// layout so the same plumbing runs it. Separable weights, 16 taps at exact texel centres.
// edgeSharpness is carried in the layout but not used by this filter.

layout(push_constant) uniform const_buffer
{
    uvec2 dstSize;
    vec2 uvOffset;
    vec2 uvScale;
    vec2 srcSize;
    vec2 invSrcSize;
    float edgeSharpness;
};

layout(set = 0, binding = 0) uniform sampler2D InputTexture;
layout(set = 0, binding = 1, rgba8) uniform writeonly image2D OutputTexture;

float lanczos2(float x)
{
    x = abs(x);
    if (x < 1.0e-4) return 1.0;
    if (x >= 2.0) return 0.0;
    float px = 3.14159265 * x;
    return 2.0 * sin(px) * sin(px * 0.5) / (px * px);
}

layout(local_size_x = 8, local_size_y = 8) in;
void main()
{
    uvec2 pos = gl_GlobalInvocationID.xy;
    if (pos.x >= dstSize.x || pos.y >= dstSize.y) return;

    vec2 uv = uvOffset + ((vec2(pos) + 0.5) / vec2(dstSize)) * uvScale;
    vec2 srcPos = uv * srcSize - 0.5;
    vec2 base = floor(srcPos);
    vec2 f = srcPos - base;

    vec4 wx = vec4(lanczos2(-1.0 - f.x), lanczos2(-f.x), lanczos2(1.0 - f.x), lanczos2(2.0 - f.x));
    vec4 wy = vec4(lanczos2(-1.0 - f.y), lanczos2(-f.y), lanczos2(1.0 - f.y), lanczos2(2.0 - f.y));
    wx /= (wx.x + wx.y + wx.z + wx.w);
    wy /= (wy.x + wy.y + wy.z + wy.w);

    vec2 lo = uvOffset + 0.5 * invSrcSize;
    vec2 hi = uvOffset + uvScale - 0.5 * invSrcSize;

    vec3 sum = vec3(0.0);
    for (int j = 0; j < 4; j++)
    {
        vec3 row = vec3(0.0);
        for (int i = 0; i < 4; i++)
        {
            vec2 tuv = clamp((base + vec2(float(i - 1), float(j - 1)) + 0.5) * invSrcSize, lo, hi);
            row += textureLod(InputTexture, tuv, 0.0).rgb * wx[i];
        }
        sum += row * wy[j];
    }

    imageStore(OutputTexture, ivec2(pos), vec4(clamp(sum, 0.0, 1.0), 1.0));
}
)"
