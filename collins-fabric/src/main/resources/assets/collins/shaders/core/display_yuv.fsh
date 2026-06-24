#version 150

/*
 * GPU-side YUV4:2:0 (I420) to RGB conversion.
 * BT.709 color space (standard for HD video).
 * Three single-channel (R8) textures carry Y, U, V planes.
 */
uniform sampler2D SamplerY;   // full-resolution luma
uniform sampler2D SamplerU;   // half-resolution chroma-U
uniform sampler2D SamplerV;   // half-resolution chroma-V

in vec2 texCoord0;
in vec4 vertexColor;

out vec4 fragColor;

void main() {
    // Sample luma at full resolution
    float y = texture(SamplerY, texCoord0).r;

    // Sample chroma at half resolution — GL_LINEAR handles upscaling
    float u = texture(SamplerU, texCoord0).r - 0.5;
    float v = texture(SamplerV, texCoord0).r - 0.5;

    // BT.709 limited-range to full-range conversion
    // Y' in [16/255, 235/255], expanded to [0, 1]
    y = (y - (16.0 / 255.0)) * (255.0 / 219.0);

    // BT.709 matrix: R = Y + 1.5748*V, G = Y - 0.1873*U - 0.4681*V, B = Y + 1.8556*U
    float r = y + 1.5748 * v;
    float g = y - 0.1873 * u - 0.4681 * v;
    float b = y + 1.8556 * u;

    fragColor = vec4(clamp(r, 0.0, 1.0), clamp(g, 0.0, 1.0), clamp(b, 0.0, 1.0), vertexColor.a);
}
