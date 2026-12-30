#version 330

// GLSL adaptation of the sky effects in Mitsuaaki/nickel-client (GPL-3.0).
#moj_import <minecraft:dynamictransforms.glsl>

in vec3 skyRay;
out vec4 fragColor;

const float TAU = 6.28318530718;
const vec3 ZENITH[4] = vec3[4](
    vec3(0.010, 0.015, 0.050), vec3(0.010, 0.008, 0.025),
    vec3(0.004, 0.006, 0.018), vec3(0.360, 0.420, 0.660)
);

float square(float x) {
    return x * x;
}

// Hash the four corners of one z-slice together. Sampling in 3D avoids polar seams.
vec4 corners(uvec4 seed) {
    seed = (seed ^ (seed >> 15u)) * 739982445u;
    seed ^= seed >> 12u;
    return vec4(seed >> 9u) * (1.0 / 8388608.0);
}

float valueNoise(vec3 p) {
    const uvec3 stepSize = uvec3(1597334677u, 3812015801u, 2798796415u);
    uvec3 lo = uvec3(ivec3(floor(p))) * stepSize;
    uvec3 hi = lo + stepSize;
    uvec4 xy = uvec4(lo.x, hi.x, lo.x, hi.x) ^ uvec4(lo.yy, hi.yy);
    vec3 w = smoothstep(vec3(0.0), vec3(1.0), fract(p));
    vec4 slice = mix(corners(xy ^ lo.z), corners(xy ^ hi.z), w.z);
    vec2 row = mix(slice.xz, slice.yw, w.x);
    return mix(row.x, row.y, w.y);
}

float fbm(vec3 p, int octaves) {
    float sum = 0.0;
    float weight = 0.5;
    for (int i = 0; i < octaves; ++i) {
        sum += weight * valueNoise(p);
        p = p * 2.03 + vec3(1.7, 9.2, 3.1);
        weight *= 0.5;
    }
    return sum;
}

float hash(vec3 p) {
    p = fract(p * 0.1031);
    p += dot(p, p.zyx + 31.32);
    return fract((p.x + p.y) * p.z);
}

vec3 starField(vec3 p, float density, float time) {
    vec3 cell = floor(p);
    if (hash(cell) > density) return vec3(0.0);
    vec3 offset = vec3(hash(cell + 11.1), hash(cell + 23.7), hash(cell + 37.3));
    float radius = 0.12 + 0.16 * hash(cell + 5.3);
    float dist = length(fract(p) - 0.25 - 0.5 * offset);
    float twinkle = 0.6 + 0.4 * sin(time + TAU * hash(cell + 2.9));
    vec3 tint = mix(vec3(0.7, 0.8, 1.0), vec3(1.0, 0.85, 0.7), hash(cell + 9.1));
    return tint * twinkle * (1.0 - smoothstep(0.0, radius, dist));
}

float triangle(float x) {
    return clamp(abs(fract(x) - 0.5), 0.01, 0.49);
}

float curtain(vec2 p, mat2 drift) {
    float bend = p.x * 0.06;
    p = mat2(cos(bend), -sin(bend), sin(bend), cos(bend)) * p;
    vec2 samplePos = p * 1.85;
    float distortion = 0.3;
    float weight = 0.756;
    float sum = 0.0;
    for (int i = 0; i < 4; ++i) {
        float t = triangle(samplePos.x);
        vec2 warp = vec2(t + triangle(samplePos.y), triangle(samplePos.y + t));
        p = (p - drift * warp * distortion) * (1.19 + 0.02 * sum);
        sum += weight * triangle(p.x + triangle(p.y));
        p = mat2(-0.95534, 0.29552, -0.29552, -0.95534) * p;
        samplePos *= 1.3;
        weight *= 0.42;
        distortion /= 0.45;
    }
    return min(0.55, pow(29.0 * sum, -1.3));
}

vec3 aurora(vec3 ray, vec2 orbit) {
    if (ray.y <= 0.02) return vec3(0.0);
    mat2 drift = mat2(orbit.x, -orbit.y, orbit.y, orbit.x);
    vec3 light = vec3(0.0);
    vec3 layer = vec3(0.0);
    // A fixed subpixel offset breaks up visible bands without flickering between frames.
    float jitter = 0.006 * hash(vec3(gl_FragCoord.xy, 0.5));
    // Integrate the curtains through a stack of altitudes, green below violet.
    for (int i = 0; i < 15; ++i) {
        float h = float(i) * 2.0;
        float distanceToLayer = (0.8 + 0.002 * pow(h, 1.4)) / (0.4 + 2.0 * ray.y);
        distanceToLayer -= jitter * smoothstep(0.0, 15.0, h);
        float intensity = curtain(ray.zx * distanceToLayer, drift);
        vec3 tint = mix(vec3(0.1, 1.0, 0.45), vec3(0.55, 0.25, 1.0), smoothstep(6.0, 29.0, h));
        layer = mix(layer, tint * intensity, 0.5);
        light += layer * (0.35 * exp(-0.045 * h) * smoothstep(0.0, 5.0, h));
    }
    float fade = smoothstep(0.02, 0.35, ray.y) * (1.0 - 0.7 * smoothstep(0.5, 0.95, ray.y));
    return 3.6 * fade * pow(light, vec3(1.6));
}

vec3 nebula(vec3 ray, vec2 orbit, float time, bool stars) {
    vec3 p = ray * 2.2 + vec3(orbit.x, 0.0, orbit.y) * 0.35;
    float band = exp(-square(dot(ray, vec3(0.803, 0.351, 0.482)) / 0.28));
    float body = smoothstep(0.42, 0.78, fbm(p * 1.4, 4));
    float filaments = fbm(p * 2.6 + 5.0, 3);
    float dust = band * smoothstep(0.5, 0.72, fbm(p * 5.5 + 11.0, 3));
    vec3 gas = mix(vec3(0.35, 0.08, 0.55), vec3(0.9, 0.22, 0.5), smoothstep(0.35, 0.7, filaments));
    gas = gas * body + vec3(0.056, 0.175, 0.455) * smoothstep(0.5, 0.8, filaments);
    gas *= (0.45 + 1.8 * band) * (1.0 - 0.75 * dust);
    vec3 light = vec3(0.6, 0.5, 0.75) * band * (0.18 + 0.32 * fbm(p * 8.0, 2));
    if (stars) light += 1.6 * starField(ray * 150.0, 0.1 + 0.22 * band, time * 6.0);
    return 1.6 * gas + light * (1.0 - 0.6 * dust);
}

vec3 galaxy(vec3 ray, vec2 orbit, float time, bool stars) {
    // Latitude and two coordinates in the tilted galactic plane.
    float lat = dot(ray, vec3(0.622844, 0.521869, -0.582854));
    vec2 plane = vec2(dot(ray, vec3(-0.778729, 0.341988, -0.525952)),
                      dot(ray, vec3(-0.075149, 0.781471, 0.619400)));
    vec2 rotated = mat2(orbit.x, -orbit.y, orbit.y, orbit.x) * plane;
    vec3 p = vec3(rotated * 1.6, lat * 7.0);
    float thickness = smoothstep(-0.3, 1.0, plane.x);
    float band = exp(-square(lat / (0.1 + 0.1 * thickness)));
    float core = exp((plane.x - 1.0) / 0.07 - 40.0 * square(lat));
    float gas = fbm(p, 3);
    float dust = 0.0;
    if (band > 0.02) {
        float n = fbm(p * 2.2 + 4.0 + (gas - 0.5) * vec3(1.2, -0.9, 0.5), 3);
        float lane = exp(-square((lat - 0.1 * (n - 0.5)) / 0.03)) * smoothstep(0.3, 0.55, n);
        dust = lane + 0.8 * exp(-100.0 * square(lat)) * smoothstep(0.55, 0.68, n);
        dust = min(1.0, dust) * smoothstep(-1.0, 0.2, plane.x);
    }
    vec3 tint = mix(vec3(0.42, 0.6, 1.0), vec3(1.0, 0.8, 0.52), min(1.0, 1.3 * core + 0.35 * thickness));
    tint = mix(tint, vec3(0.9, 0.45, 0.72), 0.45 * smoothstep(0.55, 0.8, fbm(p * 1.7 + 9.0, 2)));
    float glow = smoothstep(0.3, 0.8, gas);
    float intensity = band * (0.25 + 0.55 * glow) + core * (0.5 + 0.35 * glow)
                    + 0.08 * exp(-6.25 * square(lat)) * smoothstep(-0.8, 1.0, plane.x);
    vec3 light = mix(tint * intensity, vec3(0.32, 0.16, 0.1) * (0.25 * band + 0.3 * core), 0.85 * dust);
    vec3 color = 1.0 - exp(-light);
    if (stars) {
        float density = 0.06 + 0.22 * band;
        vec3 field = starField(ray * 190.0, density, time * 24.0)
                   + starField(ray * 75.0, density * 0.3, time * 16.0);
        color += field * (1.0 - 0.7 * dust);
    }
    return color;
}

vec3 goldenHour(vec3 ray, vec3 sky, vec2 orbit, bool sun, bool clouds) {
    const vec3 sunDir = vec3(0.551959, 0.189986, 0.811940);
    float angle = acos(clamp(dot(ray, sunDir), -1.0, 1.0));
    if (sun) {
        float halo = 0.8 * exp(-angle / 0.16) + 0.35 * exp(-angle / 0.6);
        sky += vec3(1.0, 0.74, 0.4) * halo;
        sky += vec3(1.5, 1.44, 1.29) * (1.0 - smoothstep(0.03, 0.045, angle));
    }
    if (!clouds) return sky;

    vec3 wind = vec3(orbit.x, 0.5 * orbit.y, orbit.y);
    vec3 p = ray * vec3(2.6, 5.72, 2.6) + 0.5 * wind;
    p += (fbm(p * 0.7 + 3.0, 2) - 0.5) * vec3(0.9, 0.5, 0.9);
    float billows = fbm(p, 4);
    float height = smoothstep(0.0, 0.3, ray.y);
    float coverage = smoothstep(0.47, 0.67, billows + 0.08 * (1.0 - ray.y));
    float rim = clamp(0.45 + 5.0 * (fbm(p + sunDir * 0.25, 3) - billows), 0.0, 1.0);
    vec3 cloud = mix(vec3(0.6, 0.47, 0.6), vec3(1.0, 0.9, 0.78), rim);
    if (sun) cloud = mix(cloud, vec3(1.0, 0.7, 0.4), 0.85 * rim * exp(-2.0 * angle));
    vec3 high = ray * vec3(4.5, 13.5, 4.5) + 0.3 * (2.0 * orbit.x * wind - vec3(1.0, 0.0, 0.0));
    sky = mix(sky, vec3(1.0, 0.9, 0.78), 0.25 * smoothstep(0.52, 0.72, fbm(high, 2)) * height);
    return mix(sky, cloud, coverage * height);
}

void main() {
    vec3 ray = normalize(skyRay);
    int mode = int(ModelOffset.x);
    int flags = int(ModelOffset.y);
    float time = TAU * ColorModulator.a;
    vec2 orbit = vec2(cos(time), sin(time));
    vec3 horizon = ColorModulator.rgb;
    vec3 sky = mix(ZENITH[mode], horizon, exp(-max(ray.y, 0.0) / (mode == 3 ? 0.32 : 0.12)));
    if (ray.y > 0.0) {
        bool stars = (flags & 1) != 0;
        vec3 color;
        if (mode == 0) color = sky + aurora(ray, orbit);
        else if (mode == 1) color = sky + nebula(ray, orbit, time, stars);
        else if (mode == 2) color = sky + galaxy(ray, orbit, time, stars);
        else color = goldenHour(ray, sky, orbit, (flags & 4) != 0, (flags & 2) != 0);
        sky = mix(sky, color, smoothstep(0.0, 0.065, ray.y));
    }
    fragColor = vec4(sky, 1.0);
}
