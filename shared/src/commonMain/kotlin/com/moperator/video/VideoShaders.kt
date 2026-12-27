package com.moperator.video

/**
 * The effect passes in GLSL ES for Android and in Metal for iOS, side by side so they stay in step. Every
 * pass samples `image` with `texel` its reciprocal size; [uniforms] lists the rest in the order
 * [Gpu.draw] receives them ("name" or "name:components"), [samplers] the other textures.
 *
 * In Metal the uniforms arrive packed after (1/image size, 1/target size): u[0] holds those, u[1..3] the
 * pass's own. The Metal sources keep GL's operation order.
 */
internal enum class Shader(val glsl: String, val msl: String, uniforms: String = "", samplers: String = "") {
    COPY(
        "void main() { gl_FragColor=texture2D(image,uv); }",
        "fragment float4 copy(ARGS) { UV return image.sample(si, uv); }",
    ),
    /** The [area] of a clip's picture (left, top, width, height), turned to bottom row first. Never samples outside it. */
    CROP(
        """
            uniform vec4 area;
            uniform vec2 size;
            void main() {
                vec2 at=gl_FragCoord.xy/size;
                vec2 location=area.xy+vec2(at.x,1.0-at.y)*area.zw;
                location=clamp(location,area.xy+texel*.5,area.xy+area.zw-texel*.5);
                gl_FragColor=vec4(texture2D(image,location).rgb,1.0);
            }
        """,
        """
            fragment float4 crop(ARGS) {
                UV
                float4 area = u[1];
                float2 at = in.position.xy / u[2].xy;
                float2 location = area.xy + float2(at.x, 1.0 - at.y) * area.zw;
                location = clamp(location, area.xy + texel * .5, area.xy + area.zw - texel * .5);
                return float4(image.sample(si, location).rgb, 1.0);
            }
        """,
        uniforms = "area:4 size:2",
    ),
    FEEDBACK(
        """
            void main() {
                mediump vec2 centered=uv+vec2(-.5);
                vec2 scaled=centered*.99;
                vec2 location=vec2(dot(scaled,vec2(.999847695,-.017452406)),
                    dot(scaled,vec2(.017452406,.999847695)));
                gl_FragColor=texture2D(image,location+vec2(.5));
            }
        """,
        """
            fragment float4 feedback(ARGS) {
                UV
                float2 centered = uv + float2(-.5);
                float2 scaled = centered * .99;
                float2 location = float2(dot(scaled, float2(.999847695, -.017452406)), dot(scaled, float2(.017452406, .999847695)));
                return image.sample(si, location + float2(.5));
            }
        """,
    ),
    PHOTO(
        """
            uniform float turn, saturation, inverted, zoom;
            uniform vec2 levels;
            void main() {
                vec2 location=uv+vec2(-.5);
                location=location/zoom;
                location=location+vec2(.5);
                mediump vec3 p=texture2D(image,location).rgb;
                vec3 axis=vec3(.57735002);
                float angle=turn*6.28318548, co=cos(angle), si=sin(angle);
                vec3 tangent=(p.zxy*axis-p.yzx*axis)*vec3(si);
                tangent=p*vec3(co)+tangent;
                float projection=dot(axis,p)*.57735002;
                vec3 rotated=vec3(projection)*vec3(1.0-co)+tangent;
                rotated=(rotated+vec3(-.5))*vec3(levels.x)+vec3(levels.y);
                rotated=rotated+vec3(.5);
                float luma=dot(rotated,vec3(.299,.587,.114));
                vec3 rgb=vec3(saturation)*(rotated-vec3(luma))+vec3(luma);
                vec3 inverse=rgb*vec3(-2.)+vec3(1.);
                gl_FragColor=vec4(vec3(inverted)*inverse+rgb,1.0);
            }
        """,
        """
            fragment float4 photo(ARGS) {
                UV
                float turn = u[1].x, saturation = u[1].y, inverted = u[1].z, zoom = u[1].w;
                float2 levels = u[2].xy;
                float2 location = uv + float2(-.5);
                location = location / zoom;
                location = location + float2(.5);
                float3 p = image.sample(si, location).rgb;
                float3 axis = float3(.57735002);
                float angle = turn * 6.28318548, co = cos(angle), si2 = sin(angle);
                float3 tangent = (p.zxy * axis - p.yzx * axis) * float3(si2);
                tangent = p * float3(co) + tangent;
                float projection = dot(axis, p) * .57735002;
                float3 rotated = float3(projection) * float3(1.0 - co) + tangent;
                rotated = (rotated + float3(-.5)) * float3(levels.x) + float3(levels.y);
                rotated = rotated + float3(.5);
                float luma = dot(rotated, float3(.299, .587, .114));
                float3 rgb = float3(saturation) * (rotated - float3(luma)) + float3(luma);
                float3 inverse = rgb * float3(-2.) + float3(1.);
                return float4(float3(inverted) * inverse + rgb, 1.0);
            }
        """,
        uniforms = "turn saturation inverted zoom levels:2",
    ),
    DOWNSAMPLE(
        """
            void main() {
                gl_FragColor=(texture2D(image,uv+texel)+texture2D(image,uv+texel*vec2(1.,-1.))+
                    texture2D(image,uv+texel*vec2(-1.,1.))+texture2D(image,uv-texel))*.25;
            }
        """,
        """
            fragment float4 downsample(ARGS) {
                UV
                return (image.sample(si, uv + texel) + image.sample(si, uv + texel * float2(1., -1.)) +
                    image.sample(si, uv + texel * float2(-1., 1.)) + image.sample(si, uv - texel)) * .25;
            }
        """,
    ),
    BLUR(
        """
            uniform vec2 axis;
            void main() {
                vec2 step=texel*axis;
                vec4 sum=texture2D(image,step*vec2(1.38461542)+uv)*vec4(.31621623);
                sum=texture2D(image,uv)*vec4(.227027029)+sum;
                sum=texture2D(image,step*vec2(-1.38461542)+uv)*vec4(.31621623)+sum;
                sum=texture2D(image,step*vec2(3.23076916)+uv)*vec4(.0702702701)+sum;
                gl_FragColor=texture2D(image,step*vec2(-3.23076916)+uv)*vec4(.0702702701)+sum;
            }
        """,
        """
            fragment float4 blur(ARGS) {
                UV
                float2 step = texel * u[1].xy;
                float4 sum = image.sample(si, step * float2(1.38461542) + uv) * float4(.31621623);
                sum = image.sample(si, uv) * float4(.227027029) + sum;
                sum = image.sample(si, step * float2(-1.38461542) + uv) * float4(.31621623) + sum;
                sum = image.sample(si, step * float2(3.23076916) + uv) * float4(.0702702701) + sum;
                return image.sample(si, step * float2(-3.23076916) + uv) * float4(.0702702701) + sum;
            }
        """,
        uniforms = "axis:2",
    ),
    QUANTIZE(
        "void main() { gl_FragColor=vec4(floor(texture2D(image,uv).rgb*128.0)/128.0,1.0); }",
        "fragment float4 quantize(ARGS) { UV return float4(floor(image.sample(si, uv).rgb * 128.0) / 128.0, 1.0); }",
    ),
    BINARY(
        """
            uniform mediump sampler2D thresholds;
            uniform vec3 light;
            void main() {
                mediump vec3 p=texture2D(image,uv).rgb;
                vec3 linear=p*(p*(p*.305306017+.682171106)+.0125228781);
                float luma=dot(linear,vec3(.212672904,.715152204,.0721750036));
                float threshold=texture2D(thresholds,uv/texel/4.0).r+.001953125;
                gl_FragColor=vec4(luma<threshold?vec3(0.,0.,5./255.):light,1.0);
            }
        """,
        """
            fragment float4 binary(ARGS) {
                UV
                float3 light = u[1].xyz;
                float3 p = image.sample(si, uv).rgb;
                float3 linear = p * (p * (p * .305306017 + .682171106) + .0125228781);
                float luma = dot(linear, float3(.212672904, .715152204, .0721750036));
                float threshold = t1.sample(s1, uv / texel / 4.0).r + .001953125;
                return float4(luma < threshold ? float3(0., 0., 5. / 255.) : light, 1.0);
            }
        """,
        uniforms = "light:3",
        samplers = "thresholds",
    ),
    MIRROR(
        """
            uniform float sector;
            void main() {
                mediump vec2 p=uv-.5;
                float reciprocal=1.0/max(abs(p.x),abs(p.y));
                float ratio=reciprocal*min(abs(p.x),abs(p.y));
                float square=ratio*ratio;
                float polynomial=(((.0208350997*square-.0851330012)*square+.180141002)*square-.330299497)*square+.999866009;
                float correction=(polynomial*ratio)*-2.0+1.57079637;
                float a=ratio*polynomial+(abs(p.x)<abs(p.y)?correction:0.0);
                a=(p.x<0.?-3.14159274:0.0)+a;
                if (min(p.x,p.y)<0. && max(p.x,p.y)>=0.) a=-a;
                a=(-sector)*floor(a/sector)+a;
                a=min(a,sector-a);
                float radius=dot(p,p);
                radius=sqrt(radius);
                vec2 q=vec2(cos(a),sin(a))*vec2(radius)+vec2(.5);
                q=max(-q,min(2.0-q,q));
                gl_FragColor=texture2D(image,q);
            }
        """,
        """
            fragment float4 mirror(ARGS) {
                UV
                float sector = u[1].x;
                float2 p = uv - .5;
                float reciprocal = 1.0 / max(abs(p.x), abs(p.y));
                float ratio = reciprocal * min(abs(p.x), abs(p.y));
                float square = ratio * ratio;
                float polynomial = (((.0208350997 * square - .0851330012) * square + .180141002) * square - .330299497) * square + .999866009;
                float correction = (polynomial * ratio) * -2.0 + 1.57079637;
                float a = ratio * polynomial + (abs(p.x) < abs(p.y) ? correction : 0.0);
                a = (p.x < 0. ? -3.14159274 : 0.0) + a;
                if (min(p.x, p.y) < 0. && max(p.x, p.y) >= 0.) a = -a;
                a = (-sector) * floor(a / sector) + a;
                a = min(a, sector - a);
                float radius = dot(p, p);
                radius = sqrt(radius);
                float2 q = float2(cos(a), sin(a)) * float2(radius) + float2(.5);
                q = max(-q, min(2.0 - q, q));
                return image.sample(si, q);
            }
        """,
        uniforms = "sector",
    ),
    ANALOG(
        """
            uniform vec4 clockAndJitter;
            uniform float drift;
            void main() {
                float noise=fract(sin(dot(vec2(uv.y,clockAndJitter.x),vec2(12.9898005,78.2330017)))*43758.5469)*2.0-1.0;
                float amount=abs(noise)>=clockAndJitter.w?clockAndJitter.z:0.;
                float x=noise*amount+uv.x;
                vec2 base=vec2(fract(x),uv.y);
                float green=sin(uv.y+clockAndJitter.y)*drift+x;
                vec2 shifted=vec2(fract(green),uv.y);
                vec3 p=texture2D(image,base).rgb;
                p.g=texture2D(image,shifted).g;
                gl_FragColor=vec4(p,1.0);
            }
        """,
        """
            // The row jitter hashes sin() so steeply that every GPU's sin gives other rows. This is SwiftShader's
            // (src/Pipeline/ShaderCore.cpp), the Android emulator's GPU, with the fused multiply-adds its compiler
            // emits.
            float jitterSin(float x) {
                const float q = 0.25;
                float x2 = fma(x, -as_type<float>(0x3e22f983u), q);  // 1 / (2 * 3.1415926535f)
                float z = q - abs(x2 - rint(x2));
                float z2 = z * z;
                // (36288 - 20736 sqrt 3) / 5, 288 sqrt 3 - 540, (47 - 9 sqrt 3) / 5
                return fma(fma(as_type<float>(0x4294e0b6u), z2, as_type<float>(0xc224ad6fu)), z2, as_type<float>(0x40c908acu)) * z;
            }

            fragment float4 analog(ARGS) {
                UV
                float4 clockAndJitter = u[1];
                float drift = u[2].x;
                float hashed = jitterSin(fma(clockAndJitter.x, 78.2330017, uv.y * 12.9898005)) * 43758.5469;
                float noise = (hashed - floor(hashed)) * 2.0 - 1.0;
                float amount = abs(noise) >= clockAndJitter.w ? clockAndJitter.z : 0.;
                float x = fma(noise, amount, uv.x);
                float2 base = float2(fract(x), uv.y);
                float green = fma(jitterSin(uv.y + clockAndJitter.y), drift, x);
                float2 shifted = float2(fract(green), uv.y);
                float3 p = image.sample(si, base).rgb;
                p.g = image.sample(si, shifted).g;
                return float4(p, 1.0);
            }
        """,
        uniforms = "clockAndJitter:4 drift",
    ),
    CHROMA(
        """
            uniform vec3 keyColor;
            uniform mediump sampler2D underlay;
            vec2 chroma(vec3 c) { float y=dot(c,vec3(.298900008,.586600006,.114500001)); return (c.rb-y)*vec2(.713199973,.564700007); }
            void main() {
                vec3 p=texture2D(image,uv).rgb;
                if (distance(chroma(p),chroma(keyColor))<.5) p=texture2D(underlay,uv).rgb;
                gl_FragColor=vec4(p,1.0);
            }
        """,
        """
            float2 chromaOf(float3 c) { float y = dot(c, float3(.298900008, .586600006, .114500001)); return (c.rb - y) * float2(.713199973, .564700007); }

            fragment float4 chroma(ARGS) {
                UV
                float3 keyColor = u[1].xyz;
                float3 p = image.sample(si, uv).rgb;
                if (distance(chromaOf(p), chromaOf(keyColor)) < .5) p = t1.sample(s1, uv).rgb;
                return float4(p, 1.0);
            }
        """,
        uniforms = "keyColor:3",
        samplers = "underlay",
    ),
    PALETTE(
        """
            uniform mediump sampler2D noise, cube;
            uniform float spread, opacity;
            void main() {
                vec4 p=texture2D(image,uv);
                vec3 n=texture2D(noise,uv/texel/8.0).rgb-.5;
                vec3 index=clamp(n*vec3(spread)+p.grb,vec3(.1),vec3(1.));
                float slice=floor((1.0-index.b)*16.0);
                vec3 mapped=texture2D(cube,vec2(index.x,(slice+index.y)/16.0)).rgb;
                gl_FragColor=vec4(vec3(opacity)*(mapped-p.rgb)+p.rgb,p.a);
            }
        """,
        """
            fragment float4 palette(ARGS) {
                UV
                float spread = u[1].x, opacity = u[1].y;
                float4 p = image.sample(si, uv);
                float3 n = t1.sample(s1, uv / texel / 8.0).rgb - .5;
                float3 index = clamp(n * float3(spread) + p.grb, float3(.1), float3(1.));
                float slice = floor((1.0 - index.b) * 16.0);
                float3 mapped = t2.sample(s2, float2(index.x, (slice + index.y) / 16.0)).rgb;
                return float4(float3(opacity) * (mapped - p.rgb) + p.rgb, p.a);
            }
        """,
        uniforms = "spread opacity",
        samplers = "noise cube",
    );

    /** (name, components) of each uniform, in [Gpu.draw] order. */
    val uniforms: List<Pair<String, Int>> = uniforms.split(' ').filter { it.isNotEmpty() }
        .map { it.substringBefore(':') to it.substringAfter(':', "1").toInt() }
    val samplers: List<String> = samplers.split(' ').filter { it.isNotEmpty() }

    /** The Metal fragment function. */
    val function get() = name.lowercase()

    companion object {
        const val GLSL_VERTEX = "attribute vec2 position; varying mediump vec2 uv; void main() { gl_Position=vec4(position,0.0,1.0); uv=position*.5+.5; }"
        const val GLSL_HEADER = "precision highp float; varying mediump vec2 uv; uniform mediump sampler2D image; uniform vec2 texel;\n"
        const val MSL_HEADER = """
#include <metal_stdlib>
using namespace metal;
struct V { float4 position [[position]]; };
vertex V fullscreen(uint id [[vertex_id]]) {
    float2 p = float2((id << 1) & 2, id & 2);
    V v; v.position = float4(p * 2.0 - 1.0, 0.0, 1.0); return v;
}
#define ARGS V in [[stage_in]], constant float4* u [[buffer(0)]], texture2d<float> image [[texture(0)]], sampler si [[sampler(0)]], \
    texture2d<float> t1 [[texture(1)]], sampler s1 [[sampler(1)]], texture2d<float> t2 [[texture(2)]], sampler s2 [[sampler(2)]]
#define UV float2 uv = in.position.xy * u[0].zw; float2 texel = u[0].xy;
"""

        /** Every pass in one Metal library. */
        val metalLibrary: String get() = MSL_HEADER + entries.joinToString("\n") { it.msl }
    }
}
