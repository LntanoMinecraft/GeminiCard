package com.example

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.webkit.WebView
import java.lang.ref.WeakReference

class GeminiCardApp : Application() {

  override fun onCreate() {
    // Must be called before any WebView instance is created to allow full-document bitmap drawing.
    WebView.enableSlowWholeDocumentDraw()
    super.onCreate()

    registerActivityLifecycleCallbacks(
      object : ActivityLifecycleCallbacks {
        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
          currentActivityRef = WeakReference(activity)
        }

        override fun onActivityStarted(activity: Activity) {
          currentActivityRef = WeakReference(activity)
        }

        override fun onActivityResumed(activity: Activity) {
          currentActivityRef = WeakReference(activity)
        }

        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivityStopped(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

        override fun onActivityDestroyed(activity: Activity) {
          if (currentActivityRef.get() === activity) {
            currentActivityRef.clear()
          }
        }
      }
    )
  }

  companion object {
    @Volatile
    private var currentActivityRef: WeakReference<Activity> = WeakReference(null)

    fun currentActivity(): Activity? = currentActivityRef.get()
  }
}
