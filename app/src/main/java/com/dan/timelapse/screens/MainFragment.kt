package com.dan.timelapse.screens

import android.content.Intent
import android.media.AudioManager
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.*
import android.widget.AdapterView
import android.widget.SeekBar
import androidx.activity.result.PickVisualMediaRequest
import androidx.core.view.MenuProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.activity.result.contract.ActivityResultContracts
import com.dan.timelapse.*
import com.dan.timelapse.databinding.MainFragmentBinding
import com.dan.timelapse.filters.*
import com.dan.timelapse.framesinput.FramesInput
import com.dan.timelapse.framesinput.ImagesFramesInput
import com.dan.timelapse.framesinput.VideoFramesInput
import com.dan.timelapse.images.ImageWriter
import com.dan.timelapse.utils.MediaStoreOutput
import com.dan.timelapse.utils.OutputParams
import com.dan.timelapse.utils.Settings
import com.dan.timelapse.utils.UriFile
import com.dan.timelapse.video.VideoTools
import com.dan.timelapse.video.VideoWriter
import kotlinx.coroutines.*
import org.opencv.android.Utils
import org.opencv.core.Mat
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.lang.Integer.min


class MainFragment(activity: MainActivity) : AppFragment(activity) {
    companion object {
        private const val TAG = "MainFragment"
        private const val TITLE_GENERATE = "Generate"
        private const val TITLE_SAVE = "Save"
        private const val TITLE_SAVE_PHOTO = "Save Photo"

        private const val ORIENTATION_LANDSCAPE = 1
        private const val ORIENTATION_PORTRAIT = 2

        enum class Effect {
            NONE,
            AVERAGE,
            ENDLESS_AVERAGE,
            AVERAGE_WEIGHTED_FOR_LAST,
            ENDLESS_AVERAGE_WEIGHTED_FOR_LAST,
            AVERAGE_WEIGHTED_FOR_LIGHT,
            ENDLESS_AVERAGE_WEIGHTED_FOR_LIGHT,
            LIGHTEST_PIXELS,
            ENDLESS_LIGHTEST_PIXELS,
            ADD,
            ENDLESS_ADD,
            HDR,
            TRANSITION,
            DARKEST_PIXELS,
            ENDLESS_DARKEST_PIXELS
        }

        private val effectsWithoutSize = setOf(
            Effect.NONE,
            Effect.ENDLESS_AVERAGE,
            Effect.ENDLESS_AVERAGE_WEIGHTED_FOR_LAST,
            Effect.ENDLESS_AVERAGE_WEIGHTED_FOR_LIGHT,
            Effect.ENDLESS_LIGHTEST_PIXELS,
            Effect.ENDLESS_ADD,
            Effect.ENDLESS_DARKEST_PIXELS,
        )

        fun show(activity: MainActivity) {
            activity.pushView("TimeLapse", MainFragment(activity))
        }
    }

    private lateinit var binding: MainFragmentBinding
    private var menuSave: MenuItem? = null
    private var menuSaveLastFrameAsPhoto: MenuItem? = null
    private var framesInput: FramesInput? = null
    private var firstFrame = Mat()
    private val firstFrameMask = Mat()
    private val alignCache = AlignCache()
    private val alignCacheForPhoto = AlignCache()
    private var outputParams: OutputParams? = null
    private var alignMaskId = 0

    private val seekBarChangeListener = object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
            updateView()
        }

        override fun onStartTrackingTouch(seekBar: SeekBar?) {
        }

        override fun onStopTrackingTouch(seekBar: SeekBar?) {
        }

    }

    private val spinnerOnItemSelectedListener = object : AdapterView.OnItemSelectedListener {
        override fun onItemSelected(parent: AdapterView<*>, view: View, position: Int, id: Long) {
            updateView()
        }

        override fun onNothingSelected(parent: AdapterView<*>) {
        }
    }

    private val tmpFolder: File
        get() = requireContext().cacheDir
    private val tmpOutputVideo: File
        get() = File(tmpFolder, "tmp_video.mp4")

    private val currentEffect: Effect
        get() = Effect.values().first { it.ordinal == binding.spinnerEffect.selectedItemPosition }

    private fun videoPlayOriginal() {
        videoStop()
        val videoUri = framesInput?.videoUri ?: return
        binding.video.setVideoURI(videoUri)
        binding.video.start()
    }

    private fun getCurrentOutputParams(framesInput: FramesInput, fullSize: Boolean): OutputParams {
        val outputParams = OutputParams()

        outputParams.set(OutputParams.KEY_H265, if(settings.h265) 1 else 0)
        outputParams.set(OutputParams.KEY_CROP, if(settings.crop) 1 else 0)

        outputParams.set(OutputParams.KEY_SPEED, binding.seekBarSpeed.progress + 1)
        outputParams.set(OutputParams.KEY_ALIGN, if (binding.switchAlign.isChecked) alignMaskId else -1)

        val effect = currentEffect
        outputParams.set(OutputParams.KEY_EFFECT, effect.ordinal)
        outputParams.set(OutputParams.KEY_EFFECT_SIZE, if (effectsWithoutSize.contains(effect)) 0 else binding.seekBarEffect.progress + 2)

        outputParams.set(OutputParams.KEY_DURATION, binding.seekBarDuration.progress)

        val fps = Settings.FPS_VALUES[binding.seekBarFPS.progress]
        outputParams.set(OutputParams.KEY_FPS, fps)

        val orientation = when(binding.spinnerOrientation.selectedItemPosition) {
            ORIENTATION_LANDSCAPE -> ORIENTATION_LANDSCAPE
            ORIENTATION_PORTRAIT -> ORIENTATION_PORTRAIT
            else -> {
                if (framesInput.width >= framesInput.height)
                    ORIENTATION_LANDSCAPE
                else
                    ORIENTATION_PORTRAIT
            }
        }

        var width: Int
        var height: Int

        if (fullSize) {
            width = framesInput.width
            height = framesInput.height
        } else if(settings.encode4K) {
            width = 1920 * 2
            height = 1080 * 2
        } else {
            width = 1920
            height = 1080
        }

        if ((orientation == ORIENTATION_LANDSCAPE && width < height) ||(orientation == ORIENTATION_PORTRAIT && width > height)) {
            val tmp = width
            width = height
            height = tmp
        }

        outputParams.set(OutputParams.KEY_WIDTH, width)
        outputParams.set(OutputParams.KEY_HEIGHT, height)

        return outputParams
    }

    private fun stabChangeFpsAsync(outputParams: OutputParams) {
        VideoTools.changeFps(tmpOutputVideo.absolutePath, outputParams.get(OutputParams.KEY_FPS))
        this.outputParams = outputParams
    }

    private fun changeFps(outputParams: OutputParams) {
        runAsync(TITLE_GENERATE, -1, true, R.string.generate_video_failed) {
            stabChangeFpsAsync(outputParams)
        }
    }

    private fun videoPlayGenerated(generateIfNeeded: Boolean) {
        val framesInput = this.framesInput ?: return

        videoStop()

        val outputParams = getCurrentOutputParams(framesInput, false)
        val changes = outputParams.compareWith(this.outputParams)

        if (!tmpOutputVideo.exists() || OutputParams.COMPARE_NOT_CHANGED != changes) {
            if (generateIfNeeded) {
                if (tmpOutputVideo.exists() && OutputParams.COMPARE_CHANGED_ONLY_FPS == changes) {
                    changeFps(outputParams)
                } else {
                    handleGenerate(outputParams)
                }
            }

            return
        }

        binding.video.setVideoURI(Uri.fromFile(tmpOutputVideo))
        binding.video.start()
    }

    private fun videoStop() {
        binding.video.pause()
        binding.video.setVideoURI(null)
    }

    private fun cleanUp() {
        try {
            if (tmpOutputVideo.exists()) tmpOutputVideo.delete()
        } catch (e: Exception) {
            e.printStackTrace()
        }

        framesInput = null
        updateView()
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        binding = MainFragmentBinding.inflate(inflater)

        binding.video.setAudioFocusRequest(AudioManager.AUDIOFOCUS_NONE)
        binding.video.setOnPreparedListener { newMediaPlayer ->
            newMediaPlayer.setVolume(0.0f, 0.0f)
        }

        binding.seekBarFPS.setOnSeekBarChangeListener(seekBarChangeListener)
        binding.seekBarSpeed.setOnSeekBarChangeListener(seekBarChangeListener)
        binding.seekBarEffect.setOnSeekBarChangeListener(seekBarChangeListener)
        binding.seekBarDuration.setOnSeekBarChangeListener(seekBarChangeListener)
        binding.buttonPlayOriginal.setOnClickListener { videoPlayOriginal() }
        binding.buttonPlayGenerated.setOnClickListener { videoPlayGenerated(true) }
        binding.buttonStop.setOnClickListener { videoStop() }

        binding.switchAlign.setOnCheckedChangeListener { _, _ -> updateView()  }
        binding.buttonAlignMask.setOnClickListener {
            MaskEditFragment.show(activity, firstFrame, firstFrameMask) {
                alignMaskId++
                alignCache.reset()
                alignCacheForPhoto.reset()
            }
        }

        binding.spinnerEffect.onItemSelectedListener = spinnerOnItemSelectedListener

        cleanUp()

        openIntent(activity.intent)

        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        requireActivity().addMenuProvider(object : MenuProvider {
            override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
                if (isHidden) return

                menuInflater.inflate(R.menu.app_menu, menu)
                menuSave = menu.findItem(R.id.menuSave)
                menuSaveLastFrameAsPhoto = menu.findItem(R.id.menuSaveLastFrameAsPhoto)
                updateView()
            }

            override fun onMenuItemSelected(menuItem: MenuItem): Boolean {
                if (isHidden) return false
                return handleMenuItemSelected(menuItem)
            }
        }, viewLifecycleOwner, Lifecycle.State.RESUMED)
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (hidden) {
            menuSave = null
            menuSaveLastFrameAsPhoto = null
        }
        if (view != null) requireActivity().invalidateOptionsMenu()
    }

    override fun onDestroyView() {
        menuSave = null
        menuSaveLastFrameAsPhoto = null
        super.onDestroyView()
    }

    private fun handleMenuItemSelected(item: MenuItem): Boolean {
        when(item.itemId) {
            R.id.menuOpenVideo -> {
                handleOpenVideo()
                return true
            }

            R.id.menuOpenPhotos -> {
                handleOpenFiles()
                return true
            }

            R.id.menuOpenFolder -> {
                handleOpenFolder()
                return true
            }

            R.id.menuSave -> {
                handleSave()
                return true
            }

            R.id.menuSaveLastFrameAsPhoto -> {
                handleSaveLastFrameAsPhoto()
                return true
            }

            R.id.menuSettings -> {
                SettingsFragment.show(activity)
                return true
            }
        }

        return false
    }

    private fun openIntent(intent: Intent?) {
        if (null == intent) return

        val context = requireContext()
        val uri = intent.data

        if (null != uri) {
            val uriFile = UriFile.fromSingleUri(context, uri)
            if (null != uriFile) {
                if (uriFile.isVideo) {
                    openVideoFile(uriFile)
                } else if (uriFile.isDirectory) {
                    openImageFolder(uriFile)
                }
                return
            }

            val uriFolder = UriFile.fromTreeUri(context, uri)
            if (null != uriFolder) {
                if (uriFolder.isDirectory) {
                    openImageFolder(uriFolder)
                }
            }

            return
        }

        intent.clipData?.let { clipData ->
            if (clipData.itemCount > 0) {
                val uriList = mutableListOf<Uri>()
                for (i in 0 until clipData.itemCount) {
                    uriList.add(clipData.getItemAt(i).uri)
                }

                if (clipData.description.hasMimeType("video/*")) {
                    val uriFile = UriFile.fromSingleUri(context, uriList[0])
                    if (null != uriFile) openVideoFile(uriFile)
                } else if (clipData.description.hasMimeType("image/*")) {
                    openImagesFiles(uriList)
                }
            }
        }
    }

    private val pickVideo = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (null != uri) {
            val uriFile = UriFile.fromSingleUri(requireContext(), uri)
            if (null != uriFile) openVideoFile(uriFile)
        }
    }

    private val pickImages = registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
        if (uris.isNotEmpty()) openImagesFiles(uris)
    }

    private val pickFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (null != uri) {
            val uriFolder = UriFile.fromTreeUri(requireContext(), uri)
            if (null != uriFolder && uriFolder.isDirectory) openImageFolder(uriFolder)
        }
    }

    private fun handleOpenVideo() {
        pickVideo.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
    }

    private fun handleOpenFiles() {
        pickImages.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }

    private fun handleOpenFolder() {
        pickFolder.launch(null)
    }

    private fun openVideoFile(uriFile: UriFile) {
        cleanUp()
        try {
            setFramesInput( VideoFramesInput(uriFile) )
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun openImagesFiles(uris: List<Uri>) {
        cleanUp()
        try {
            setFramesInput( ImagesFramesInput.fromFiles(requireContext(), uris) )
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun openImageFolder(folderUri: UriFile) {
        cleanUp()
        try {
            setFramesInput( ImagesFramesInput.fromFolder(folderUri) )
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun setFramesInput(framesInput: FramesInput) {
        outputParams = null
        alignCache.resetAll()
        alignCacheForPhoto.resetAll()
        this.framesInput = framesInput
        binding.seekBarFPS.progress = Settings.getClosestFpsIndex(framesInput.fps)
        firstFrame.release()
        firstFrame = framesInput.firstFrame()
        firstFrameMask.release()
        updateView()
    }

    private fun handleGenerate(outputParams: OutputParams) {
        val framesInput = this.framesInput ?: return
        runAsync(TITLE_GENERATE, 0, true, R.string.generate_video_failed) {
            generateVideoAsync(outputParams, framesInput)
        }
    }

    private fun handleSave() {
        val framesInput = this.framesInput ?: return
        videoStop()
        runAsync(TITLE_SAVE, -1, false, R.string.save_video_failed) {
            saveAsync(framesInput)
        }
    }

    private fun handleSaveLastFrameAsPhoto() {
        val framesInput = this.framesInput ?: return
        val outputParams = getCurrentOutputParams(framesInput, true)
        val previousOutputParams = this.outputParams
        val jpegQuality = settings.jpegQuality
        videoStop()
        runAsync(TITLE_SAVE_PHOTO, -1, false, R.string.save_photo_failed) {
            generatePhotoAsync(outputParams, previousOutputParams, framesInput, jpegQuality)
        }
    }

    private fun saveAsync(framesInput: FramesInput) {
        val output = MediaStoreOutput.create(requireContext(), true, framesInput.name)
            ?: throw IOException("Could not create video output")
        var published = false

        try {
            val outputStream = output.openStream() ?: throw FileNotFoundException()
            outputStream.use { stream ->
                tmpOutputVideo.inputStream().use { inputStream ->
                    inputStream.copyTo(stream)
                }
            }
            output.publish()
            published = true
        } finally {
            if (!published) output.discard()
        }

        showToast("Saved: ${output.displayName()}")
    }

    private fun generateAsync(
            outputParams: OutputParams,
            framesInput: FramesInput,
            finalConsumer: FramesConsumer,
            alignCache: AlignCache): Boolean {

        val videoWidth = outputParams.get(OutputParams.KEY_WIDTH)
        val videoHeight = outputParams.get(OutputParams.KEY_HEIGHT)
        var frameConsumer: FramesConsumer = finalConsumer

        val effectSize = outputParams.get(OutputParams.KEY_EFFECT_SIZE)
        when (Effect.entries[outputParams.get(OutputParams.KEY_EFFECT)]) {
            Effect.NONE -> {}
            Effect.AVERAGE -> frameConsumer = AverageFramesFilter(effectSize, frameConsumer)
            Effect.ENDLESS_AVERAGE -> frameConsumer = EndlessAverageFramesFilter(frameConsumer)
            Effect.AVERAGE_WEIGHTED_FOR_LAST -> frameConsumer = AverageWeightedForLastFramesFilter(effectSize, frameConsumer)
            Effect.ENDLESS_AVERAGE_WEIGHTED_FOR_LAST -> frameConsumer = EndlessAverageWeightedForLastFramesFilter(frameConsumer)
            Effect.AVERAGE_WEIGHTED_FOR_LIGHT -> frameConsumer = AverageWeightedForLightFramesFilter(effectSize, frameConsumer)
            Effect.ENDLESS_AVERAGE_WEIGHTED_FOR_LIGHT -> frameConsumer = EndlessAverageWeightedForLightFramesFilter(frameConsumer)
            Effect.LIGHTEST_PIXELS -> frameConsumer = LightestPixelsFramesFilter(effectSize, frameConsumer)
            Effect.ENDLESS_LIGHTEST_PIXELS -> frameConsumer = EndlessLightestPixelsFramesFilter(frameConsumer)
            Effect.ADD -> frameConsumer = AddFramesFilter(effectSize, frameConsumer)
            Effect.ENDLESS_ADD -> frameConsumer = EndlessAddFramesFilter(frameConsumer)
            Effect.HDR -> frameConsumer = HDRFramesFilter(effectSize, frameConsumer)
            Effect.TRANSITION -> frameConsumer = TransitionFramesFilter(effectSize, frameConsumer)
            Effect.DARKEST_PIXELS -> frameConsumer = DarkestPixelsFramesFilter(effectSize, frameConsumer)
            Effect.ENDLESS_DARKEST_PIXELS -> frameConsumer = EndlessDarkestPixelsFramesFilter(frameConsumer)
        }

        if (outputParams.get(OutputParams.KEY_ALIGN) >= 0) {
            alignCache.resetIfSizeChanged(videoWidth, videoHeight)
            frameConsumer = AlignFramesFilter(firstFrameMask, alignCache, frameConsumer)
        }

        frameConsumer = ScaleFramesFilter(outputParams.get(OutputParams.KEY_CROP) != 0, videoWidth, videoHeight, frameConsumer)

        val speed = outputParams.get(OutputParams.KEY_SPEED)
        if (speed > 1) {
            frameConsumer = SampleFramesFilter(speed, frameConsumer)
        }

        val maxFrames = outputParams.get(OutputParams.KEY_DURATION) * framesInput.fps

        BusyDialog.showCancel()
        frameConsumer.start()
        var completed = false
        try {
            framesInput.forEachFrame { index, size_, frame ->
                val size = if (0 == maxFrames) size_ else min(size_, maxFrames)
                BusyDialog.show(TITLE_GENERATE, index, size)

                if (BusyDialog.isCanceled()) {
                    false
                } else if (maxFrames > 0 && index >= maxFrames) {
                    false
                } else {
                    frameConsumer.consume(index, frame)
                    true
                }
            }
            completed = !BusyDialog.isCanceled()
        } finally {
            frameConsumer.stop(!completed)
        }

        return completed
    }

    private fun generateVideoAsync(outputParams: OutputParams, framesInput: FramesInput) {
        this.outputParams = null
        val outputFile = tmpOutputVideo
        if (outputFile.exists() && !outputFile.delete()) {
            throw IOException("Could not remove previous temporary video")
        }
        var success = false

        try {
            val finalFrameConsumer = VideoWriter(
                outputFile.absolutePath,
                outputParams.get(OutputParams.KEY_FPS),
                outputParams.get(OutputParams.KEY_H265) != 0 )

            val completed = generateAsync(
                outputParams,
                framesInput,
                finalFrameConsumer,
                alignCache
            )

            if (completed) {
                if (!outputFile.isFile || outputFile.length() == 0L) {
                    throw IOException("Video generation produced no output")
                }
                this.outputParams = outputParams
                success = true
            }
        } finally {
            if (!success && outputFile.exists() && !outputFile.delete()) {
                Log.w(TAG, "Could not delete incomplete video: $outputFile")
            }
        }
    }

    private fun generatePhotoAsync(
        outputParams: OutputParams,
        previousOutputParams: OutputParams?,
        framesInput: FramesInput,
        jpegQuality: Int
    ) {
        val output = MediaStoreOutput.create(requireContext(), false, framesInput.name)
            ?: throw IOException("Could not create photo output")
        var published = false

        try {
            val finalFrameConsumer = ImageWriter({ output.openStream() }, jpegQuality)

            val changes = outputParams.compareWith(previousOutputParams)
            val completed = if (tmpOutputVideo.exists() && (OutputParams.COMPARE_NOT_CHANGED == changes || OutputParams.COMPARE_CHANGED_ONLY_FPS == changes)) {
                val mediaMetadataRetriever = MediaMetadataRetriever()
                try {
                    mediaMetadataRetriever.setDataSource(tmpOutputVideo.absolutePath)
                    val strFrameCount = mediaMetadataRetriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT) ?: throw FileNotFoundException()
                    val frameCount = strFrameCount.toIntOrNull() ?: throw FileNotFoundException()
                    val bitmap = mediaMetadataRetriever.getFrameAtIndex(frameCount-1) ?: throw FileNotFoundException()
                    val frame = Mat()
                    try {
                        Utils.bitmapToMat(bitmap, frame)
                        finalFrameConsumer.start()
                        var consumed = false
                        try {
                            finalFrameConsumer.consume(0, frame)
                            consumed = true
                        } finally {
                            finalFrameConsumer.stop(!consumed)
                        }
                    } finally {
                        frame.release()
                    }
                } finally {
                    mediaMetadataRetriever.release()
                }
                true
            } else {
                generateAsync(
                    outputParams,
                    framesInput,
                    finalFrameConsumer,
                    alignCacheForPhoto
                )
            }

            if (!completed) return
            if (!finalFrameConsumer.success) throw IOException("Photo generation produced no output")
            output.publish()
            published = true
        } finally {
            if (!published) output.discard()
        }

        showToast("Saved: ${output.displayName()}")
    }

    private fun runAsync(initialMessage: String, progress: Int, playOnFinish: Boolean, errorMessage: Int, asyncTask: () -> Unit) {
        videoStop()

        val appContext = activity.applicationContext
        ProcessingService.start(appContext, initialMessage)

        lifecycleScope.launch(Dispatchers.Default) {
            var success = false
            try {
                BusyDialog.show(initialMessage, progress, framesInput?.size ?: -1)
                asyncTask()
                success = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed to $initialMessage", e)
                showToast(appContext.getString(errorMessage))
            } finally {
                ProcessingService.stop(appContext)
                runOnUiThread {
                    updateView()
                    BusyDialog.dismiss()
                    if (success && playOnFinish) videoPlayGenerated(false)
                }
            }
        }
    }

    private fun updateView() {
        val framesInput = this.framesInput
        val enabled = null != framesInput
        binding.seekBarSpeed.isEnabled = enabled
        binding.spinnerEffect.isEnabled = enabled
        binding.seekBarEffect.isEnabled = enabled && !effectsWithoutSize.contains(currentEffect)
        binding.seekBarFPS.isEnabled = enabled
        binding.seekBarDuration.isEnabled = enabled
        binding.switchAlign.isEnabled = enabled
        binding.buttonAlignMask.isEnabled = enabled && binding.switchAlign.isChecked && !firstFrame.empty()

        if (null == framesInput) {
            binding.textInfo.text = ""
        } else if (binding.textInfo.text.isEmpty()) {
            binding.textInfo.text = "${framesInput.width} x ${framesInput.height}, ${framesInput.fps} FPS, ${framesInput.name}"
        }

        val hasInputVideo = enabled && null != framesInput?.videoUri
        val hasGeneratedVideo = enabled && tmpOutputVideo.exists()

        menuSave?.isEnabled = hasGeneratedVideo
        menuSaveLastFrameAsPhoto?.isEnabled = enabled

        binding.buttonPlayOriginal.isEnabled = hasInputVideo
        binding.buttonPlayGenerated.isEnabled = enabled
        binding.buttonStop.isEnabled = enabled
        binding.video.setVideoURI(null)

        binding.textSpeed.text = "${binding.seekBarSpeed.progress + 1}x"
        binding.textEffect.text = "${binding.seekBarEffect.progress + 2}x"
        binding.textFPS.text = Settings.FPS_VALUES[binding.seekBarFPS.progress].toString()
        binding.textDuration.text = if (0 == binding.seekBarDuration.progress) "all" else "${binding.seekBarDuration.progress} s"
    }
}
