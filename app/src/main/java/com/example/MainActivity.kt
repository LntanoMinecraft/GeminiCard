package com.example

import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.AppNavShell
import com.example.ui.theme.GeminiCardTheme
import com.example.viewmodel.WorkbenchViewModel

class MainActivity : ComponentActivity() {

  private val viewModel: WorkbenchViewModel by viewModels()

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    handleShareIntent(intent)

    setContent {
      val uiState by viewModel.uiState.collectAsStateWithLifecycle()
      GeminiCardTheme(
        themeMode = uiState.config.themeMode,
        dynamicColor = uiState.config.useDynamicColor,
        customSeedHex = uiState.config.customSeedHex,
      ) {
        AppNavShell(
          viewModel = viewModel,
          onLanguageApplied = {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
              recreate()
            }
          },
        )
      }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    handleShareIntent(intent)
  }

  private fun handleShareIntent(intent: Intent?) {
    if (intent == null) return
    if (intent.getBooleanExtra(EXTRA_SHARE_CONSUMED, false)) return
    if (intent.action != Intent.ACTION_SEND) return
    if (intent.type?.startsWith("text/") != true) return

    val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
    val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)
      ?.takeIf { it.isNotBlank() }
      ?: getString(R.string.default_doc_title)

    // Consume immediately so screen rotation or returning from Recents won't re-trigger parsing
    intent.removeExtra(Intent.EXTRA_TEXT)
    intent.removeExtra(Intent.EXTRA_SUBJECT)
    intent.putExtra(EXTRA_SHARE_CONSUMED, true)
    intent.action = Intent.ACTION_MAIN

    if (sharedText.isEmpty()) return
    viewModel.handleIncomingSharedText(sharedText, defaultTitle = subject)
  }

  companion object {
    private const val EXTRA_SHARE_CONSUMED = "com.lntano.geminicard.EXTRA_SHARE_CONSUMED"
  }
}
