package studio.audio

import android.opengl.GLES30.*
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.UnstableApi

// Split large radii into reductions. Never sample more than four texels
// apart in the first pass, even at the largest blur setting.
internal fun blurReduction(radius: Float): Int = when {
    radius >= 60f -> 32
    radius >= 30f -> 16
    radius >= 15f -> 8
    radius >= 7f -> 4
    radius >= 3f -> 2
    else -> 1
}

@androidx.annotation.OptIn(UnstableApi::class)
internal class PanelBlur(vertex: String, fragment: String, private val wide: Boolean) {
    private val program = GlProgram(vertex, fragment)
    private val pixel = program.getUniformLocation("uPixel")
    private val step = program.getUniformLocation("uStep")
    private val reduce = program.getUniformLocation("uReduce")
    private val textures = IntArray(4)
    private val buffers = IntArray(4)
    private val widths = IntArray(4)
    private val heights = IntArray(4)

    init {
        glGenTextures(textures.size, textures, 0)
        glGenFramebuffers(buffers.size, buffers, 0)
    }

    private fun pass(index: Int, source: Int, w: Int, h: Int, dx: Float, dy: Float, down: Boolean): Int {
        glBindFramebuffer(GL_FRAMEBUFFER, buffers[index])
        if (w != widths[index] || h != heights[index]) {
            glBindTexture(GL_TEXTURE_2D, textures[index])
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
            glTexImage2D(GL_TEXTURE_2D, 0, if (wide) GL_RGB10_A2 else GL_RGBA8, w, h, 0,
                GL_RGBA, if (wide) GL_UNSIGNED_INT_2_10_10_10_REV else GL_UNSIGNED_BYTE, null)
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, textures[index], 0)
            check(glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE)
            widths[index] = w
            heights[index] = h
        }
        glViewport(0, 0, w, h)
        glBindTexture(GL_TEXTURE_2D, source)
        glUniform2f(pixel, 1f / w, 1f / h)
        glUniform2f(step, dx, dy)
        glUniform1i(reduce, if (down) 1 else 0)
        glDrawArrays(GL_TRIANGLES, 0, 3)
        return textures[index]
    }

    fun filter(scene: Int, width: Int, height: Int, radius: Float): Int {
        program.use()
        glActiveTexture(GL_TEXTURE0)
        var source = scene
        var divisor = 1
        var level = 0
        var w = width
        var h = height
        val target = blurReduction(radius)
        while (divisor < target) {
            divisor = minOf(target, divisor * 4)
            w = maxOf(1, width / divisor)
            h = maxOf(1, height / divisor)
            source = pass(level++, source, w, h, .25f / w, .25f / h, true)
        }
        // The small filtered scene can be sampled once per colour channel,
        // independently of how many panels overlap a screen pixel.
        return pass(level, source, w, h, .61f * radius / width, .61f * radius / height, false)
    }

    fun close() {
        glDeleteFramebuffers(buffers.size, buffers, 0)
        glDeleteTextures(textures.size, textures, 0)
        program.delete()
    }
}
