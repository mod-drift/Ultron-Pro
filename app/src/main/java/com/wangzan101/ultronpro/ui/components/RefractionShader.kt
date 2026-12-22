package com.wangzan101.ultronpro.ui.components

// Sample mapping layers are rereflected: the edge of the round corner is rereflected internally, with RGB taking different shifts; only minor amplification is done at the centre.
// The hero surface (GlassHeroMaterial of UltronProGlass) and the update page (UpdateGlassSurface) share this shader.
internal const val GLASS_SHADER = """
    uniform shader image;
    uniform float2 extent;
    uniform float4 lens;
    uniform float2 filter;
    uniform float4 backdropTone;

    half3 sampleAt(float2 p) {
        return image.eval(clamp(p, float2(0.5), extent - 0.5)).rgb;
    }

    half4 main(float2 p) {
        float2 halfSize = extent * 0.5;
        float radius = min(lens.x, min(halfSize.x, halfSize.y));
        float2 center = p - halfSize;
        float2 q = abs(center) - (halfSize - radius);
        float2 corner = max(q, float2(0));
        float cornerLength = length(corner);
        float distance = radius - cornerLength - min(max(q.x, q.y), 0.0);
        float2 normal = cornerLength > 0.001
            ? sign(center) * corner / cornerLength
            : (q.x > q.y ? float2(sign(center.x), 0) : float2(0, sign(center.y)));
        float rim = min(lens.y, min(halfSize.x, halfSize.y));
        float strength = pow(clamp(1.0 - distance / rim, 0.0, 1.0), 2.6);
        float2 shift = normal * (rim * lens.z * strength);
        float2 base = p - center * 0.05;
        half3 rgb = half3(
            sampleAt(base - shift * (1.0 + lens.w)).r,
            sampleAt(base - shift).g,
            sampleAt(base - shift * (1.0 - lens.w)).b
        );
        half gray = dot(rgb, half3(0.2126, 0.7152, 0.0722));
        half3 filtered = clamp(mix(half3(gray), rgb, half(filter.x)) * half(filter.y), 0.0, 1.0);
        // maintains readability with the background colour of the corresponding subject, and retains the true texture and edge refraction.
        return half4(mix(half3(backdropTone.rgb), filtered, half(backdropTone.a)), 1.0);
    }
"""
