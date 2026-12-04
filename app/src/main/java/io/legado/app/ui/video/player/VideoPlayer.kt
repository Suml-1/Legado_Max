package io.legado.app.ui.video.player

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Color
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.Surface
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import com.shuyu.gsyvideoplayer.listener.LockClickListener
import com.shuyu.gsyvideoplayer.utils.CommonUtil
import com.shuyu.gsyvideoplayer.video.StandardGSYVideoPlayer
import com.shuyu.gsyvideoplayer.video.base.GSYVideoPlayer
import io.legado.app.R
import io.legado.app.lib.theme.accentColor
import io.legado.app.model.VideoPlay
import io.legado.app.ui.video.config.SettingsDialog
import io.legado.app.utils.showDialogFragment
import master.flame.danmaku.controller.DrawHandler
import master.flame.danmaku.danmaku.loader.IllegalDataException
import master.flame.danmaku.danmaku.loader.android.DanmakuLoaderFactory
import master.flame.danmaku.danmaku.model.BaseDanmaku
import master.flame.danmaku.danmaku.model.DanmakuTimer
import master.flame.danmaku.danmaku.model.IDisplayer
import master.flame.danmaku.danmaku.model.android.DanmakuContext
import master.flame.danmaku.danmaku.model.android.SpannedCacheStuffer
import master.flame.danmaku.danmaku.parser.BaseDanmakuParser
import master.flame.danmaku.ui.widget.DanmakuView
import java.io.File
import java.io.FileInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

class VideoPlayer : StandardGSYVideoPlayer {
    constructor(context: Context?, fullFlag: Boolean?) : super(context, fullFlag) // 必须的,全屏时依靠这个构建知道获取全屏布局
    constructor(context: Context?) : super(context)
    constructor(context: Context?, attrs: AttributeSet?) : super(context, attrs)

    companion object {
        /** 画面比例：跟随视频原始比例 */
        const val ASPECT_AUTO = 0

        /** 画面比例：强制 16:9 */
        const val ASPECT_16_9 = 1

        /** 画面比例：强制 4:3 */
        const val ASPECT_4_3 = 2

        /** 画面比例：铺满容器（裁剪超出的部分） */
        const val ASPECT_FILL = 3

        private const val MIN_VIDEO_SCALE = 0.5f
        private const val MAX_VIDEO_SCALE = 3f

        /** 双击画面中间多大范围算"中央"，其余区域保持快退/快进 */
        private const val DOUBLE_TAP_CENTER_RATIO = 1f / 3f
    }

    private var episodeList: TextView? = null
    private var playbackSpeed: TextView? = null
    private var playSpeed: Float = 1.0f
    private var btnNext: ImageView? = null
    private var btnPrev: ImageView? = null
    private var btnSettings: ImageView? = null
    private var tipView: TextView? = null
    private var isChanging = false
    private var isLongPressSpeed = false

    // 快捷设置面板
    private var settingsPanel: View? = null
    private var rowDanmaku: View? = null
    private var switchDanmaku: SwitchCompat? = null
    private var seekVideoScale: SeekBar? = null
    private var tvVideoScale: TextView? = null
    private var ratioViews: List<Pair<Int, TextView>> = emptyList()
    private var btnResetScreen: View? = null

    // 全屏状态栏（时间/电量）
    private var tvClock: TextView? = null
    private var batteryView: VideoBatteryView? = null
    private val statusHandler by lazy { Handler(Looper.getMainLooper()) }
    private val clockFormat by lazy { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    private val statusRunnable = object : Runnable {
        override fun run() {
            updateStatusInfo()
            statusHandler.postDelayed(this, 15_000L)
        }
    }

    // 双指捏合缩放
    private var isPinching = false
    private var transformListenerAttached = false
    private val scaleGestureDetector by lazy {
        ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                setVideoScale(VideoPlay.videoScale * detector.scaleFactor, fromPinch = true)
                return true
            }
        })
    }

    private var mParser: BaseDanmakuParser? = null // 解析器对象
    private var mDanmakuView: DanmakuView? = null // 弹幕view
    private var mDanmakuContext: DanmakuContext? = null
    var mToggleDanmaku: TextView? = null // 弹幕开关
    private var mDanmakuStartSeekPosition: Long = -1

    // 音量调节相关
    private val mAudioManager: AudioManager by lazy { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }

    override fun getLayoutId(): Int = if (mIfCurrentIsFullscreen) {
        R.layout.video_layout_controller_full
    } else {
        R.layout.video_layout_controller
    }

    override fun getFullWindowPlayer(): VideoPlayer? {
        val activity = CommonUtil.scanForActivity(context) ?: return null
        val vp = activity.findViewById<View?>(Window.ID_ANDROID_CONTENT) as ViewGroup
        val full = vp.findViewById<View?>(fullId)
        var gsyVideoPlayer: VideoPlayer? = null
        if (full != null) {
            gsyVideoPlayer = full as VideoPlayer
        }
        return gsyVideoPlayer
    }
    override fun getSmallWindowPlayer(): VideoPlayer? = null

    override fun getCurrentPlayer(): VideoPlayer {
        val fullVideoPlayer = getFullWindowPlayer()
        if (fullVideoPlayer != null) {
            return fullVideoPlayer
        }
        val smallVideoPlayer = getSmallWindowPlayer()
        if (smallVideoPlayer != null) {
            return smallVideoPlayer
        }
        return this
    }

    fun getLockCurScreen() = mLockCurScreen

    public override fun lockTouchLogic() = super.lockTouchLogic()

    /**
     * 设置静音状态
     * 同时更新小屏和全屏播放器，确保静音立即生效
     */
    fun setMute(needMute: Boolean) {
        // 更新当前播放器
        gsyVideoManager.setNeedMute(needMute)
        // 同时更新全屏播放器（如果存在）
        getFullWindowPlayer()?.gsyVideoManager?.setNeedMute(needMute)
    }

    override fun init(context: Context) {
        super.init(context)
        initView()
        post {
            gestureDetector = GestureDetector(
                getContext().applicationContext,
                object : GestureDetector.SimpleOnGestureListener() {
                    override fun onDoubleTap(e: MotionEvent): Boolean {
                        // 全屏画面中央双击：暂停/播放；两侧仍保持快退/快进
                        val screenWidth = width.toFloat()
                        if (mIfCurrentIsFullscreen &&
                            e.x > screenWidth * DOUBLE_TAP_CENTER_RATIO &&
                            e.x < screenWidth * (1 - DOUBLE_TAP_CENTER_RATIO)
                        ) {
                            togglePlayPauseByDoubleTap()
                            return true
                        }
                        // 双击快退/快进功能
                        if (VideoPlay.doubleTapSeekEnabled && mHadPlay && mCurrentState == CURRENT_STATE_PLAYING) {
                            val currentPosition = getCurrentPositionWhenPlaying()
                            val seekSeconds = VideoPlay.doubleTapSeekSeconds

                            if (e.x < screenWidth / 2) {
                                // 左侧双击，快退
                                val newPosition = (currentPosition - seekSeconds * 1000).coerceAtLeast(0)
                                seekTo(newPosition)
                                showOverlayTip("快退${seekSeconds}秒", 1000)
                            } else {
                                // 右侧双击，快进
                                val duration = getDuration()
                                val newPosition = (currentPosition + seekSeconds * 1000).coerceAtMost(duration)
                                seekTo(newPosition)
                                showOverlayTip("快进${seekSeconds}秒", 1000)
                            }
                        } else {
                            touchDoubleUp(e)
                        }
                        return super.onDoubleTap(e)
                    }

                    override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                        if (!mChangePosition && !mChangeVolume && !mBrightness && mCurrentState != CURRENT_STATE_ERROR
                        ) {
                            onClickUiToggle(e)
                        }
                        return super.onSingleTapConfirmed(e)
                    }

                    override fun onLongPress(e: MotionEvent) {
                        if (mCurrentState == CURRENT_STATE_PLAYING) {
                            val speed = VideoPlay.longPressSpeed / 10.0f
                            setVideoSpeed(speed)
                            showOverlayTip("${speed}倍速播放中")
                            isLongPressSpeed = true
                        }
                        super.onLongPress(e)
                    }
                },
            )
            mLockClickListener = LockClickListener { view, lock ->
                VideoPlay.lockCurScreen = lock
            }
        }
    }
    override fun touchSurfaceUp() {
        if (isLongPressSpeed) {
            isLongPressSpeed = false
            setVideoSpeed(playSpeed)
            showOverlayTip()
            val time = getCurrentPositionWhenPlaying()
            resolveDanmakuStart(time)
        }
        // 滑动结束后隐藏亮度/音量提示
        if (mBrightness || mChangeVolume) {
            showOverlayTip()
        }
        super.touchSurfaceUp()
    }

    /**
     * 重写全屏滑动逻辑，根据配置控制亮度/音量调节
     * 左侧滑动调节亮度（需leftSlideBrightnessEnabled为true）
     * 右侧滑动调节音量（需rightSlideVolumeEnabled为true）
     */
    override fun touchSurfaceMoveFullLogic(absDeltaX: Float, absDeltaY: Float) {
        val curWidth = if (CommonUtil.getCurrentScreenLand(getActivityContext() as Activity)) {
            mScreenHeight
        } else {
            mScreenWidth
        }

        if (absDeltaX > mThreshold || absDeltaY > mThreshold) {
            cancelProgressTimer()
            if (absDeltaX >= mThreshold) {
                // 横向滑动：调节进度
                val screenWidth = CommonUtil.getScreenWidth(context)
                if (Math.abs(screenWidth - mDownX) > mSeekEndOffset) {
                    mChangePosition = true
                    mDownPosition = getCurrentPositionWhenPlaying()
                } else {
                    mShowVKey = true
                }
            } else {
                // 纵向滑动：调节亮度或音量
                val screenHeight = CommonUtil.getScreenHeight(context)
                val noEnd = Math.abs(screenHeight - mDownY) > mSeekEndOffset

                if (mFirstTouch) {
                    val isLeftSide = mDownX < curWidth * 0.5f

                    if (isLeftSide) {
                        // 左侧滑动：仅当leftSlideBrightnessEnabled=true时调节亮度
                        if (VideoPlay.leftSlideBrightnessEnabled && noEnd) {
                            mBrightness = true
                        }
                    } else {
                        // 右侧滑动：仅当rightSlideVolumeEnabled=true时调节音量
                        if (VideoPlay.rightSlideVolumeEnabled && noEnd) {
                            mChangeVolume = true
                            mGestureDownVolume = mAudioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                        }
                    }
                    mFirstTouch = false
                }
                mShowVKey = !noEnd
            }
        }
    }

    /**
     * 重写滑动进度显示，添加亮度/音量提示
     */
    override fun touchSurfaceMove(deltaX: Float, deltaY: Float, y: Float) {
        super.touchSurfaceMove(deltaX, deltaY, y)

        // 显示亮度/音量调节提示
        if (mBrightness) {
            val brightnessPercent = getBrightnessPercent(deltaY)
            showOverlayTip("亮度 $brightnessPercent%")
        } else if (mChangeVolume) {
            val volumePercent = getVolumePercent(deltaY)
            showOverlayTip("音量 $volumePercent%")
        }
    }

    /**
     * 计算亮度百分比
     */
    private fun getBrightnessPercent(deltaY: Float): Int {
        val screenHeight = CommonUtil.getScreenHeight(context)
        val slideRatio = -deltaY / screenHeight
        val brightness = (mBrightnessData + slideRatio * 0.5f).coerceIn(0f, 1f)
        mBrightnessData = brightness
        return (brightness * 100).toInt()
    }

    /**
     * 计算音量百分比
     */
    private fun getVolumePercent(deltaY: Float): Int {
        val maxVolume = mAudioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val screenHeight = CommonUtil.getScreenHeight(context)
        val slideRatio = -deltaY / screenHeight
        val volumeDelta = (slideRatio * maxVolume * 0.5f).toInt()
        val newVolume = (mGestureDownVolume + volumeDelta).coerceIn(0, maxVolume)
        mAudioManager.setStreamVolume(AudioManager.STREAM_MUSIC, newVolume, 0)
        return (newVolume * 100 / maxVolume)
    }

    private fun setVideoSpeed(speed: Float) {
        setSpeed(speed, true)
        if (mDanmakuView != null && !mDanmakuView!!.isPaused) {
            mDanmakuContext!!.setScrollSpeedFactor(VideoPlay.danmakuSpeed - (speed - 1f) / 6f)
            mDanmakuView!!.invalidate()
        }
    }

    /** 跳过片尾已触发标志，防止重复触发 */
    private var skipOutroTriggered = false

    override fun onPrepared() {
        super.onPrepared()
        // 确保切换章节后静音状态仍然生效
        // onPrepared 是播放器完全准备好之后的回调，此时 ExoPlayer 已存在，可直接设置音量
        setMute(VideoPlay.mutePlay)
        // 重置跳过片尾标志
        skipOutroTriggered = false
        // 跳过片头：仅在非续播（seekOnStart 为 0）且开启跳过片头时生效
        if (VideoPlay.skipIntroOutroEnabled &&
            VideoPlay.skipIntroSeconds > 0 &&
            seekOnStart <= 0
        ) {
            val skipMs = VideoPlay.skipIntroSeconds * 1000L
            val duration = getDuration()
            // 确保片头秒数不超过视频总时长
            if (duration > 0 && skipMs < duration) {
                seekTo(skipMs)
            }
        }
        onPrepareDanmaku(this)
        // 渲染视图此时才测量完成，画面比例/缩放要在这之后再应用
        post {
            attachTransformLayoutListener()
            applyVideoTransform()
        }
    }

    /** 横竖屏切换/窗口尺寸变化后渲染视图大小会变，"铺满"需要重新计算倍率 */
    private fun attachTransformLayoutListener() {
        if (transformListenerAttached) return
        val renderView = mTextureView?.getShowView() ?: return
        transformListenerAttached = true
        renderView.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            applyVideoTransform()
        }
    }
    private fun onPrepareDanmaku(gsyVideoPlayer: VideoPlayer) {
        val view = gsyVideoPlayer.mDanmakuView
        val par = gsyVideoPlayer.mParser
        val con = gsyVideoPlayer.mDanmakuContext
        if (view != null && !view.isPrepared && par != null) {
            view.prepare(par, con)
        }
    }

    override fun onVideoPause() {
        super.onVideoPause()
        danmakuOnPause()
    }
    fun danmakuOnPause() {
        if (mDanmakuView != null && mDanmakuView!!.isPrepared) {
            mDanmakuView!!.pause()
        }
    }

    override fun onVideoResume(isResume: Boolean) {
        super.onVideoResume(isResume)
        danmakuOnResume()
    }
    fun danmakuOnResume() {
        if (mDanmakuView != null && mDanmakuView!!.isPrepared && mDanmakuView!!.isPaused) {
            mDanmakuView!!.resume()
        }
    }

    override fun clickStartIcon() {
        super.clickStartIcon()
        if (mCurrentState == CURRENT_STATE_PLAYING) {
            danmakuOnResume()
        } else if (mCurrentState == CURRENT_STATE_PAUSE) {
            danmakuOnPause()
        }
    }

    override fun setProgressAndTime(
        progress: Long,
        secondProgress: Long,
        currentTime: Long,
        totalTime: Long,
        forceChange: Boolean,
    ) {
        super.setProgressAndTime(progress, secondProgress, currentTime, totalTime, forceChange)
        // 跳过片尾：当剩余时间小于设定秒数时，自动跳到下一集
        // setProgressAndTime 由进度定时器每秒调用，是检测播放位置的可靠回调
        if (VideoPlay.skipIntroOutroEnabled &&
            VideoPlay.skipOutroSeconds > 0 &&
            totalTime > 0 &&
            !skipOutroTriggered
        ) {
            val remainingMs = totalTime - currentTime
            val skipMs = VideoPlay.skipOutroSeconds * 1000L
            if (remainingMs <= skipMs) {
                skipOutroTriggered = true
                onAutoCompletion()
            }
        }
    }

    override fun onAutoCompletion() { // 播放完成
        super.onAutoCompletion()
        VideoPlay.upDurIndex(1, this)
    }

    override fun onCompletion() {
        super.onCompletion()
        releaseDanmaku(this)
    }
    fun releaseDanmaku(gsyVideoPlayer: VideoPlayer) {
        gsyVideoPlayer.mDanmakuView?.release()
    }

    override fun onSeekComplete() {
        super.onSeekComplete()
        val time = mProgressBar.progress * getDuration() / 100
        // 如果已经初始化过的，直接seek到对于位置
        if (mHadPlay && mDanmakuView != null && mDanmakuView!!.isPrepared) {
            resolveDanmakuSeek(time)
        } else if (mHadPlay && mDanmakuView != null && !mDanmakuView!!.isPrepared) {
            // 如果没有初始化过的，记录位置等待
            mDanmakuStartSeekPosition = time
        }
    }

    fun showOverlayTip(message: String? = null, delay: Long = 0) {
        tipView?.apply {
            message?.also {
                text = it
                visibility = VISIBLE
                alpha = 1f
                if (delay > 0) {
                    postDelayed({
                        alpha = 0f
                    }, delay)
                }
            } ?: run {
                visibility = INVISIBLE
                alpha = 0f
            }
        }
    }

    private fun initView() {
        isNeedLockFull = true // 使用锁定按钮
        playbackSpeed = findViewById(R.id.playback_speed)
        playbackSpeed?.setOnClickListener {
            if (mHadPlay && !isChanging) {
                showSpeedDialog()
            }
        }
        btnSettings = findViewById(R.id.iv_settings)
        btnSettings?.setOnClickListener {
            toggleSettingsPanel()
        }
        tipView = findViewById(R.id.tip_view)
        if (mIfCurrentIsFullscreen && !VideoPlay.fullBottomProgressBar) {
            mBottomProgressBar = null
        }
        // 初始化全屏快捷跳转按钮
        initQuickJumpButtons()
        // initView 是在父类构造期间调用的，此时子类自己的字段还没初始化，
        // 用到这些字段的装配（设置面板、全屏控件、画面变换）必须延后到视图挂载后
        post {
            initSettingsPanel()
            initResetScreenButton()
            // 全屏专属控件：旋转屏幕、时间电量
            initFullscreenExtras()
            applyVideoTransform()
        }
        // 切换选集
        episodeList = findViewById(R.id.episode_list)
        btnNext = findViewById(R.id.next)
        btnPrev = findViewById(R.id.prev)
        if (VideoPlay.episodes == null) {
            episodeList?.visibility = GONE
            btnNext?.visibility = GONE
            btnPrev?.visibility = GONE
            return
        }
        btnPrev?.setOnClickListener {
            VideoPlay.upDurIndex(-1, this)
        }
        episodeList?.setOnClickListener {
            if (mHadPlay && !isChanging) {
                showEpisodeDialog()
            }
        }
        btnNext?.setOnClickListener {
            VideoPlay.upDurIndex(1, this)
        }
    }

    /**
     * 更新全屏快捷跳转按钮状态（供外部在配置变更时调用）
     */
    fun updateQuickJumpButtons() {
        initQuickJumpButtons()
    }

    /**
     * 初始化全屏快捷跳转按钮
     */
    private fun initQuickJumpButtons() {
        if (!mIfCurrentIsFullscreen) return

        val quickJumpContainer = findViewById<LinearLayout>(R.id.quick_jump_container)
        val quickJumpBackA = findViewById<TextView>(R.id.quick_jump_back_a)
        val quickJumpBackB = findViewById<TextView>(R.id.quick_jump_back_b)
        val quickJumpForwardB = findViewById<TextView>(R.id.quick_jump_forward_b)
        val quickJumpForwardA = findViewById<TextView>(R.id.quick_jump_forward_a)

        if (!VideoPlay.quickJumpButtonsEnabled) {
            quickJumpContainer?.visibility = GONE
            return
        }

        val minutesA = VideoPlay.quickJumpMinutesA
        val minutesB = VideoPlay.quickJumpMinutesB

        quickJumpContainer?.visibility = VISIBLE
        quickJumpBackA?.apply {
            text = "-${minutesA}分"
            setOnClickListener { performQuickJump(-minutesA) }
        }
        quickJumpBackB?.apply {
            text = "-${minutesB}分"
            setOnClickListener { performQuickJump(-minutesB) }
        }
        quickJumpForwardB?.apply {
            text = "+${minutesB}分"
            setOnClickListener { performQuickJump(minutesB) }
        }
        quickJumpForwardA?.apply {
            text = "+${minutesA}分"
            setOnClickListener { performQuickJump(minutesA) }
        }
    }

    /**
     * 执行快捷跳转（分钟）
     */
    private fun performQuickJump(minutes: Int) {
        if (!mHadPlay) return
        val duration = getDuration()
        // 直播/时长未知时 duration 为 0 或负数，coerceIn 的区间非法会抛异常，直接不跳转
        if (duration <= 0) return
        val currentPosition = getCurrentPositionWhenPlaying()
        val jumpMs = minutes * 60 * 1000L
        val newPosition = (currentPosition + jumpMs).coerceIn(0L, duration)
        seekTo(newPosition)
        showOverlayTip("${if (minutes > 0) "+" else ""}${minutes}分", 1000)
    }

    /* ---------------- 快捷设置面板 ---------------- */

    private fun initSettingsPanel() {
        settingsPanel = findViewById(R.id.settings_panel)
        rowDanmaku = findViewById(R.id.row_danmaku)
        switchDanmaku = findViewById<SwitchCompat>(R.id.switch_danmaku)?.also { switch ->
            switch.setOnCheckedChangeListener { _, isChecked ->
                VideoPlay.danmakuShow = isChecked
                resolveDanmakuShow()
            }
        }
        tvVideoScale = findViewById(R.id.tv_scale_value)
        seekVideoScale = findViewById<SeekBar>(R.id.seek_scale)?.also { seekBar ->
            seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) setVideoScale(progress / 100f)
                }

                override fun onStartTrackingTouch(bar: SeekBar?) {}

                override fun onStopTrackingTouch(bar: SeekBar?) {}
            })
        }
        val ratioDefault = findViewById<TextView>(R.id.ratio_default)
        val ratio16v9 = findViewById<TextView>(R.id.ratio_16_9)
        val ratio4v3 = findViewById<TextView>(R.id.ratio_4_3)
        val ratioFill = findViewById<TextView>(R.id.ratio_fill)
        ratioViews = listOfNotNull(
            ratioDefault?.let { ASPECT_AUTO to it },
            ratio16v9?.let { ASPECT_16_9 to it },
            ratio4v3?.let { ASPECT_4_3 to it },
            ratioFill?.let { ASPECT_FILL to it },
        )
        ratioViews.forEach { (aspect, view) ->
            view.setOnClickListener { setVideoAspect(aspect) }
        }
        findViewById<View>(R.id.tv_more_settings)?.setOnClickListener {
            hideSettingsPanel()
            showSettingsDialog()
        }
        upSettingsPanel()
    }

    private fun toggleSettingsPanel() {
        if (settingsPanel?.visibility == VISIBLE) {
            hideSettingsPanel()
        } else {
            showSettingsPanel()
        }
    }

    private fun showSettingsPanel() {
        upSettingsPanel()
        settingsPanel?.visibility = VISIBLE
        // 面板会盖住还原按钮，先收起来
        updateResetScreenButton()
        // 面板打开期间别让控制栏自动收起，否则会出现"面板还在、底栏没了"
        cancelDismissControlViewTimer()
    }

    private fun hideSettingsPanel() {
        if (settingsPanel?.visibility != VISIBLE) return
        settingsPanel?.visibility = GONE
        updateResetScreenButton()
        startDismissControlViewTimer()
    }

    /** 刷新面板上与播放器状态相关的显示 */
    private fun upSettingsPanel() {
        val hasDanmaku = !(VideoPlay.danmakuFile == null && VideoPlay.danmakuStr.isNullOrBlank())
        rowDanmaku?.visibility = if (hasDanmaku) VISIBLE else GONE
        switchDanmaku?.isChecked = VideoPlay.danmakuShow
        updateScaleViews()
        val accent = context.accentColor
        ratioViews.forEach { (aspect, view) ->
            val selected = aspect == VideoPlay.videoAspect
            view.setTextColor(if (selected) accent else Color.WHITE)
            if (selected) {
                view.setBackgroundResource(R.drawable.video_ratio_bg)
            } else {
                view.background = null
            }
        }
    }

    private fun updateScaleViews() {
        val percent = (VideoPlay.videoScale * 100).toInt()
        seekVideoScale?.progress = percent.coerceIn(0, seekVideoScale?.max ?: 300)
        tvVideoScale?.text = "$percent%"
    }

    private fun setVideoAspect(aspect: Int) {
        VideoPlay.videoAspect = aspect
        applyVideoTransform()
        upSettingsPanel()
        updateResetScreenButton()
    }

    /* ---------------- 画面还原 ---------------- */

    private fun initResetScreenButton() {
        btnResetScreen = findViewById<View>(R.id.btn_reset_screen)?.also { view ->
            view.setOnClickListener { resetVideoTransform() }
        }
        updateResetScreenButton()
    }

    /** 画面被缩放或改成非自适应比例后才显示"还原屏幕" */
    private fun updateResetScreenButton() {
        val modified = abs(VideoPlay.videoScale - 1f) > 0.001f ||
            VideoPlay.videoAspect != ASPECT_AUTO
        btnResetScreen?.visibility = if (modified && settingsPanel?.visibility != VISIBLE) {
            VISIBLE
        } else {
            GONE
        }
    }

    private fun resetVideoTransform() {
        VideoPlay.videoScale = 1f
        VideoPlay.videoAspect = ASPECT_AUTO
        applyVideoTransform()
        upSettingsPanel()
        updateResetScreenButton()
        showOverlayTip()
    }

    /**
     * 调整画面大小。[fromPinch] 为 true 表示来自双指捏合，需要同步回面板滑杆。
     */
    private fun setVideoScale(scale: Float, fromPinch: Boolean = false) {
        VideoPlay.videoScale = scale.coerceIn(MIN_VIDEO_SCALE, MAX_VIDEO_SCALE)
        applyVideoTransform()
        val percent = (VideoPlay.videoScale * 100).toInt()
        // 滑杆拖动时文本必须立刻跟着变；捏合时再把倍率回写到滑杆
        tvVideoScale?.text = "$percent%"
        if (fromPinch) {
            seekVideoScale?.progress = percent.coerceIn(0, seekVideoScale?.max ?: 300)
            showOverlayTip("$percent%", 800)
        }
        updateResetScreenButton()
    }

    /**
     * 把画面比例与缩放倍率作用到渲染视图上。
     * 注意只能用 View 的 scale，TextureView 的 setTransform 只在视图内部缩放，铺不满容器。
     */
    private fun applyVideoTransform() {
        // 还原按钮的显隐跟着倍率/比例走，渲染视图还没就绪也要更新
        updateResetScreenButton()
        val renderView = mTextureView?.getShowView() ?: return
        val parentView = renderView.parent as? View ?: return
        val parentWidth = parentView.width.toFloat()
        val parentHeight = parentView.height.toFloat()
        val viewWidth = renderView.width.toFloat()
        val viewHeight = renderView.height.toFloat()
        if (parentWidth <= 0f || parentHeight <= 0f || viewWidth <= 0f || viewHeight <= 0f) return
        var scaleX = 1f
        var scaleY = 1f
        val viewAspect = viewWidth / viewHeight
        when (VideoPlay.videoAspect) {
            ASPECT_16_9 -> scaleY = viewAspect / (16f / 9f)
            ASPECT_4_3 -> scaleY = viewAspect / (4f / 3f)
            ASPECT_FILL -> {
                val fillScale = maxOf(parentWidth / viewWidth, parentHeight / viewHeight)
                scaleX = fillScale
                scaleY = fillScale
            }
        }
        val userScale = VideoPlay.videoScale.coerceIn(MIN_VIDEO_SCALE, MAX_VIDEO_SCALE)
        renderView.scaleX = scaleX * userScale
        renderView.scaleY = scaleY * userScale
    }

    /* ---------------- 双指捏合缩放 ---------------- */

    override fun onTouch(v: View?, event: MotionEvent?): Boolean {
        if (event == null) return super.onTouch(v, event)
        when (event.actionMasked) {
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (event.pointerCount >= 2) {
                    isPinching = true
                    // 单指手势还停在进行中（如拖动进度），先收尾再交给缩放
                    if (mChangePosition || mChangeVolume || mBrightness) {
                        touchSurfaceUp()
                    }
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (isPinching) {
                    isPinching = false
                    showOverlayTip()
                }
            }
        }
        if (isPinching) {
            scaleGestureDetector.onTouchEvent(event)
            return true
        }
        return super.onTouch(v, event)
    }

    /* ---------------- 全屏专属控件 ---------------- */

    private fun initFullscreenExtras() {
        if (!mIfCurrentIsFullscreen) return
        findViewById<ImageView>(R.id.rotate_screen)?.setOnClickListener {
            rotateFullscreen()
        }
        tvClock = findViewById(R.id.tv_clock)
        batteryView = findViewById(R.id.battery_indicator)
        startStatusTimer()
    }

    private fun startStatusTimer() {
        statusHandler.removeCallbacks(statusRunnable)
        statusRunnable.run()
    }

    /** 全屏下在纵向与横向之间切换 */
    private fun rotateFullscreen() {
        val activity = CommonUtil.scanForActivity(context) ?: return
        val isLandscape =
            activity.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        activity.requestedOrientation = if (isLandscape) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }

    private fun updateStatusInfo() {
        tvClock?.text = clockFormat.format(Date())
        batteryView?.percent = batteryPercent()
    }

    @Suppress("DEPRECATION")
    private fun batteryPercent(): Int {
        val manager = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        manager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.let {
            if (it in 0..100) return it
        }
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        return if (level >= 0 && scale > 0) level * 100 / scale else -1
    }

    private fun stopStatusTimer() {
        statusHandler.removeCallbacks(statusRunnable)
    }

    /* ---------------- 双击中央暂停/播放 ---------------- */

    private fun togglePlayPauseByDoubleTap() {
        if (!mHadPlay) return
        clickStartIcon()
        val playing = mCurrentState == CURRENT_STATE_PLAYING
        showOverlayTip(
            context.getString(if (playing) R.string.video_playing else R.string.video_paused),
            800,
        )
    }

    /** 单击：面板开着时先收面板，否则走原生控制栏显隐 */
    public override fun onClickUiToggle(e: MotionEvent?) {
        if (settingsPanel?.visibility == VISIBLE) {
            hideSettingsPanel()
            return
        }
        super.onClickUiToggle(e)
    }

    override fun setUp(url: String?, cacheWithPlay: Boolean, cachePath: File?, title: String?): Boolean {
        initDanmaku()
        val result = super.setUp(url, cacheWithPlay, cachePath, title)
        // 应用静音播放设置，根据用户配置决定是否静音
        gsyVideoManager.setNeedMute(VideoPlay.mutePlay)
        return result
    }

    private fun initDanmaku() {
        val danmakuFile = VideoPlay.danmakuFile
        val danmakuStr = VideoPlay.danmakuStr
        if (danmakuFile == null && danmakuStr.isNullOrBlank()) {
            mToggleDanmaku?.visibility = GONE
            return
        }
        mDanmakuView = findViewById<DanmakuView>(R.id.danmaku_view)?.also {
            it.visibility = VISIBLE
        }
        // 弹幕开关
        mToggleDanmaku = findViewById<TextView>(R.id.toggle_danmaku)?.also {
            it.visibility = VISIBLE
            it.setOnClickListener {
                // 按钮事件
                VideoPlay.danmakuShow = !VideoPlay.danmakuShow
                resolveDanmakuShow()
            }
        }
        if (mDanmakuView != null) {
            // 设置最大显示行数
            val maxLinesPair = HashMap<Int?, Int?>()
            maxLinesPair[BaseDanmaku.TYPE_SCROLL_RL] = 5 // 滚动弹幕最大显示5行
            // 设置是否禁止重叠
            val overlappingEnablePair = HashMap<Int?, Boolean?>()
            overlappingEnablePair[BaseDanmaku.TYPE_SCROLL_RL] = true
            overlappingEnablePair[BaseDanmaku.TYPE_FIX_TOP] = true
            val danmakuAdapter = DanmakuAdapter(mDanmakuView)
            mDanmakuContext = DanmakuContext.create() // 初始化上下文
            mDanmakuContext!!.setDanmakuStyle(IDisplayer.DANMAKU_STYLE_STROKEN, 3f) // 设置弹幕类型
                .setDuplicateMergingEnabled(false) // 设置是否合并重复弹幕
                .setScrollSpeedFactor(VideoPlay.danmakuSpeed) // 设置弹幕滚动速度
                .setScaleTextSize(1.0f) // 设置弹幕字体大小
                .setCacheStuffer(SpannedCacheStuffer(), danmakuAdapter) // 设置缓存绘制填充器 图文混排使用SpannedCacheStuffer
                .setMaximumLines(maxLinesPair) // 设置最大行数
                .preventOverlapping(overlappingEnablePair) // 设置是否禁止重叠
            mParser = createParser(danmakuFile, danmakuStr) // 加载弹幕资源文件
            mDanmakuView!!.setCallback(object : DrawHandler.Callback {
                override fun updateTimer(timer: DanmakuTimer?) {}
                override fun drawingFinished() {}
                override fun danmakuShown(danmaku: BaseDanmaku?) {}
                override fun prepared() {
                    if (mDanmakuView != null) {
                        mDanmakuView!!.start()
                        if (mDanmakuStartSeekPosition != -1L) {
                            resolveDanmakuSeek(mDanmakuStartSeekPosition)
                            mDanmakuStartSeekPosition = -1L
                        }
                        resolveDanmakuShow()
                    }
                }
            })
            mDanmakuView!!.enableDanmakuDrawingCache(true)
        }
    }

    /**
     * 弹幕偏移
     */
    private fun resolveDanmakuSeek(time: Long) {
        if (mHadPlay && mDanmakuView != null && mDanmakuView!!.isPrepared) {
            mDanmakuView!!.seekTo(time)
        }
    }

    private fun resolveDanmakuStart(time: Long) {
        if (mHadPlay && mDanmakuView != null && mDanmakuView!!.isPrepared) {
            mDanmakuView!!.seekTo(time)
        }
    }

    private fun resolveDanmakuShow() {
        post {
            val show = VideoPlay.danmakuShow
            mDanmakuView?.let { view ->
                if (show) {
                    if (!view.isShown) view.show()
                } else {
                    if (view.isShown) view.hide()
                }
            }
            mToggleDanmaku?.text = if (show) "关弹幕" else "开弹幕"
            // 面板里的弹幕开关与播放器状态保持一致
            switchDanmaku?.isChecked = show
        }
    }

    /**
     * 创建解析器对象，解析输入流
     *
     * @param stream
     * @return
     */
    private fun createParser(danmakuFile: File?, danmakuStr: String?): BaseDanmakuParser {
        val loader = DanmakuLoaderFactory.create(DanmakuLoaderFactory.TAG_BILI)
        try {
            if (danmakuFile != null) {
                loader.load(FileInputStream(danmakuFile))
            } else if (danmakuStr != null) {
                if (danmakuStr.startsWith("http", true)) {
                    loader.load(danmakuStr)
                } else {
                    loader.load(danmakuStr.byteInputStream())
                }
            }
        } catch (e: IllegalDataException) {
            e.printStackTrace()
        }
        val parser: BaseDanmakuParser = BiliDanmukuParser()
        val dataSource = loader.dataSource
        parser.load(dataSource)
        return parser
    }

    private fun showEpisodeDialog() {
        if (!mHadPlay || VideoPlay.episodes.isNullOrEmpty()) {
            return
        }
        isChanging = true
        val choiceEpisodeDialog = ChoiceEpisodeDialog(mContext)
        choiceEpisodeDialog.initList(
            VideoPlay.episodes!!,
            object :
                ChoiceEpisodeDialog.OnListItemClickListener {
                override fun onItemClick(position: Int) {
                    VideoPlay.chapterInVolumeIndex = position
                    VideoPlay.saveRead(0)
                    VideoPlay.startPlay(this@VideoPlayer)
                }

                override fun finishDialog() {
                    isChanging = false
                }
            },
            VideoPlay.chapterInVolumeIndex,
        )
        choiceEpisodeDialog.show()
    }

    private fun showSettingsDialog() {
        val activity = CommonUtil.scanForActivity(context)
        if (activity is AppCompatActivity) {
            activity.showDialogFragment(SettingsDialog(activity))
        }
    }

    private fun showSpeedDialog() {
        if (!mHadPlay) {
            return
        }
        isChanging = true
        val choiceSpeedDialog = ChoiceSpeedDialog(mContext)
        choiceSpeedDialog.initList(
            listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f, 2.5f, 3.0f).reversed(),
            object :
                ChoiceSpeedDialog.OnListItemClickListener {
                @SuppressLint("SetTextI18n")
                override fun onItemClick(value: Float) {
                    playSpeed = value
                    setSpeed(playSpeed, true)
                    if (playSpeed != 1.0f) {
                        playbackSpeed?.text = "${playSpeed}X"
                        showOverlayTip("${playSpeed}倍播放中", 2000)
                    } else {
                        playbackSpeed?.text = "倍速"
                    }
                }

                override fun finishDialog() {
                    isChanging = false
                }
            },
        )
        choiceSpeedDialog.show()
    }

    override fun updateStartImage() {
        if (mIfCurrentIsFullscreen) {
            if (mStartButton is ImageView) {
                val imageView = mStartButton as ImageView
                when (mCurrentState) {
                    CURRENT_STATE_PLAYING -> {
                        imageView.setImageResource(R.drawable.ic_pause_24dp)
                    }
                    CURRENT_STATE_ERROR -> {
                        imageView.setImageResource(R.drawable.ic_pause_outline_24dp)
                    }
                    else -> {
                        imageView.setImageResource(R.drawable.ic_play_24dp)
                    }
                }
            }
        } else {
            super.updateStartImage()
        }
    }

    override fun onError(what: Int, extra: Int) {
        super.onError(what, extra)
        VideoPlay.saveRead()
        mSeekOnStart = VideoPlay.durChapterPos.toLong()
    }

    /**
     * 处理播放器在全屏切换时，弹幕显示的逻辑
     * 需要格外注意的是，因为全屏和小屏，是切换了播放器，所以需要同步之间的弹幕状态
     */
    override fun startWindowFullscreen(
        context: Context?,
        actionBar: Boolean,
        statusBar: Boolean,
    ): VideoPlayer? {
        val gsyBaseVideoPlayer = super.startWindowFullscreen(context, actionBar, statusBar)
        if (gsyBaseVideoPlayer != null) {
            val gsyVideoPlayer = gsyBaseVideoPlayer as VideoPlayer
            // 对弹幕设置偏移记录
//            gsyVideoPlayer.mDanmakuView = this.mDanmakuView
            gsyVideoPlayer.mDanmakuStartSeekPosition = this.getCurrentPositionWhenPlaying()
            onPrepareDanmaku(gsyVideoPlayer)
            // 同步静音状态到全屏播放器
            gsyVideoPlayer.gsyVideoManager.setNeedMute(VideoPlay.mutePlay)
        }
        return gsyBaseVideoPlayer
    }

    /**
     * 处理播放器在退出全屏时，弹幕显示的逻辑
     * 需要格外注意的是，因为全屏和小屏，是切换了播放器，所以需要同步之间的弹幕状态
     */
    override fun resolveNormalVideoShow(
        oldF: View?,
        vp: ViewGroup?,
        gsyVideoPlayer: GSYVideoPlayer?,
    ) {
        super.resolveNormalVideoShow(oldF, vp, gsyVideoPlayer)
        if (gsyVideoPlayer != null) {
            val videoPlayer = gsyVideoPlayer as VideoPlayer
            if (mDanmakuView != null && mDanmakuView!!.isPrepared) {
                resolveDanmakuSeek(videoPlayer.getCurrentPositionWhenPlaying())
                resolveDanmakuShow()
                releaseDanmaku(videoPlayer)
            }
        }
    }

    override fun release() {
        super.release()
        releaseDanmaku(this)
        stopStatusTimer()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        // 状态栏的定时刷新必须随视图销毁停掉，否则 Handler 会一直持有这个播放器
        stopStatusTimer()
    }

    /**********以下重载GSYVideoPlayer的GSYVideoViewBridge相关实现***********/
    override fun getGSYVideoManager(): ExoVideoManager = VideoPlay.videoManager.apply { initContext(context.applicationContext) }
    public override fun backFromFull(context: Context?): Boolean = VideoPlay.backFromWindowFull(context)
    override fun releaseVideos() {
        VideoPlay.releaseAllVideos()
    }

    override fun getFullId(): Int = ExoVideoManager.FULLSCREEN_ID

    override fun getSmallId(): Int = ExoVideoManager.SMALL_ID
    override fun setDisplay(surface: Surface?) {
        if (surface != null && mTextureView.getShowView() is SurfaceView) {
            val surfaceView = (mTextureView.getShowView() as SurfaceView?)
            gsyVideoManager.setDisplayNew(surfaceView)
        } else if (surface != null) {
            gsyVideoManager.setDisplay(surface)
        } else {
            gsyVideoManager.setDisplayNew(null)
        }
    }
    fun nextUI() {
        resetProgressAndTime()
    }

    // 播放器转移
    fun setSurfaceToPlay() {
        addTextureView()
        gsyVideoManager.setListener(this)
        checkoutState()
    }

    var needDestroy: Boolean = true
    override fun onSurfaceDestroyed(surface: Surface?): Boolean {
        if (needDestroy) {
            return super.onSurfaceDestroyed(surface)
        } else {
            releaseSurface(surface)
            needDestroy = true
            return true
        }
    }

    fun saveState(): VideoPlayer = this

    fun cloneState(switchVideo: StandardGSYVideoPlayer) {
        cloneParams(switchVideo, this)
    }
}
