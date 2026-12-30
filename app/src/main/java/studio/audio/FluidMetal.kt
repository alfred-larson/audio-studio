package studio.audio

import android.opengl.GLES30.*
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.UnstableApi

@androidx.annotation.OptIn(UnstableApi::class)
internal class FluidMetal(vertex: String, fragment: String, width: Int, height: Int, private val turbulent: Boolean) {
    // shortcut: a 2D velocity field rendered as a height surface, upgrade to a
    // free-surface solver if the scene needs splashes that detach in 3D.
    private val w = if (width >= height) 240 else (240 * width / height).coerceAtLeast(80)
    private val h = if (height >= width) 240 else (240 * height / width).coerceAtLeast(80)
    private val textures = IntArray(7)
    private val targets = IntArray(textures.size)
    private val gl = GlProgram(vertex, fragment)
    private val field = gl.getUniformLocation("uField")
    private val aux = gl.getUniformLocation("uAux")
    private val pass = gl.getUniformLocation("uPass")
    private val clock = gl.getUniformLocation("uTime")
    private val step = gl.getUniformLocation("uDt")
    private val drive = gl.getUniformLocation("uDrive")
    private val energy = gl.getUniformLocation("uEnergy")
    private var velocity = 0
    private var pressure = 2
    private var material = 4
    private var time = 0f
    private var pending = 0f
    private var kick = 0f
    val fraction get() = pending * 60f

    init {
        try {
            glGenTextures(textures.size, textures, 0)
            glGenFramebuffers(targets.size, targets, 0)
            glActiveTexture(GL_TEXTURE0)
            for (i in targets.indices) {
                glBindTexture(GL_TEXTURE_2D, textures[i])
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
                glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA16F, w, h, 0, GL_RGBA, GL_HALF_FLOAT, null)
                glBindFramebuffer(GL_FRAMEBUFFER, targets[i])
                glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, textures[i], 0)
                check(glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE) { "Half-float fluid target unavailable" }
                glClearColor(0f, 0f, 0f, 0f)
                glClear(GL_COLOR_BUFFER_BIT)
            }
            glViewport(0, 0, w, h)
            gl.use()
            glUniform2f(gl.getUniformLocation("uTexel"), 1f / w, 1f / h)
            glUniform1i(field, 0)
            glUniform1i(aux, 1)
            draw(7, material, 0)
            if (!turbulent) {
                // Seed both normal maps before the first display interval.
                draw(6, material xor 1, material, velocity)
                draw(6, material, material xor 1, velocity)
            }
        } catch (error: Exception) {
            close()
            throw error
        } finally {
            glBindFramebuffer(GL_FRAMEBUFFER, 0)
            glActiveTexture(GL_TEXTURE0)
        }
    }

    private fun draw(mode: Int, target: Int, input: Int, extra: Int = input) {
        glBindFramebuffer(GL_FRAMEBUFFER, targets[target])
        glActiveTexture(GL_TEXTURE0)
        glBindTexture(GL_TEXTURE_2D, textures[input])
        glActiveTexture(GL_TEXTURE1)
        glBindTexture(GL_TEXTURE_2D, textures[extra])
        glUniform1i(pass, mode)
        glDrawArrays(GL_TRIANGLES, 0, 3)
    }

    fun advance(delta: Float, speed: Float, audio: FloatArray) {
        val dt = 1f / 60f
        pending = minOf(pending + delta * speed, 3f * dt)
        kick = maxOf(kick, audio[6].coerceIn(0f, 1.4f))
        if (pending < dt) return
        gl.use()
        glViewport(0, 0, w, h)
        glUniform1f(step, dt)
        glUniform2f(energy, audio[3], audio[5])
        while (pending >= dt) {
            pending -= dt
            time += dt
            glUniform1f(clock, time)
            glUniform4f(drive, audio[0].coerceIn(0f, 1.4f), kick, audio[4].coerceIn(-1f, 1f),
                if (turbulent) audio[2] else audio[1])
            kick *= .89f
            draw(0, velocity xor 1, velocity)
            velocity = velocity xor 1
            draw(1, 6, velocity)
            draw(2, velocity xor 1, 6, velocity)
            velocity = velocity xor 1
            draw(3, 6, velocity)
            repeat(if (turbulent) 10 else 6) {
                draw(4, pressure xor 1, pressure, 6)
                pressure = pressure xor 1
            }
            draw(5, velocity xor 1, pressure, velocity)
            velocity = velocity xor 1
            draw(6, material xor 1, material, velocity)
            material = material xor 1
        }
        glBindFramebuffer(GL_FRAMEBUFFER, 0)
        glActiveTexture(GL_TEXTURE0)
    }

    fun bind() {
        glActiveTexture(GL_TEXTURE2)
        glBindTexture(GL_TEXTURE_2D, textures[material])
        glActiveTexture(GL_TEXTURE3)
        glBindTexture(GL_TEXTURE_2D, textures[material xor 1])
        glActiveTexture(GL_TEXTURE0)
    }

    fun close() {
        glDeleteFramebuffers(targets.size, targets, 0)
        glDeleteTextures(textures.size, textures, 0)
        runCatching { gl.delete() }
    }
}
