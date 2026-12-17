package com.magicpro97.za002launcher.detect.gl

internal object CameraGlShaders {
    val vertex = """
        attribute vec2 aPos;         // Quad NDC: (-1,-1), (1,-1), (-1,1), (1,1)
        uniform highp vec2 uViewSize; // Kích thước viewport pass hiện tại (px)
        varying highp vec2 vPx;       // Tọa độ top-down [0..W] × [0..H] khớp QuadTwoPieceLayout 1:1

        void main() {
            gl_Position = vec4(aPos, 0.0, 1.0);
            vPx = vec2((aPos.x * 0.5 + 0.5) * uViewSize.x,
                       (0.5 - aPos.y * 0.5) * uViewSize.y);
        }
    """.trimIndent()

    val oesHeader = """
          #extension GL_OES_EGL_image_external : require
          precision mediump float;
          uniform samplerExternalOES uTex;
          vec4 sampleCamera(highp vec2 uv) { return texture2D(uTex, uv); }
    """.trimIndent()

    val texture2dHeader = """
          precision mediump float;
          uniform sampler2D uTex;
          vec4 sampleCamera(highp vec2 uv) { return texture2D(uTex, uv); }
    """.trimIndent()

    val fragment = """
        varying highp vec2 vPx;

        uniform int uMode;                // 0 = Single-Cam, 1 = 2-Piece Feathered 4-Cam, 2 = 4-Cam Calib Sharp, 3 = Rear FIT
        uniform int uHasFrame;            // 0 = placeholder, 1 = sample texture
        uniform vec4 uPlaceholderColor;
        uniform vec4 uBgColor;
        uniform highp vec2 uViewSize;
        uniform highp float uCornerRadius; // > 0 để bo góc anti-aliased (VD cột phải Full360 18dp)

        // 4 slot: 0=FRONT (hoặc Single active), 1=REAR, 2=LEFT, 3=RIGHT
        uniform highp mat3 uPxToQuad[4];
        uniform highp vec4 uQuadRoi[4];   // (left, top, width, height) trong [0..1]^2 raw mosaic
        uniform highp vec2 uHalfTexelQuad;// (0.5 / quadW, 0.5 / quadH) chống quadrant bleed
        uniform highp mat3 uRawToTex;     // stMatrix * P_inv (OES) hoặc Identity (2D)

        // Tham số QuadTwoPieceLayout (đồng bộ 100% QuadTwoPieceLayout.kt)
        uniform highp vec4 uLayout;       // (W, H, frontSplitY, featherHalfPx)
        uniform highp vec4 uDiag;         // (cx, cy, nx, ny) với nx=(H-cy)/len, ny=cx/len

        // Tham số Calibration (uMode == 2): -1 = không áp dụng
        uniform int uSelectedSlot;        // 0..3
        uniform int uSwapSrcSlot;         // 0..3
        uniform int uSwapDstSlot;         // 0..3

        vec4 sampleSlot(int idx, highp vec2 px) {
            highp vec2 uvQuad;
            highp vec4 roi;
            // Tránh dynamic array indexing (vài driver GLES 2.0 PowerVR không tối ưu hoặc lỗi index biến)
            if (idx == 0) {
                uvQuad = (uPxToQuad[0] * vec3(px, 1.0)).xy;
                roi = uQuadRoi[0];
            } else if (idx == 1) {
                uvQuad = (uPxToQuad[1] * vec3(px, 1.0)).xy;
                roi = uQuadRoi[1];
            } else if (idx == 2) {
                uvQuad = (uPxToQuad[2] * vec3(px, 1.0)).xy;
                roi = uQuadRoi[2];
            } else {
                uvQuad = (uPxToQuad[3] * vec3(px, 1.0)).xy;
                roi = uQuadRoi[3];
            }
            // Clamp nghiêm ngặt trong biên quadrant với lề 0.5 texel -> 0 rò pixel giữa 4 camera!
            uvQuad = clamp(uvQuad, uHalfTexelQuad, 1.0 - uHalfTexelQuad);
            highp vec2 uvRaw = roi.xy + uvQuad * roi.zw;
            highp vec2 uvTex = (uRawToTex * vec3(uvRaw, 1.0)).xy;
            return sampleCamera(uvTex);
        }

        vec4 applyRoundedCorner(vec4 col) {
            if (uCornerRadius <= 0.5) return col;
            highp vec2 halfSz = uViewSize * 0.5;
            highp vec2 q = abs(vPx - halfSz) - (halfSz - vec2(uCornerRadius));
            highp float dist = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - uCornerRadius;
            float cov = 1.0 - smoothstep(-0.75, 0.75, dist);
            return mix(uBgColor, col, cov);
        }

        void main() {
            if (uMode == 3) {
                highp vec2 uv = (uPxToQuad[0] * vec3(vPx, 1.0)).xy;
                if (any(lessThan(uv, vec2(0.0))) || any(greaterThan(uv, vec2(1.0)))) {
                    gl_FragColor = vec4(0.0392157, 0.0666667, 0.12549, 1.0);
                } else {
                    gl_FragColor = uHasFrame == 0 ? uPlaceholderColor : sampleSlot(0, vPx);
                }
                return;
            }

            if (uHasFrame == 0) {
                gl_FragColor = applyRoundedCorner(uPlaceholderColor);
                return;
            }

            // (a) Mode 0: Đơn-cam (Home single, Full360 cột phải, Xi-nhan, TurnCalib) — 1 texture fetch!
            if (uMode == 0) {
                gl_FragColor = applyRoundedCorner(sampleSlot(0, vPx));
                return;
            }

            highp float frontSplitY = uLayout.z;
            highp float dx = vPx.x - uDiag.x;
            highp float dy = vPx.y - uDiag.y;
            highp float sDist = min(dx * uDiag.z + dy * uDiag.w, -dx * uDiag.z + dy * uDiag.w);

            // (c) Mode 2: 4-Cam Calibration — đường cắt nét 0px + dim/highlight theo đa giác (1 fetch!)
            if (uMode == 2) {
                int slot;
                if (vPx.y <= frontSplitY) {
                    slot = 0;
                } else if (sDist >= 0.0) {
                    slot = 1;
                } else {
                    slot = (vPx.x <= uDiag.x) ? 2 : 3;
                }
                vec4 col = sampleSlot(slot, vPx);
                if (slot != uSelectedSlot && slot != uSwapDstSlot) {
                    col.rgb = mix(col.rgb, vec3(0.0), 0.40);           // 0x66000000 dim
                }
                if (slot == uSwapSrcSlot) {
                    col.rgb = mix(col.rgb, vec3(0.20, 0.47, 1.0), 0.20); // 0x333378FF
                } else if (slot == uSwapDstSlot) {
                    col.rgb = mix(col.rgb, vec3(0.13, 0.77, 0.37), 0.20); // 0x3322C55E
                }
                gl_FragColor = applyRoundedCorner(col);
                return;
            }

            // (b) Mode 1: 2-Piece Feathered 4-Cam — trung bình ~1.08 texture fetch/px, 0 ALPHA_8 bitmap!
            highp float halfF = uLayout.w;
            float aFront = 1.0 - smoothstep(frontSplitY - halfF, frontSplitY + halfF, vPx.y);
            if (aFront >= 0.999) {
                gl_FragColor = applyRoundedCorner(sampleSlot(0, vPx));
                return;
            }
            float aRear = smoothstep(-halfF, halfF, sDist);
            vec4 rearCluster;
            if (aRear >= 0.999) {
                rearCluster = sampleSlot(1, vPx);
            } else {
                int sideIdx = (vPx.x <= uDiag.x) ? 2 : 3;
                vec4 sideCol = sampleSlot(sideIdx, vPx);
                rearCluster = (aRear <= 0.001) ? sideCol : mix(sideCol, sampleSlot(1, vPx), aRear);
            }
            vec4 finalCol = (aFront <= 0.001) ? rearCluster : mix(rearCluster, sampleSlot(0, vPx), aFront);
            gl_FragColor = applyRoundedCorner(finalCol);
        }
    """.trimIndent()

}
