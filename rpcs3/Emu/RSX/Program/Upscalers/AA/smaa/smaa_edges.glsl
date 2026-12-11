R"(
#version 450

// SMAA 1x, pass 1: luma edge detection. Port of SMAALumaEdgeDetectionPS from iryoku/smaa
// (MIT, see LICENSE.txt). Reads the displayed rectangle of the colour image and writes a
// picture-sized RG8 edge mask (r = edge to the left, g = edge above).

layout(push_constant) uniform const_buffer
{
    uvec2 dstSize;   // picture size (edge mask size)
    vec2 uvOffset;   // displayed region inside the colour texture, normalised
    vec2 uvScale;
};

layout(set = 0, binding = 0) uniform sampler2D ColorTexture;
layout(set = 0, binding = 1, rgba8) uniform writeonly image2D EdgesTexture;

#define SMAA_THRESHOLD 0.1
#define SMAA_LOCAL_CONTRAST_ADAPTATION_FACTOR 2.0

float lumaAt(ivec2 p)
{
    p = clamp(p, ivec2(0), ivec2(dstSize) - 1);
    vec2 uv = uvOffset + ((vec2(p) + 0.5) / vec2(dstSize)) * uvScale;
    return dot(textureLod(ColorTexture, uv, 0.0).rgb, vec3(0.2126, 0.7152, 0.0722));
}

layout(local_size_x = 8, local_size_y = 8) in;
void main()
{
    ivec2 p = ivec2(gl_GlobalInvocationID.xy);
    if (p.x >= int(dstSize.x) || p.y >= int(dstSize.y)) return;

    float L     = lumaAt(p);
    float Lleft = lumaAt(p + ivec2(-1, 0));
    float Ltop  = lumaAt(p + ivec2(0, -1));

    vec4 delta;
    delta.xy = abs(L - vec2(Lleft, Ltop));
    vec2 edges = step(vec2(SMAA_THRESHOLD), delta.xy);

    if (dot(edges, vec2(1.0)) == 0.0)
    {
        imageStore(EdgesTexture, p, vec4(0.0));
        return;
    }

    float Lright  = lumaAt(p + ivec2(1, 0));
    float Lbottom = lumaAt(p + ivec2(0, 1));
    delta.zw = abs(L - vec2(Lright, Lbottom));

    vec2 maxDelta = max(delta.xy, delta.zw);

    float Lleftleft = lumaAt(p + ivec2(-2, 0));
    float Ltoptop   = lumaAt(p + ivec2(0, -2));
    delta.zw = abs(vec2(Lleft, Ltop) - vec2(Lleftleft, Ltoptop));

    maxDelta = max(maxDelta, delta.zw);
    float finalDelta = max(maxDelta.x, maxDelta.y);

    edges *= step(vec2(finalDelta), SMAA_LOCAL_CONTRAST_ADAPTATION_FACTOR * delta.xy);

    imageStore(EdgesTexture, p, vec4(edges, 0.0, 0.0));
}
)"
