// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.gallery

import android.content.Context
import android.media.MediaPlayer
import android.net.Uri
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.widget.MediaController

/** Plays one video. Tap shows the controls. */
internal class VideoPlayer(context: Context, private val uri: Uri, private val onProblem: () -> Unit) :
    SurfaceView(context), SurfaceHolder.Callback, MediaController.MediaPlayerControl {
    private var player: MediaPlayer? = null
    private var ready = false
    private var resumeAt = 0
    private var ratio = 16f / 9
    private val controls = MediaController(context)

    init {
        holder.addCallback(this)
        controls.setMediaPlayer(this)
        controls.setAnchorView(this)
        setOnClickListener { if (ready) controls.show() }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val maxW = MeasureSpec.getSize(widthMeasureSpec)
        val maxH = MeasureSpec.getSize(heightMeasureSpec).takeIf { it > 0 } ?: Int.MAX_VALUE
        val h = (maxW / ratio).toInt()
        if (h <= maxH) setMeasuredDimension(maxW, h) else setMeasuredDimension((maxH * ratio).toInt(), maxH)
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        try {
            player = MediaPlayer().apply {
                setDataSource(context, uri)
                setDisplay(holder)
                setOnVideoSizeChangedListener { _, w, h -> if (w > 0 && h > 0) { ratio = w.toFloat() / h; requestLayout() } }
                setOnPreparedListener {
                    ready = true
                    if (resumeAt > 0) it.seekTo(resumeAt)
                    it.start()
                }
                setOnErrorListener { _, _, _ -> onProblem(); true }
                prepareAsync()
            }
        } catch (_: Exception) {
            onProblem()
        }
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit
    override fun surfaceDestroyed(holder: SurfaceHolder) = stop()

    fun stop() {
        if (ready) resumeAt = player?.currentPosition ?: 0
        ready = false
        controls.hide()
        player?.release()
        player = null
    }

    override fun start() { if (ready) player?.start() }
    override fun pause() { if (ready) player?.pause() }
    override fun getDuration() = if (ready) player?.duration ?: 0 else 0
    override fun getCurrentPosition() = if (ready) player?.currentPosition ?: 0 else 0
    override fun seekTo(pos: Int) { if (ready) player?.seekTo(pos) }
    override fun isPlaying() = ready && player?.isPlaying == true
    override fun getBufferPercentage() = 0
    override fun canPause() = true
    override fun canSeekBackward() = true
    override fun canSeekForward() = true
    override fun getAudioSessionId() = player?.audioSessionId ?: 0
}
