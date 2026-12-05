package net.seilent.funecomp

import android.app.Activity
import android.graphics.Matrix
import android.view.KeyEvent
import android.view.KeyboardShortcutGroup
import android.view.Menu
import android.view.MotionEvent
import android.view.Window
import android.view.WindowInsets
import net.seilent.funekit.kit.stack.InputGate

internal fun gated(cb: Window.Callback, gate: InputGate): Window.Callback = object : Window.Callback by cb {
    override fun dispatchTouchEvent(event: MotionEvent): Boolean = gate.touch(event) { cb.dispatchTouchEvent(it) }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean = gate.touch(event) { cb.dispatchGenericMotionEvent(it) }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean = gate.key(event) { cb.dispatchKeyEvent(it) }

    override fun onProvideKeyboardShortcuts(data: MutableList<KeyboardShortcutGroup>, menu: Menu?, deviceId: Int) = cb.onProvideKeyboardShortcuts(data, menu, deviceId)

    override fun onPointerCaptureChanged(hasCapture: Boolean) = cb.onPointerCaptureChanged(hasCapture)
}

internal fun windowCarry(left: Int, top: Int, m: Matrix?): Matrix? = m?.let {
    Matrix(it).apply {
        preTranslate(-left.toFloat(), -top.toFloat())
        postTranslate(left.toFloat(), top.toFloat())
    }
}

internal fun Activity.statusBar(): Int = windowManager.currentWindowMetrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()).top
