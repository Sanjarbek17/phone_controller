package com.example.screen_controller

import android.content.Context
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import io.flutter.plugin.common.StandardMessageCodec
import io.flutter.plugin.platform.PlatformView
import io.flutter.plugin.platform.PlatformViewFactory

/**
 * A [SurfaceView] embedded in the Flutter UI. Its [android.view.Surface] is handed to
 * [StreamSession] so the H.264 decoder can render decoded frames directly onto it.
 */
class StreamPlatformView(context: Context) : PlatformView, SurfaceHolder.Callback {

    private val surfaceView = SurfaceView(context).apply {
        holder.addCallback(this@StreamPlatformView)
    }

    override fun getView(): View = surfaceView

    override fun surfaceCreated(holder: SurfaceHolder) {
        StreamSession.setSurface(holder.surface)
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        StreamSession.setSurface(holder.surface)
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        StreamSession.clearSurface()
    }

    override fun dispose() {
        surfaceView.holder.removeCallback(this)
    }
}

class StreamPlatformViewFactory : PlatformViewFactory(StandardMessageCodec.INSTANCE) {
    override fun create(context: Context, viewId: Int, args: Any?): PlatformView {
        return StreamPlatformView(context)
    }
}
