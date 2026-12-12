package com.wumin.merminal.view

import android.view.KeyEvent
import android.view.MotionEvent
import com.wumin.merminal.core.TerminalSession

interface TerminalViewClient {
    /**
     * Callback function on scale events according to [ScaleGestureDetector.getScaleFactor].
     */
    fun onScale(scale: Float): Float

    /**
     * On a single tap on the terminal if terminal mouse reporting not enabled.
     */
    fun onSingleTapUp(e: MotionEvent?)
    fun shouldBackButtonBeMappedToEscape(): Boolean
    fun copyModeChanged(copyMode: Boolean)
    fun onKeyDown(keyCode: Int, e: KeyEvent?, session: TerminalSession?): Boolean
    fun onKeyUp(keyCode: Int, e: KeyEvent?): Boolean
    fun readControlKey(): Boolean
    fun readAltKey(): Boolean
    fun onCodePoint(codePoint: Int, ctrlDown: Boolean, session: TerminalSession?): Boolean
    fun onLongPress(event: MotionEvent?): Boolean
}
