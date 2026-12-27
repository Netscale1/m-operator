@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package com.moperator.video

import com.moperator.gfx.Bitmap
import com.moperator.platform.Lock
import com.moperator.platform.withLock
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import platform.Foundation.NSError
import platform.Metal.MTLCommandBufferProtocol
import platform.Metal.MTLCommandQueueProtocol
import platform.Metal.MTLCompileOptions
import platform.Metal.MTLCreateSystemDefaultDevice
import platform.Metal.MTLDeviceProtocol
import platform.Metal.MTLLibraryProtocol
import platform.Metal.MTLLoadActionDontCare
import platform.Metal.MTLPixelFormatRGBA8Unorm
import platform.Metal.MTLPrimitiveTypeTriangle
import platform.Metal.MTLRegionMake2D
import platform.Metal.MTLRenderPassDescriptor
import platform.Metal.MTLRenderPipelineDescriptor
import platform.Metal.MTLRenderPipelineStateProtocol
import platform.Metal.MTLSamplerAddressModeClampToEdge
import platform.Metal.MTLSamplerAddressModeRepeat
import platform.Metal.MTLSamplerDescriptor
import platform.Metal.MTLSamplerMinMagFilterLinear
import platform.Metal.MTLSamplerMinMagFilterNearest
import platform.Metal.MTLSamplerStateProtocol
import platform.Metal.MTLStorageModeShared
import platform.Metal.MTLStoreActionStore
import platform.Metal.MTLTextureDescriptor
import platform.Metal.MTLTextureProtocol
import platform.Metal.MTLTextureUsageRenderTarget
import platform.Metal.MTLTextureUsageShaderRead

/** Metal, with the draws of a frame encoded into one command buffer that [read] waits for. */
internal actual class Gpu actual constructor() {
    private class Texture(val mtl: MTLTextureProtocol, override val width: Int, override val height: Int) : GpuTexture()

    private val lock = Lock()
    private var device: MTLDeviceProtocol? = null
    private var queue: MTLCommandQueueProtocol? = null
    private var library: MTLLibraryProtocol? = null
    private var commands: MTLCommandBufferProtocol? = null
    private val pipelines = mutableMapOf<Shader, MTLRenderPipelineStateProtocol>()
    private val samplers = arrayOfNulls<MTLSamplerStateProtocol>(4)
    private var input: Texture? = null
    private val pictures = arrayOfNulls<Bitmap>(PICTURES)
    private var picture = 0
    private var outputBytes = ByteArray(0)
    private var closed = false

    actual fun <T> session(block: () -> T): T = lock.withLock {
        check(!closed)
        if (device == null) initialize()
        block()
    }

    actual fun input(source: Bitmap): GpuTexture {
        val w = source.native.width
        val h = source.native.height
        val t = input?.takeIf { it.width == w && it.height == h } ?: texture(w, h, renderTarget = false).also { input = it }
        val rgba = source.native.readPixels(ImageInfo(w, h, ColorType.RGBA_8888, ColorAlphaType.PREMUL), w * 4, 0, 0)
            ?: throw IllegalStateException("Could not read the video layer")
        upload(t, rgba)
        return t
    }

    actual fun constant(pixels: Pixels): GpuTexture = texture(pixels.width, pixels.height, renderTarget = false).also { t ->
        val bytes = ByteArray(pixels.argb.size * 4)
        pixels.argb.forEachIndexed { i, c ->
            bytes[i * 4] = (c shr 16).toByte(); bytes[i * 4 + 1] = (c shr 8).toByte()
            bytes[i * 4 + 2] = c.toByte(); bytes[i * 4 + 3] = (c ushr 24).toByte()
        }
        upload(t, bytes)
    }

    actual fun target(width: Int, height: Int): GpuTexture = texture(width, height, renderTarget = true)

    actual fun release(texture: GpuTexture) {}

    actual fun draw(shader: Shader, target: GpuTexture, image: GpuTexture, extra: List<GpuTexture>, uniforms: FloatArray) {
        val t = target as Texture
        val u = FloatArray(16)
        u[0] = 1f / image.width; u[1] = 1f / image.height; u[2] = 1f / t.width; u[3] = 1f / t.height
        uniforms.copyInto(u, 4)
        val pass = MTLRenderPassDescriptor()
        pass.colorAttachments.objectAtIndexedSubscript(0u).apply {
            texture = t.mtl
            loadAction = MTLLoadActionDontCare
            storeAction = MTLStoreActionStore
        }
        val buffer = commands ?: queue!!.commandBuffer()!!.also { commands = it }
        val encoder = buffer.renderCommandEncoderWithDescriptor(pass)!!
        encoder.setRenderPipelineState(pipeline(shader))
        (listOf(image) + extra).forEachIndexed { unit, s ->
            encoder.setFragmentTexture((s as Texture).mtl, unit.toULong())
            encoder.setFragmentSamplerState(samplers[(if (s.linear) 1 else 0) + (if (s.repeat) 2 else 0)], unit.toULong())
        }
        u.usePinned { encoder.setFragmentBytes(it.addressOf(0), (u.size * 4).toULong(), 0u) }
        encoder.drawPrimitives(MTLPrimitiveTypeTriangle, 0u, 3u)
        encoder.endEncoding()
    }

    actual fun read(image: GpuTexture): Bitmap {
        commands?.let { it.commit(); it.waitUntilCompleted() }
        commands = null
        val t = image as Texture
        val w = t.width
        val h = t.height
        if (outputBytes.size != w * h * 4) outputBytes = ByteArray(w * h * 4)
        outputBytes.usePinned {
            t.mtl.getBytes(it.addressOf(0), (w * 4).toULong(), MTLRegionMake2D(0u, 0u, w.toULong(), h.toULong()), 0u)
        }
        picture = (picture + 1) % PICTURES
        val bitmap = pictures[picture]?.takeIf { it.native.width == w && it.native.height == h }
            ?: Bitmap(org.jetbrains.skia.Bitmap()).also { pictures[picture] = it }
        bitmap.native.installPixels(ImageInfo(w, h, ColorType.RGBA_8888, ColorAlphaType.PREMUL), outputBytes.copyOf(), w * 4)
        bitmap.native.notifyPixelsChanged()
        return bitmap
    }

    private fun initialize() {
        val dev = MTLCreateSystemDefaultDevice() ?: throw IllegalStateException("No Metal device")
        device = dev
        queue = dev.newCommandQueue()
        for (i in 0 until 4) samplers[i] = dev.newSamplerStateWithDescriptor(MTLSamplerDescriptor().apply {
            val filter = if (i and 1 != 0) MTLSamplerMinMagFilterLinear else MTLSamplerMinMagFilterNearest
            minFilter = filter
            magFilter = filter
            val address = if (i and 2 != 0) MTLSamplerAddressModeRepeat else MTLSamplerAddressModeClampToEdge
            sAddressMode = address
            tAddressMode = address
        })
    }

    private fun texture(w: Int, h: Int, renderTarget: Boolean): Texture {
        val descriptor = MTLTextureDescriptor.texture2DDescriptorWithPixelFormat(MTLPixelFormatRGBA8Unorm, w.toULong(), h.toULong(), false)
        descriptor.usage = MTLTextureUsageShaderRead or (if (renderTarget) MTLTextureUsageRenderTarget else 0u)
        descriptor.storageMode = MTLStorageModeShared
        return Texture(device!!.newTextureWithDescriptor(descriptor)!!, w, h)
    }

    private fun upload(t: Texture, rgba: ByteArray) = rgba.usePinned {
        t.mtl.replaceRegion(MTLRegionMake2D(0u, 0u, t.width.toULong(), t.height.toULong()), 0u, it.addressOf(0), (t.width * 4).toULong())
    }

    private fun pipeline(shader: Shader): MTLRenderPipelineStateProtocol = pipelines.getOrPut(shader) {
        val dev = device!!
        val lib = library ?: memScoped {
            val error = alloc<ObjCObjectVar<NSError?>>()
            // GL evaluates these hashes and polynomials at full precision; fast math would round them differently.
            @Suppress("DEPRECATION")
            val options = MTLCompileOptions().apply { fastMathEnabled = false }
            dev.newLibraryWithSource(Shader.metalLibrary, options, error.ptr)
                ?: throw IllegalStateException("Video shaders: ${error.value?.localizedDescription}")
        }.also { library = it }
        memScoped {
            val error = alloc<ObjCObjectVar<NSError?>>()
            val descriptor = MTLRenderPipelineDescriptor().apply {
                vertexFunction = lib.newFunctionWithName("fullscreen")
                fragmentFunction = lib.newFunctionWithName(shader.function) ?: throw IllegalStateException("Missing shader ${shader.function}")
                colorAttachments.objectAtIndexedSubscript(0u).pixelFormat = MTLPixelFormatRGBA8Unorm
            }
            dev.newRenderPipelineStateWithDescriptor(descriptor, error.ptr)
                ?: throw IllegalStateException("Video shader ${shader.function}: ${error.value?.localizedDescription}")
        }
    }

    actual fun close() = lock.withLock {
        closed = true
        commands = null
        pipelines.clear()
        pictures.forEach { it?.native?.close() }
        pictures.fill(null)
    }
}
