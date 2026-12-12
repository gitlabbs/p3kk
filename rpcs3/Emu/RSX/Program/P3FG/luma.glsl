R"(
#version 450

// P3FG, проход 1: копия кадра в кольцо (RGBA8, область кадра) и яркость в 1/4 разрешения.
// Один поток на пиксель яркости (блок 4x4 усредняется), он же копирует свои 16 пикселей цвета.

layout(push_constant) uniform const_buffer
{
    uvec2 colorSize;   // размер области кадра в пикселях
    uvec2 lumaSize;    // размер карты яркости
};

layout(set = 0, binding = 0) uniform sampler2D Source;
layout(set = 0, binding = 1, rgba8) uniform writeonly image2D ColorOut;
layout(set = 0, binding = 2, r32f) uniform writeonly image2D LumaOut;

layout(local_size_x = 8, local_size_y = 8) in;
void main()
{
    uvec2 pos = gl_GlobalInvocationID.xy;
    if (pos.x >= lumaSize.x || pos.y >= lumaSize.y) return;

    float sum = 0.0;
    for (uint y = 0u; y < 4u; ++y)
    {
        for (uint x = 0u; x < 4u; ++x)
        {
            uvec2 p = pos * 4u + uvec2(x, y);
            if (p.x >= colorSize.x || p.y >= colorSize.y) { continue; }
            vec4 c = texelFetch(Source, ivec2(p), 0);
            imageStore(ColorOut, ivec2(p), vec4(c.rgb, 1.0));
            sum += dot(c.rgb, vec3(0.299, 0.587, 0.114));
        }
    }

    imageStore(LumaOut, ivec2(pos), vec4(sum * (255.0 / 16.0), 0.0, 0.0, 0.0));
}
)"
