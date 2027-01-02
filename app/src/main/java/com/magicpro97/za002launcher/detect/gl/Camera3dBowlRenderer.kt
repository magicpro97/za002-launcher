package com.magicpro97.za002launcher.detect.gl

import android.content.Context
import android.opengl.GLES11Ext.GL_TEXTURE_EXTERNAL_OES
import android.opengl.GLES20.*
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Lightweight OpenGL ES 2.0 renderer for the 3D Surround View Orbit mode.
 *
 * Uploads pre-built Sculta `.glb` assets (`assets/3d/vf3_body.glb`,
 * `assets/3d/surround_bowl.glb`, `assets/3d/ultra_close_ring.glb`) into VBO/IBO
 * buffers once on the GL thread, then renders:
 *   1. The 3D surround bowl textured with the 4 live OES camera streams.
 *   2. The `<50cm` ultra-close warning ring (pulsing red when [ultraCloseActive] is true).
 *   3. The VinFast VF3 3D model at the center.
 */
internal class Camera3dBowlRenderer {
    private class GpuPrimitive(
        val vboId: Int,
        val iboId: Int,
        val indexCount: Int,
        val material: GlbMaterial,
    )

    private var bowlProgram = 0
    private var litProgram = 0
    private var bowlPrims: List<GpuPrimitive> = emptyList()
    private var vf3Prims: List<GpuPrimitive> = emptyList()
    private var ringPrims: List<GpuPrimitive> = emptyList()
    private var initialized = false

    fun initIfNeeded(context: Context): Boolean {
        if (initialized) return true
        return try {
            bowlProgram = linkProgram(Camera3dOrbitShaders.meshVertex, Camera3dOrbitShaders.bowlFragmentOes)
            litProgram = linkProgram(Camera3dOrbitShaders.meshVertex, Camera3dOrbitShaders.litVehicleFragment)
            bowlPrims = uploadScene(loadAssetGlb(context, ASSET_SURROUND_BOWL))
            vf3Prims = uploadScene(loadAssetGlb(context, ASSET_VF3_BODY))
            ringPrims = uploadScene(loadAssetGlb(context, ASSET_ULTRA_CLOSE_RING))
            initialized = true
            true
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to initialize 3D orbit renderer", t)
            release()
            false
        }
    }

    fun render(
        width: Int,
        height: Int,
        orbit: TouchOrbitController,
        oesTextureId: Int,
        hasFrame: Boolean,
        quadRois: FloatArray,
        rawToTex: FloatArray,
        halfTexelU: Float,
        halfTexelV: Float,
        dewarpEnabled: Boolean,
        dewarpIntrinsic: FloatArray,
        dewarpRect: FloatArray,
        ultraCloseActive: Boolean,
        alertPulse: Float,
    ) {
        if (!initialized || width <= 0 || height <= 0) return

        val mvp = orbit.computeMvpMatrix(aspect = width.toFloat() / height.toFloat())
        glViewport(0, 0, width, height)
        glEnable(GL_DEPTH_TEST)
        glDepthFunc(GL_LEQUAL)
        glClearColor(0.04f, 0.07f, 0.12f, 1.0f)
        glClear(GL_COLOR_BUFFER_BIT or GL_DEPTH_BUFFER_BIT)

        // 1. 3D Surround Bowl with 4 live OES camera streams
        glUseProgram(bowlProgram)
        glUniformMatrix4fv(glGetUniformLocation(bowlProgram, "uMvp"), 1, false, mvp, 0)
        glUniform1i(glGetUniformLocation(bowlProgram, "uHasFrame"), if (hasFrame) 1 else 0)
        glUniform4fv(glGetUniformLocation(bowlProgram, "uQuadRoi"), 4, quadRois, 0)
        glUniform2f(glGetUniformLocation(bowlProgram, "uHalfTexelQuad"), halfTexelU, halfTexelV)
        glUniformMatrix3fv(glGetUniformLocation(bowlProgram, "uRawToTex"), 1, false, rawToTex, 0)
        glUniform1i(glGetUniformLocation(bowlProgram, "uDewarpEnabled"), if (dewarpEnabled) 1 else 0)
        glUniform4fv(glGetUniformLocation(bowlProgram, "uDewarpIntrinsic"), 1, dewarpIntrinsic, 0)
        glUniform4fv(glGetUniformLocation(bowlProgram, "uDewarpRect"), 1, dewarpRect, 0)
        glActiveTexture(GL_TEXTURE0)
        glBindTexture(GL_TEXTURE_EXTERNAL_OES, oesTextureId)
        glUniform1i(glGetUniformLocation(bowlProgram, "uTex"), 0)
        drawPrimitives(bowlProgram, bowlPrims, applyMaterial = false, alertPulse = 0f)

        // 2. VinFast VF3 3D Model at center
        glUseProgram(litProgram)
        glUniformMatrix4fv(glGetUniformLocation(litProgram, "uMvp"), 1, false, mvp, 0)
        drawPrimitives(litProgram, vf3Prims, applyMaterial = true, alertPulse = 0f)

        // 3. <50cm Ultra-Close Warning Ring
        if (ultraCloseActive) {
            drawPrimitives(litProgram, ringPrims, applyMaterial = true, alertPulse = alertPulse.coerceIn(0f, 1f))
        }

        glDisable(GL_DEPTH_TEST)
    }

    fun release() {
        deletePrimitives(bowlPrims)
        deletePrimitives(vf3Prims)
        deletePrimitives(ringPrims)
        bowlPrims = emptyList()
        vf3Prims = emptyList()
        ringPrims = emptyList()
        if (bowlProgram != 0) glDeleteProgram(bowlProgram)
        if (litProgram != 0) glDeleteProgram(litProgram)
        bowlProgram = 0
        litProgram = 0
        initialized = false
    }

    private fun loadAssetGlb(context: Context, assetPath: String): GlbScene =
        context.assets.open(assetPath).use { GlbMeshLoader.parse(it) }

    private fun uploadScene(scene: GlbScene): List<GpuPrimitive> = scene.primitives.map { prim ->
        val strideFloats = 8 // pos(3) + normal(3) + uv(2)
        val interleaved = FloatArray(prim.vertexCount * strideFloats)
        for (i in 0 until prim.vertexCount) {
            val dst = i * strideFloats
            interleaved[dst] = prim.positions[i * 3]
            interleaved[dst + 1] = prim.positions[i * 3 + 1]
            interleaved[dst + 2] = prim.positions[i * 3 + 2]
            interleaved[dst + 3] = prim.normals[i * 3]
            interleaved[dst + 4] = prim.normals[i * 3 + 1]
            interleaved[dst + 5] = prim.normals[i * 3 + 2]
            interleaved[dst + 6] = prim.uvs[i * 2]
            interleaved[dst + 7] = prim.uvs[i * 2 + 1]
        }

        val ids = IntArray(2)
        glGenBuffers(2, ids, 0)
        val vbo = ids[0]
        val ibo = ids[1]

        val vBuf = ByteBuffer.allocateDirect(interleaved.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        vBuf.put(interleaved).position(0)
        glBindBuffer(GL_ARRAY_BUFFER, vbo)
        glBufferData(GL_ARRAY_BUFFER, interleaved.size * 4, vBuf, GL_STATIC_DRAW)

        val iBuf = ByteBuffer.allocateDirect(prim.indices.size * 2).order(ByteOrder.nativeOrder()).asShortBuffer()
        iBuf.put(prim.indices).position(0)
        glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, ibo)
        glBufferData(GL_ELEMENT_ARRAY_BUFFER, prim.indices.size * 2, iBuf, GL_STATIC_DRAW)

        glBindBuffer(GL_ARRAY_BUFFER, 0)
        glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, 0)
        GpuPrimitive(vbo, ibo, prim.indices.size, prim.material)
    }

    private fun drawPrimitives(
        program: Int,
        prims: List<GpuPrimitive>,
        applyMaterial: Boolean,
        alertPulse: Float,
    ) {
        val aPos = glGetAttribLocation(program, "aPos")
        val aNormal = glGetAttribLocation(program, "aNormal")
        val aUv = glGetAttribLocation(program, "aUv")
        val uBaseColor = if (applyMaterial) glGetUniformLocation(program, "uBaseColor") else -1
        val uEmissive = if (applyMaterial) glGetUniformLocation(program, "uEmissive") else -1
        val uAlertPulse = if (applyMaterial) glGetUniformLocation(program, "uAlertPulse") else -1

        val strideBytes = 8 * 4
        for (p in prims) {
            if (applyMaterial) {
                if (uBaseColor >= 0) glUniform4fv(uBaseColor, 1, p.material.baseColor, 0)
                if (uEmissive >= 0) glUniform3fv(uEmissive, 1, p.material.emissive, 0)
                if (uAlertPulse >= 0) glUniform1f(uAlertPulse, alertPulse)
            }
            glBindBuffer(GL_ARRAY_BUFFER, p.vboId)
            glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, p.iboId)
            if (aPos >= 0) {
                glEnableVertexAttribArray(aPos)
                glVertexAttribPointer(aPos, 3, GL_FLOAT, false, strideBytes, 0)
            }
            if (aNormal >= 0) {
                glEnableVertexAttribArray(aNormal)
                glVertexAttribPointer(aNormal, 3, GL_FLOAT, false, strideBytes, 3 * 4)
            }
            if (aUv >= 0) {
                glEnableVertexAttribArray(aUv)
                glVertexAttribPointer(aUv, 2, GL_FLOAT, false, strideBytes, 6 * 4)
            }
            glDrawElements(GL_TRIANGLES, p.indexCount, GL_UNSIGNED_SHORT, 0)
        }
        if (aPos >= 0) glDisableVertexAttribArray(aPos)
        if (aNormal >= 0) glDisableVertexAttribArray(aNormal)
        if (aUv >= 0) glDisableVertexAttribArray(aUv)
        glBindBuffer(GL_ARRAY_BUFFER, 0)
        glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, 0)
    }

    private fun deletePrimitives(prims: List<GpuPrimitive>) {
        if (prims.isEmpty()) return
        val ids = IntArray(prims.size * 2)
        prims.forEachIndexed { idx, p ->
            ids[idx * 2] = p.vboId
            ids[idx * 2 + 1] = p.iboId
        }
        glDeleteBuffers(ids.size, ids, 0)
    }

    private fun linkProgram(vertexSrc: String, fragmentSrc: String): Int {
        val vs = compileShader(GL_VERTEX_SHADER, vertexSrc)
        val fs = compileShader(GL_FRAGMENT_SHADER, fragmentSrc)
        val prog = glCreateProgram()
        glAttachShader(prog, vs)
        glAttachShader(prog, fs)
        glLinkProgram(prog)
        val status = IntArray(1)
        glGetProgramiv(prog, GL_LINK_STATUS, status, 0)
        glDeleteShader(vs)
        glDeleteShader(fs)
        if (status[0] == 0) {
            val log = glGetProgramInfoLog(prog)
            glDeleteProgram(prog)
            error("GL program link failed: $log")
        }
        return prog
    }

    private fun compileShader(type: Int, src: String): Int {
        val shader = glCreateShader(type)
        glShaderSource(shader, src)
        glCompileShader(shader)
        val status = IntArray(1)
        glGetShaderiv(shader, GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            val log = glGetShaderInfoLog(shader)
            glDeleteShader(shader)
            error("GL shader compile failed: $log")
        }
        return shader
    }

    companion object {
        private const val TAG = "Camera3dBowlRenderer"
        const val ASSET_VF3_BODY = "3d/vf3_body.glb"
        const val ASSET_SURROUND_BOWL = "3d/surround_bowl.glb"
        const val ASSET_ULTRA_CLOSE_RING = "3d/ultra_close_ring.glb"
    }
}
