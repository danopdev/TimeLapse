package com.dan.timelapse

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dan.timelapse.images.ImageWriter
import com.dan.timelapse.video.VideoTools
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Scalar
import java.io.File
import java.io.IOException

@RunWith(AndroidJUnit4::class)
class ExportFailureTest {
    companion object {
        @BeforeClass
        @JvmStatic
        fun loadOpenCv() {
            System.loadLibrary("opencv_java4")
        }
    }

    @Test
    fun photoOutputFailureIsPropagated() {
        val frame = Mat(2, 2, CvType.CV_8UC3, Scalar(10.0, 20.0, 30.0))
        try {
            val writer = ImageWriter({ null }, 95)
            writer.start()
            writer.consume(0, frame)
            try {
                writer.stop(false)
                fail("Expected photo output failure")
            } catch (e: IOException) {
                assertFalse(writer.success)
            }
            assertFalse(writer.success)
        } finally {
            frame.release()
        }
    }

    @Test
    fun canceledPhotoDoesNotOpenOutput() {
        val frame = Mat(2, 2, CvType.CV_8UC3, Scalar(10.0, 20.0, 30.0))
        try {
            var opened = false
            val writer = ImageWriter({ opened = true; null }, 95)
            writer.start()
            writer.consume(0, frame)
            writer.stop(true)
            assertFalse(opened)
            assertFalse(writer.success)
        } finally {
            frame.release()
        }
    }

    @Test
    fun failedFpsChangePreservesOriginalVideo() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val source = File.createTempFile("fps-test-", ".mp4", context.cacheDir)
        val original = byteArrayOf(1, 2, 3, 4)
        try {
            source.writeBytes(original)
            var failed = false
            try {
                VideoTools.changeFps(source.absolutePath, 30)
            } catch (e: Exception) {
                failed = true
            }
            assertTrue("Expected FPS change to fail", failed)
            assertArrayEquals(original, source.readBytes())
        } finally {
            source.delete()
        }
    }
}
