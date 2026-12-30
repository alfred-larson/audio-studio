#ifdef VIDEO
#extension GL_OES_EGL_image_external_essl3 : require
uniform highp samplerExternalOES uSource;
#else
uniform highp sampler2D uSource;
#endif
precision highp float;
uniform vec4 uViewport;
uniform mat4 uMatrix;
uniform vec3 uBase;
out vec4 outColor;

void main() {
    vec2 uv = (gl_FragCoord.xy * uViewport.xy - .5) * uViewport.zw + .5;
    vec4 pixel = texture(uSource, (uMatrix * vec4(uv, 0., 1.)).xy);
    outColor = vec4(pixel.rgb + uBase * (1. - pixel.a), 1.);
}
