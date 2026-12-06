package com.jarvis.assistant.ui.glass

/**
 * AGSL (Android 13+). Clear refractive glass:
 *  - the pane bends what is behind it near its rounded edge (a convex bezel), once per colour channel, then adds a specular rim;
 *  - an optional second "lens" region (the dock's selected-tab bubble) magnifies and bends the backdrop on its own,
 *    with a thicker bezel and a slightly wider colour split, so it reads as a solid crystal lens sitting in the pane.
 */
internal object GlassAgsl {
    const val SRC = """
uniform shader content;
uniform float2 size;
uniform float radius;
uniform float bezel;
uniform float strength;
uniform float3 chroma;
uniform float veil;
uniform float blur;
uniform float zoom;
uniform float4 lensBox;
uniform float lensRadius;
uniform float lensAmt;
uniform float lensZoom;
uniform float lensBezel;
uniform float lensStrength;
uniform float glowBoost;
uniform half3 glowColor;

half4 sampleBlur(float2 p, float2 lo, float2 hi) {
    float d = blur * 0.7;
    half4 c = content.eval(clamp(p, lo, hi));
    c += content.eval(clamp(p + float2(blur, 0.0), lo, hi));
    c += content.eval(clamp(p - float2(blur, 0.0), lo, hi));
    c += content.eval(clamp(p + float2(0.0, blur), lo, hi));
    c += content.eval(clamp(p - float2(0.0, blur), lo, hi));
    c += content.eval(clamp(p + float2(d, d), lo, hi));
    c += content.eval(clamp(p + float2(-d, d), lo, hi));
    c += content.eval(clamp(p + float2(d, -d), lo, hi));
    c += content.eval(clamp(p + float2(-d, -d), lo, hi));
    return c * half(0.1111);
}

float sdRoundRect(float2 p, float2 b, float r) {
    float2 q = abs(p) - b + r;
    return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;
}

float2 normalOf(float2 p, float2 hs, float r) {
    float2 q = abs(p) - hs + r;
    if (q.x > 0.0 && q.y > 0.0) {
        return normalize(q) * sign(p);
    }
    if (q.x > q.y) {
        return float2(sign(p.x), 0.0);
    }
    return float2(0.0, sign(p.y));
}

half4 main(float2 coord) {
    float2 halfSize = size * 0.5;
    float2 p = coord - halfSize;
    float d = sdRoundRect(p, halfSize, radius);
    float2 n = normalOf(p, halfSize, radius);

    // convex bezel: a smooth, steep falloff so the middle stays crystal clear and the rim refracts richly
    float depth = clamp(-d / bezel, 0.0, 1.0);
    float edge = pow(1.0 - depth, 2.2);
    float2 off = -n * edge * strength;

    float2 lo = float2(0.0);
    float2 hi = size - 1.0;
    float2 base = halfSize + p / zoom;
    float3 chr = chroma;

    // the lens: magnifies about its own centre and refracts harder with crystal dispersion at its own rim
    float lensMask = 0.0;
    float lensEdge = 0.0;
    if (lensAmt > 0.001) {
        float2 lp = coord - lensBox.xy;
        float dl = sdRoundRect(lp, lensBox.zw, lensRadius);
        lensMask = (1.0 - smoothstep(-1.0, 1.0, dl)) * lensAmt;
        if (lensMask > 0.0) {
            float2 ln = normalOf(lp, lensBox.zw, lensRadius);
            float ld = clamp(-dl / lensBezel, 0.0, 1.0);
            float le = pow(1.0 - ld, 2.0);
            lensEdge = le * lensMask;
            float2 lbase = lensBox.xy + lp / lensZoom;
            float2 loff = -ln * le * lensStrength;
            base = mix(base, lbase, lensMask);
            off = mix(off, loff, lensMask);
            chr = mix(chroma, float3(1.06, 0.99, 0.90), lensMask);
        }
    }

    half4 cr = sampleBlur(base + off * chr.x, lo, hi);
    half4 cg = sampleBlur(base + off * chr.y, lo, hi);
    half4 cb = sampleBlur(base + off * chr.z, lo, hi);
    half3 col = half3(cr.r, cg.g, cb.b);

    // crystal clarity & vibrancy lift + minimal veil
    half l = dot(col, half3(0.299, 0.587, 0.114));
    col = mix(half3(l), col, half(1.08 + 0.14 * lensMask + 0.06 * glowBoost));
    col = mix(col, half3(1.0), half(veil));
    col += half3(0.04 * lensMask);

    // specular + crystal refraction glow: crisp white highlights plus subtle prismatic & theme-accent edge scatter
    float2 L = normalize(float2(-0.55, -0.83));
    float spec = pow(max(dot(n, L), 0.0), 2.0) + 0.52 * pow(max(dot(n, -L), 0.0), 2.0);
    col += half3(spec * edge * (0.28 + 0.18 * glowBoost));

    if (glowBoost > 0.001) {
        float rimGlow = pow(edge, 1.55);
        half3 prism = half3(half(edge * 0.08), half(edge * 0.06), half(edge * 0.12));
        col += (glowColor * half(0.22 * rimGlow) + prism * half(0.45)) * half(glowBoost);
        col += glowColor * half(0.18 * lensEdge * glowBoost);
        col += half3(0.14 * lensEdge * glowBoost);
    }

    float aa = 1.0 - smoothstep(-1.0, 0.5, d);
    return half4(col * aa, aa);
}
"""
}
