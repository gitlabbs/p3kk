R"(
#version 450

// SMAA 1x, pass 3: neighbourhood blending. Port of SMAANeighborhoodBlendingPS from iryoku/smaa
// (MIT, see LICENSE.txt). Reads the displayed rectangle of the colour image and the picture-sized
// weights, writes the smoothed picture.

layout(push_constant) uniform const_buffer
{
    uvec2 dstSize;   // picture size (weights size)
    vec2 uvOffset;   // displayed region inside the colour texture
    vec2 uvScale;
};

layout(set = 0, binding = 0) uniform sampler2D ColorTexture;
layout(set = 0, binding = 1) uniform sampler2D BlendTexture;
layout(set = 0, binding = 2, rgba8) uniform writeonly image2D OutputTexture;

vec4 colorAt(vec2 pic)   // pic: 0..1 over the picture
{
    return textureLod(ColorTexture, uvOffset + pic * uvScale, 0.0);
}

layout(local_size_x = 8, local_size_y = 8) in;
void main()
{
    ivec2 p = ivec2(gl_GlobalInvocationID.xy);
    if (p.x >= int(dstSize.x) || p.y >= int(dstSize.y)) return;

    vec2 mt = 1.0 / vec2(dstSize);
    vec2 texcoord = (vec2(p) + 0.5) * mt;
    vec4 offset = mt.xyxy * vec4(1.0, 0.0, 0.0, 1.0) + texcoord.xyxy;

    // Weights of this pixel and of its right and bottom neighbours.
    vec4 a;
    a.x = textureLod(BlendTexture, offset.xy, 0.0).a; // right neighbour, left weight
    a.y = textureLod(BlendTexture, offset.zw, 0.0).g; // bottom neighbour, top weight
    a.wz = textureLod(BlendTexture, texcoord, 0.0).xz; // this pixel: bottom, right

    vec4 color;
    if (dot(a, vec4(1.0)) < 1e-5)
    {
        color = colorAt(texcoord);
    }
    else
    {
        bool h = max(a.x, a.z) > max(a.y, a.w);

        vec4 blendingOffset = vec4(0.0, a.y, 0.0, a.w);
        vec2 blendingWeight = a.yw;
        if (h) { blendingOffset = vec4(a.x, 0.0, a.z, 0.0); blendingWeight = a.xz; }
        blendingWeight /= dot(blendingWeight, vec2(1.0));

        vec4 blendingCoord = blendingOffset * vec4(mt, -mt) + texcoord.xyxy;

        color = blendingWeight.x * colorAt(blendingCoord.xy);
        color += blendingWeight.y * colorAt(blendingCoord.zw);
    }

    imageStore(OutputTexture, p, vec4(color.rgb, 1.0));
}
)"
