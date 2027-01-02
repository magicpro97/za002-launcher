package com.magicpro97.za002launcher.detect.gl

/**
 * OpenGL ES 2.0 shaders for the 3D Surround View Orbit mode:
 * 1. Bowl shader: maps the 4 live OES camera streams (FRONT/REAR/LEFT/RIGHT) onto the
 *    3D bowl mesh reusing `dewarpUv()` and `uQuadRoi[0..3]` + `uRawToTex` from PR #74/#75.
 * 2. Vehicle & Alert Ring shader: lightweight directional + hemisphere PBR-lite shading
 *    with emissive support for VinFast VF3 headlights/taillights and the `<50cm` warning ring.
 */
internal object Camera3dOrbitShaders {
    val meshVertex = """
        attribute vec3 aPos;
        attribute vec3 aNormal;
        attribute vec2 aUv;

        uniform highp mat4 uMvp;

        varying highp vec3 vWorldPos;
        varying highp vec3 vNormal;
        varying highp vec2 vUv;

        void main() {
            vWorldPos = aPos;
            vNormal = aNormal;
            vUv = aUv;
            gl_Position = uMvp * vec4(aPos, 1.0);
        }
    """.trimIndent()

    val bowlFragmentOes = """
        #extension GL_OES_EGL_image_external : require
        precision mediump float;

        uniform samplerExternalOES uTex;
        uniform int uHasFrame;
        uniform highp vec4 uQuadRoi[4];      // 0=FRONT, 1=REAR, 2=LEFT, 3=RIGHT
        uniform highp vec2 uHalfTexelQuad;
        uniform highp mat3 uRawToTex;

        uniform int uDewarpEnabled;
        uniform highp vec4 uDewarpIntrinsic;
        uniform highp vec4 uDewarpRect;

        varying highp vec3 vWorldPos;
        varying highp vec3 vNormal;
        varying highp vec2 vUv;

        highp vec2 dewarpUv(highp vec2 uvRect) {
            if (uDewarpEnabled == 0) return uvRect;
            highp vec2 p = (uvRect - vec2(0.5)) * uDewarpRect.xy;
            highp float r = length(p);
            highp float theta = atan(r);
            highp float t2 = theta * theta;
            highp float thetaD = theta * (1.0 + t2 * (uDewarpRect.z + t2 * uDewarpRect.w));
            highp float scale = (r > 1e-5) ? (thetaD / r) : 1.0;
            return uDewarpIntrinsic.zw + uDewarpIntrinsic.xy * p * scale;
        }

        vec4 sampleQuad(int slot, highp vec2 uvQuad) {
            highp vec4 roi = (slot == 0) ? uQuadRoi[0]
                           : (slot == 1) ? uQuadRoi[1]
                           : (slot == 2) ? uQuadRoi[2]
                                         : uQuadRoi[3];
            highp vec2 q = clamp(dewarpUv(uvQuad), uHalfTexelQuad, 1.0 - uHalfTexelQuad);
            highp vec2 uvRaw = roi.xy + q * roi.zw;
            highp vec2 uvTex = (uRawToTex * vec3(uvRaw, 1.0)).xy;
            return texture2D(uTex, uvTex);
        }

        void main() {
            if (uHasFrame == 0) {
                gl_FragColor = vec4(0.08, 0.12, 0.18, 1.0);
                return;
            }
            // glTF Y-up: X = left/right, Z = -front/+rear, Y = height above ground
            highp float x = vWorldPos.x;
            highp float z = vWorldPos.z;
            highp float y = vWorldPos.y;
            highp float ax = abs(x);
            highp float az = abs(z);

            // Project world point into normalized [0..1]^2 UV for each camera sector
            highp vec2 uvFront = vec2(x / 6.0 + 0.5, clamp(1.0 - (-z + y * 0.8) / 5.4, 0.0, 1.0));
            highp vec2 uvRear  = vec2(-x / 6.0 + 0.5, clamp(1.0 - (z + y * 0.8) / 5.4, 0.0, 1.0));
            highp vec2 uvLeft  = vec2((z / 6.0) + 0.5, clamp(1.0 - (-x + y * 0.8) / 5.4, 0.0, 1.0));
            highp vec2 uvRight = vec2((-z / 6.0) + 0.5, clamp(1.0 - (x + y * 0.8) / 5.4, 0.0, 1.0));

            vec4 colFB = (z <= 0.0) ? sampleQuad(0, uvFront) : sampleQuad(1, uvRear);
            vec4 colLR = (x <= 0.0) ? sampleQuad(2, uvLeft)  : sampleQuad(3, uvRight);

            // Smooth diagonal feather across the 45-degree quadrant boundaries
            highp float diagWeight = smoothstep(-0.35, 0.35, ax - az);
            vec4 color = mix(colFB, colLR, diagWeight);

            // Subtle vignette near the top rim of the bowl
            float rimShade = clamp(1.0 - y * 0.12, 0.72, 1.0);
            gl_FragColor = vec4(color.rgb * rimShade, 1.0);
        }
    """.trimIndent()

    val litVehicleFragment = """
        precision mediump float;

        uniform vec4 uBaseColor;
        uniform vec3 uEmissive;
        uniform float uAlertPulse; // 0.0 = normal, 0..1 = pulsing <50cm alert intensity

        varying highp vec3 vWorldPos;
        varying highp vec3 vNormal;

        void main() {
            vec3 n = normalize(vNormal);
            vec3 lightDir = normalize(vec3(0.35, 0.85, 0.42));
            float ndotl = max(dot(n, lightDir), 0.0);
            float hemi = 0.45 + 0.35 * clamp(n.y * 0.5 + 0.5, 0.0, 1.0);
            vec3 lit = uBaseColor.rgb * (hemi + 0.55 * ndotl) + uEmissive * (1.0 + uAlertPulse * 0.8);
            gl_FragColor = vec4(clamp(lit, 0.0, 1.0), uBaseColor.a);
        }
    """.trimIndent()
}
