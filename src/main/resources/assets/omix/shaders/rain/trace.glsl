in vec2 uv;
out vec4 fragColor;
uniform sampler2D DepthSampler, SceneSampler, ExposureSampler;
uniform vec2 uPixel, uDepthProjection, uNoiseOrigin, uRain;
uniform vec4 uFrustum, uExposure;
uniform vec3 uWorldX, uWorldY, uWorldZ, uSky;
uniform sampler2D LyricSampler, LyricDepthSampler;
uniform vec4 uLyricPlanes[32], uLyricBounds[32];
uniform int uLyricCount;
uniform bool uLyricOcclusion;

float eyeDepth(float depth) {
    return uDepthProjection.y / min(-0.000001, depth * 2.0 - 1.0 + uDepthProjection.x);
}

vec3 viewPoint(vec2 coord, float depth) {
    vec2 xy = (coord * 2.0 - 1.0 + uFrustum.zw) * depth / uFrustum.xy;
    return vec3(xy, -depth);
}

vec2 project(vec3 position) {
    return (position.xy * uFrustum.xy / -position.z - uFrustum.zw) * 0.5 + 0.5;
}

// A ray march can step over an entire thin stroke. Intersect each phrase exactly, then
// use the private glyph depth to reject other phrases projected onto the same screen area.
vec4 reflectLyrics(vec3 start, vec3 direction, vec3 sceneHit) {
    if (uLyricCount == 0) return vec4(0.0);
    float limit = 34.0;
    if (uLyricOcclusion && sceneHit.z > 0.0) {
        float depth = eyeDepth(texture(DepthSampler, sceneHit.xy).r);
        limit = length(viewPoint(sceneHit.xy, depth) - start);
    }
    vec4 result = vec4(0.0);
    vec3 halo = vec3(0.0);
    for (int i = 0; i < uLyricCount; ++i) {
        vec4 plane = uLyricPlanes[i];
        vec3 normal = uWorldX * plane.x + uWorldY * plane.y + uWorldZ * plane.z;
        float denom = dot(normal, direction);
        if (abs(denom) < 0.0001) continue;
        float t = (plane.w - dot(normal, start)) / denom;
        if (t < 0.12 || t > limit) continue;
        vec3 hit = start + direction * t;
        if (hit.z > -0.07) continue;
        vec2 p = project(hit);
        vec2 edge = min(p, 1.0 - p);
        if (min(edge.x, edge.y) <= 0.0) continue;
        vec4 glyph = texture(LyricSampler, p);
        if (!any(greaterThan(glyph, vec4(0.0)))) continue;
        float weight = smoothstep(0.0, 0.14, min(edge.x, edge.y))
                     * smoothstep(0.02, 0.30, dot(hit - start, uWorldY))
                     * (1.0 - smoothstep(24.0, 34.0, t));
        if (glyph.a == 0.0) {
            // Do not repeat another line's bloom on every plane during multi-line playback.
            if (uLyricCount > 1 && length(plane.xz) > 0.001) {
                vec3 right = normalize(-plane.z * uWorldX + plane.x * uWorldZ);
                vec2 local = vec2(dot(right, hit), dot(cross(normal, right), hit));
                vec4 bounds = uLyricBounds[i];
                float outside = length(max(abs(local - bounds.xy) - bounds.zw, 0.0));
                weight *= 1.0 - smoothstep(0.0, max(0.1, -hit.z * 0.05), outside);
            }
            halo = max(halo, glyph.rgb * weight);
            continue;
        }
        float z = eyeDepth(texture(LyricDepthSampler, p).r);
        if (abs(z + hit.z) > max(0.025, z * 0.005)) continue;
        result = glyph * weight;
        limit = t;
    }
    return result + vec4(halo * (1.0 - result.a), 0.0);
}

vec3 groundNormal(vec2 coord, vec3 center, float depth) {
    vec2 dx = vec2(uPixel.x, 0.0);
    vec2 dy = vec2(0.0, uPixel.y);
    float left = eyeDepth(texture(DepthSampler, coord - dx).r);
    float right = eyeDepth(texture(DepthSampler, coord + dx).r);
    float down = eyeDepth(texture(DepthSampler, coord - dy).r);
    float up = eyeDepth(texture(DepthSampler, coord + dy).r);
    vec3 tangent = abs(right - depth) < abs(left - depth)
        ? viewPoint(coord + dx, right) - center : center - viewPoint(coord - dx, left);
    vec3 bitangent = abs(up - depth) < abs(down - depth)
        ? viewPoint(coord + dy, up) - center : center - viewPoint(coord - dy, down);
    return normalize(cross(tangent, bitangent));
}

float exposedAt(vec2 center, float y) {
    vec4 exposure = texture(ExposureSampler, center / uExposure.w);
    // The red channel stores the Y of the rain-blocking block. Include slab tops.
    float height = y - exposure.r;
    return step(0.25, exposure.g) * smoothstep(0.43, 0.55, height) * (1.0 - smoothstep(1.15, 1.52, height));
}

float exposureFade(vec3 column, vec2 center) {
    // Measure the distance to dry neighboring squares. Only the wet side feathers,
    // so reflections never spill onto water, up a ledge, or under a roof.
    vec2 offset = column.xz - center;
    float feather = 1.0;
    for (int z = -1; z <= 1; z++) {
        for (int x = -1; x <= 1; x++) {
            if (x == 0 && z == 0) continue;
            vec2 neighbor = vec2(float(x), float(z));
            float distanceToCell = length(max(abs(offset - neighbor) - 0.5, 0.0));
            if (distanceToCell < 0.85) {
                float neighborExposure = exposedAt(center + neighbor, column.y);
                feather = min(feather, mix(smoothstep(0.02, 0.85, distanceToCell), 1.0, neighborExposure));
            }
        }
    }
    return feather;
}

float hash(vec2 cell) {
    vec3 p = fract(vec3(cell.xyx) * 0.1031);
    p += dot(p, p.yzx + 33.33);
    return fract((p.x + p.y) * p.z);
}

float noise(vec2 p, float period) {
    vec2 cell = floor(p);
    vec2 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    float a = hash(mod(cell, period));
    float b = hash(mod(cell + vec2(1.0, 0.0), period));
    float c = hash(mod(cell + vec2(0.0, 1.0), period));
    float d = hash(mod(cell + 1.0, period));
    return mix(mix(a, b, f.x), mix(c, d, f.x), f.y);
}

vec2 ripple(vec2 worldXZ) {
    vec2 cells = worldXZ * 1.5;
    vec2 cell = mod(floor(cells), 1536.0);
    float seed = hash(cell);
    vec2 delta = fract(cells) - (0.30 + 0.40 * vec2(seed, hash(cell.yx + 29.0)));
    float distanceToDrop = length(delta);
    float phase = fract(uRain.y * 71.0 + seed);
    float front = distanceToDrop - 0.47 * phase;
    float wave = cos(front * 74.0) * exp(-abs(front) * 35.0)
        * sin(phase * 3.14159265) * (1.0 - smoothstep(0.24, 0.44, distanceToDrop));
    return delta / max(distanceToDrop, 0.001) * wave * 0.016;
}

// March toward an intersection from the front of the depth buffer, then refine the crossing.
// A finite thickness test rejects false intersections across depth discontinuities.
vec3 traceReflection(vec3 start, vec3 direction, vec3 worldUp) {
    float previousT = 0.0;
    bool wasInFront = false;
    for (int i = 0; i < 26; i++) {
        float s = float(i) / 25.0;
        float t = 0.12 + 34.0 * s * (0.18 + 0.82 * s);
        vec3 samplePoint = start + direction * t;
        if (samplePoint.z > -0.07) break;
        vec2 coord = project(samplePoint);
        if (any(lessThan(coord, uPixel)) || any(greaterThan(coord, 1.0 - uPixel))) break;
        float rawDepth = texture(DepthSampler, coord).r;
        float separation = -samplePoint.z - eyeDepth(rawDepth);
        bool inFront = rawDepth >= 0.999999 || separation < 0.0;
        if (!inFront && wasInFront) {
            float lo = previousT;
            float hi = t;
            for (int j = 0; j < 5; j++) {
                float mid = (lo + hi) * 0.5;
                vec3 p = start + direction * mid;
                if (-p.z < eyeDepth(texture(DepthSampler, project(p)).r)) lo = mid;
                else hi = mid;
            }
            vec3 hit = start + direction * hi;
            vec2 hitUV = project(hit);
            float hitDepth = eyeDepth(texture(DepthSampler, hitUV).r);
            float overlap = -hit.z - hitDepth;
            float rise = dot(viewPoint(hitUV, hitDepth) - start, worldUp);
            float thickness = clamp(hitDepth * 0.009, 0.16, 0.5);
            if (overlap < thickness && rise > 0.02) {
                vec2 edge = min(hitUV, 1.0 - hitUV);
                float confidence = smoothstep(0.0, 0.14, min(edge.x, edge.y))
                    * (1.0 - smoothstep(thickness * 0.5, thickness, overlap))
                    * smoothstep(0.02, 0.30, rise)
                    * (1.0 - smoothstep(24.0, 34.0, hi));
                return vec3(hitUV, confidence);
            }
        }
        previousT = t;
        wasInFront = inFront;
    }
    return vec3(0.0);
}
