package com.example

import android.app.Application
import android.webkit.WebView

class GeminiCardApp : Application() {
  override fun onCreate() {
    // Must be called before any WebView instance is created to allow full-document bitmap drawing.
    WebView.enableSlowWholeDocumentDraw()
    super.onCreate()
  }
}
