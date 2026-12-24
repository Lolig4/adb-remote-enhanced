package com.jcapps.adbremote.utils

import android.annotation.SuppressLint
import android.view.MotionEvent
import android.view.View
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Press/hold listener: `callback(true)` when pressed (after 150 ms hold, or as a 100 ms tap pulse
 * on quick release) and `callback(false)` on release.
 */
// obf: n (OnTouchListener), q (TimerTask), o / p (SuspendLambdas)
@SuppressLint("ClickableViewAccessibility")
fun View.setOnPressListener(callback: (Boolean) -> Unit) {
    var isClicked = false
    // Runs on the main thread like the touch events, so a release can never overtake the press.
    val press = Runnable {
        isClicked = true
        callback(true)
    }
    setOnTouchListener { _, event ->
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                removeCallbacks(press)
                postDelayed(press, 150L)
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(press)
                if (isClicked) {
                    callback(false)
                } else {
                    CoroutineScope(Dispatchers.Main).launch {
                        callback(true)
                        delay(100L)
                        callback(false)
                    }
                }
                isClicked = false
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(press)
                if (isClicked) {
                    callback(false)
                    isClicked = false
                }
            }
        }
        false
    }
}
