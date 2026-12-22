package com.dan.timelapse.images

import android.graphics.Bitmap
import com.dan.timelapse.filters.FramesConsumer
import org.opencv.android.Utils
import org.opencv.core.Mat
import java.io.IOException
import java.io.OutputStream

class ImageWriter(private val openOutput: () -> OutputStream?, private val jpegQuality: Int)
    : FramesConsumer {

    private var lastFrame = Mat()
    private var _success = false

    val success: Boolean
        get() = _success

    override fun start() {
    }

    override fun stop(canceled: Boolean) {
        try {
            if (!canceled && !lastFrame.empty()) {
                val bitmap = Bitmap.createBitmap(
                    lastFrame.width(),
                    lastFrame.height(),
                    Bitmap.Config.ARGB_8888
                )

                Utils.matToBitmap(lastFrame, bitmap)
                val output = openOutput() ?: throw IOException("Could not open photo output")
                output.use { outputStream ->
                    _success = bitmap.compress(Bitmap.CompressFormat.JPEG, jpegQuality, outputStream)
                }
            }
        } finally {
            lastFrame.release()
        }
    }

    override fun consume(index: Int, frame: Mat) {
        lastFrame.create(frame.size(), frame.type())
        frame.copyTo(lastFrame)
    }
}