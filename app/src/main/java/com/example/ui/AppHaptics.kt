package com.example.ui

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalView

/**
 * Standard, restrained native haptic feedback wrapper backed strictly by
 * [View.performHapticFeedback] and [HapticFeedbackConstants].
 *
 * Never uses Vibrator directly, never requests VIBRATE permission, and never passes
 * deprecated FLAG_IGNORE_GLOBAL_SETTING so Android system-level touch haptic settings
 * are always respected.
 */
class AppHaptics(
  private val view: View?,
  private val enabled: Boolean,
) {
  /**
   * Light selection tick: floating pill tabs, workbench chips, theme presets,
   * 7-color palette swatches, and sentence selection items.
   */
  fun tick() {
    if (!enabled) return
    val constant = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
      HapticFeedbackConstants.SEGMENT_FREQUENT_TICK
    } else {
      HapticFeedbackConstants.CLOCK_TICK
    }
    perform(constant)
  }

  /**
   * Switch toggle feedback: Style & Preferences switches and turn/prompt toggles.
   */
  fun toggle(checked: Boolean, force: Boolean = false) {
    if (!enabled && !force) return
    val constant = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
      if (checked) {
        HapticFeedbackConstants.TOGGLE_ON
      } else {
        HapticFeedbackConstants.TOGGLE_OFF
      }
    } else {
      HapticFeedbackConstants.CONTEXT_CLICK
    }
    perform(constant)
  }

  /**
   * Action confirmation click: WebView tap-to-clip hide/restore, omission bar restore,
   * truncate before/after, undo, and primary toolbar actions.
   */
  fun click() {
    if (!enabled) return
    perform(HapticFeedbackConstants.CONTEXT_CLICK)
  }

  /**
   * Task success confirmation: gallery save succeeded, share link extracted, or export shared.
   */
  fun confirm() {
    if (!enabled) return
    val constant = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      HapticFeedbackConstants.CONFIRM
    } else {
      HapticFeedbackConstants.VIRTUAL_KEY
    }
    perform(constant)
  }

  /**
   * Rejection / error feedback: share link extraction failed, empty clipboard, or export error.
   */
  fun reject() {
    if (!enabled) return
    val constant = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      HapticFeedbackConstants.REJECT
    } else {
      HapticFeedbackConstants.LONG_PRESS
    }
    perform(constant)
  }

  /**
   * Dispatches a semantic haptic type invoked from WebView JavaScript via CardHtmlBridge.
   */
  fun dispatch(type: String) {
    when (type.lowercase()) {
      "tick" -> tick()
      "toggle_on" -> toggle(checked = true)
      "toggle_off" -> toggle(checked = false)
      "confirm" -> confirm()
      "reject" -> reject()
      "click" -> click()
      else -> click()
    }
  }

  private fun perform(constant: Int) {
    view?.performHapticFeedback(constant)
  }
}

val LocalAppHaptics = staticCompositionLocalOf {
  AppHaptics(view = null, enabled = false)
}

@Composable
fun rememberAppHaptics(enabled: Boolean): AppHaptics {
  val view = LocalView.current
  return remember(view, enabled) {
    AppHaptics(view = view, enabled = enabled)
  }
}
