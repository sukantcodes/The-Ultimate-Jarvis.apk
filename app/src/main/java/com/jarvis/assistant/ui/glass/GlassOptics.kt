package com.jarvis.assistant.ui.glass

import android.graphics.RuntimeShader
import android.util.Log
import androidx.annotation.RequiresApi

/**
 * The "Liquid Glass Optical Studio" glass, ported from the designed HTML/WebGL file to AGSL (Android 13+).
 *
 * Compared with the classic shader ([GlassAgsl]) this one builds a real 3D surface normal across the curved bezel and
 * bends the scene with Snell's law ([IOR]), once per colour channel (dispersion), then adds the design's fresnel,
 * dual specular lights and its soft hairline rim. Panes use the flat-bevel profile, the dock's selected-tab lens uses the
 * rounder droplet profile with its own meniscus rings.
 *
 * It is tied to the Liquid Glass switch: [GlassMode.enabled] false (switch off, Clean themes, Venom) gives the classic
 * shader back, and the Chatbox always asks for the classic one ("classic" = true). If the new shader ever fails to
 * compile on a device, the classic shader is used instead, so a pane can never end up empty.
 *
 * It declares every uniform the classic shader has, so the existing code that feeds the classic shader feeds this one too.
 */
internal object GlassOptics {
    private const val TAG = "GlassOptics"

    // The designed glass preset (Optical Studio defaults).
    const val IOR = 2.40f
    const val DISPERSION = 1.00f
    const val FRESNEL = 0.02f
    const val SPECULAR = 0.00f
    const val EDGE_BORDER = 0.24f
    const val LENS_RIM = 0.50f

    // Light from azimuth 275 deg / elevation 10 deg, as in the design.
    private const val LIGHT_X = 0.086f
    private const val LIGHT_Y = -0.981f
    private const val LIGHT_Z = 0.174f

    class Compiled(val shader: RuntimeShader, val modern: Boolean)

    /** Set once the new shader has failed to compile on this device, so later panes go straight to the classic glass. */
    @Volatile private var unsupported = false

    /** True when a pane that is not the Chatbox should wear the new glass. */
    fun wanted(classic: Boolean, locked: Boolean = false): Boolean = !classic && !unsupported && (locked || GlassMode.enabled())

    @RequiresApi(33)
    fun compile(classic: Boolean, locked: Boolean = false): Compiled {
        if (wanted(classic, locked)) {
            try {
                val s = RuntimeShader(SRC)
                applyOptics(s)
                return Compiled(s, true)
            } catch (t: Throwable) {
                unsupported = true
                Log.w(TAG, "New glass shader unavailable, using the classic glass", t)
            }
        }
        return Compiled(RuntimeShader(GlassAgsl.SRC), false)
    }

    @RequiresApi(33)
    fun applyOptics(s: RuntimeShader) {
        s.setFloatUniform("ior", IOR)
        s.setFloatUniform("dispersion", DISPERSION)
        s.setFloatUniform("lightMode", if (GlassStyle.isLight()) 1f else 0f)
        s.setFloatUniform("rimGlow", EDGE_BORDER)
        s.setFloatUniform("fresnelAmt", FRESNEL)
        s.setFloatUniform("specAmt", SPECULAR)
        s.setFloatUniform("lensRim", LENS_RIM)
        s.setFloatUniform("lightDir", LIGHT_X, LIGHT_Y, LIGHT_Z)
    }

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
uniform float ior;
uniform float dispersion;
uniform float lightMode;
uniform float rimGlow;
uniform float fresnelAmt;
uniform float specAmt;
uniform float lensRim;
uniform float3 lightDir;

float3 sampleBlur(float2 p, float2 lo, float2 hi) {
    if (blur < 0.05) {
        return float3(content.eval(clamp(p, lo, hi)).rgb);
    }
    float d = blur * 0.7;
    float3 c = float3(content.eval(clamp(p, lo, hi)).rgb) * 0.28;
    c += float3(content.eval(clamp(p + float2(blur, 0.0), lo, hi)).rgb) * 0.12;
    c += float3(content.eval(clamp(p - float2(blur, 0.0), lo, hi)).rgb) * 0.12;
    c += float3(content.eval(clamp(p + float2(0.0, blur), lo, hi)).rgb) * 0.12;
    c += float3(content.eval(clamp(p - float2(0.0, blur), lo, hi)).rgb) * 0.12;
    c += float3(content.eval(clamp(p + float2(d, d), lo, hi)).rgb) * 0.06;
    c += float3(content.eval(clamp(p + float2(-d, d), lo, hi)).rgb) * 0.06;
    c += float3(content.eval(clamp(p + float2(d, -d), lo, hi)).rgb) * 0.06;
    c += float3(content.eval(clamp(p + float2(-d, -d), lo, hi)).rgb) * 0.06;
    return c;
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

// The designed bevel profile: a steep falloff at the rim that fades to a flat, crystal clear centre.
float3 surfaceNormal(float2 n2, float edge, float droplet) {
    float fade = 1.0 - smoothstep(0.65, 1.0, edge);
    float slope = pow(1.0 - edge, mix(1.35, 1.12, droplet)) * fade * mix(0.90, 0.94, droplet);
    return normalize(float3(n2 * slope, sqrt(max(0.08, 1.0 - slope * slope))));
}

half4 main(float2 coord) {
    float2 halfSize = size * 0.5;
    float2 p = coord - halfSize;
    float d = sdRoundRect(p, halfSize, radius);
    float2 n = normalOf(p, halfSize, radius);
    float edge = clamp(-d / max(bezel, 1.0), 0.0, 1.0);

    float3 N = surfaceNormal(n, edge, 0.0);
    float refrPx = strength * 1.5;
    float dsp = dispersion * 0.055;
    float2 base = halfSize + p / zoom;
    float edgeUsed = edge;

    float lensMask = 0.0;
    float lensEdge = 0.0;
    float ldist = 1.0;
    float3 Nl = float3(0.0, 0.0, 1.0);
    if (lensAmt > 0.001) {
        float2 lp = coord - lensBox.xy;
        float dl = sdRoundRect(lp, lensBox.zw, lensRadius);
        lensMask = (1.0 - smoothstep(-1.0, 1.0, dl)) * lensAmt;
        if (lensMask > 0.0) {
            float2 ln = normalOf(lp, lensBox.zw, lensRadius);
            ldist = clamp(-dl / max(lensBezel, 1.0), 0.0, 1.0);
            Nl = surfaceNormal(ln, ldist, 1.0);
            lensEdge = pow(1.0 - ldist, 2.0) * lensMask;
            base = mix(base, lensBox.xy + lp / lensZoom, lensMask);
            N = normalize(mix(N, Nl, lensMask));
            refrPx = mix(refrPx, lensStrength * 1.6, lensMask);
            edgeUsed = mix(edge, ldist, lensMask);
            dsp = mix(dsp, dsp * 1.3 + 0.01, lensMask);
        }
    }

    float2 lo = float2(0.0);
    float2 hi = size - 1.0;
    float3 I = float3(0.0, 0.0, -1.0);
    float3 col = float3(0.0);
    if (edgeUsed >= 0.995 && lensMask < 0.01) {
        col = sampleBlur(base, lo, hi);
    } else if (dsp < 0.001 || (edgeUsed > 0.82 && lensMask < 0.5)) {
        float3 rg = refract(I, N, 1.0 / max(1.01, ior));
        col = sampleBlur(base + rg.xy * refrPx * chroma.y, lo, hi);
    } else {
        float3 rr = refract(I, N, 1.0 / max(1.01, ior - dsp));
        float3 rg = refract(I, N, 1.0 / max(1.01, ior));
        float3 rb = refract(I, N, 1.0 / max(1.01, ior + dsp));
        col.r = sampleBlur(base + rr.xy * refrPx * chroma.x, lo, hi).r;
        col.g = sampleBlur(base + rg.xy * refrPx * chroma.y, lo, hi).g;
        col.b = sampleBlur(base + rb.xy * refrPx * chroma.z, lo, hi).b;
    }

    // backing veil: pale on light themes, smoked on dark ones
    float3 veilCol = lightMode > 0.5 ? float3(0.96, 0.96, 0.98) : float3(0.04, 0.04, 0.06);
    col = mix(col, veilCol, veil);
    col += float3(0.04 * lensMask);
    if (lightMode > 0.5) {
        col -= float3((1.0 - smoothstep(0.0, 0.24, edgeUsed)) * 0.075);
    }

    // fresnel, dual specular and the hairline rim
    float3 V = float3(0.0, 0.0, 1.0);
    float3 L1 = normalize(lightDir);
    float3 H1 = normalize(L1 + V);
    float3 L2 = normalize(float3(-lightDir.x, -lightDir.y, lightDir.z * 0.75));
    float3 H2 = normalize(L2 + V);
    float spec1 = pow(max(dot(N, H1), 0.0), 84.0) * 1.05 * specAmt;
    float spec2 = pow(max(dot(N, H2), 0.0), 34.0) * 0.30 * specAmt;
    float fres = pow(1.0 - max(N.z, 0.0), 3.0) * fresnelAmt;
    float hair = 1.0 - smoothstep(0.0, 0.09, abs(edgeUsed - 0.045));
    float lightBias = clamp(dot(N.xy, normalize(L1.xy)) * 0.5 + 0.55, 0.22, 1.15);
    float3 inkRim = lightMode > 0.5 ? float3(0.15, 0.15, 0.18) : float3(1.0);
    col += float3(0.98, 0.99, 1.0) * fres * 0.55;
    col += float3(spec1 + spec2);
    col += inkRim * hair * lightBias * rimGlow * 0.48;

    // the dock's selected-tab lens: the droplet's two meniscus rings, fresnel and brighter specular
    if (lensMask > 0.0) {
        float outer = 1.0 - smoothstep(0.0, 0.08, abs(ldist - 0.06));
        float inner = 1.0 - smoothstep(0.0, 0.11, abs(ldist - 0.26));
        float lrim = max(fresnelAmt, lensRim);
        float lfres = pow(1.0 - max(Nl.z, 0.0), 3.0) * lrim;
        float lspec = max(specAmt, lensRim * 0.55);
        float s1 = pow(max(dot(Nl, H1), 0.0), 64.0) * 1.05 * lspec;
        float s2 = pow(max(dot(Nl, H2), 0.0), 34.0) * 0.30 * lspec;
        col += float3((outer * 0.44 + inner * 0.24) * lrim + lfres * 0.50 + s1 * 1.20 + s2 * 0.50) * lensMask;
    }

    // theme-accent scatter, used by the locked dock
    if (glowBoost > 0.001) {
        float rimScatter = pow(1.0 - edge, 1.55);
        col += (float3(glowColor) * (0.22 * rimScatter) + float3(0.036, 0.027, 0.054)) * glowBoost;
        col += float3(glowColor) * (0.18 * lensEdge * glowBoost);
        col += float3(0.14 * lensEdge * glowBoost);
    }

    col = clamp(col, 0.0, 1.0);
    float aa = 1.0 - smoothstep(-1.0, 0.5, d);
    return half4(half3(col * aa), half(aa));
}
"""
}
