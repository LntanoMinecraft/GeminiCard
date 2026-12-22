package com.example

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.model.ExportConfig
import com.example.renderer.CardHtmlBridge
import com.example.viewmodel.WorkbenchViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  @Test
  fun `read string from context`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertEquals("GeminiCard", appName)
  }

  @Test
  fun `viewModel updates title with undo redo and preserves originalTitle`() {
    val app = ApplicationProvider.getApplicationContext<Application>()
    val vm = WorkbenchViewModel(app)
    val initialDoc = vm.uiState.value.document
    val initialOriginal = initialDoc.originalTitle

    // 1. 自定义标题纳入撤销栈并保留原始标题
    vm.updateDocumentTitle("  组合数与中文公式笔记  ", hideTitle = false)
    assertEquals("组合数与中文公式笔记", vm.uiState.value.document.title)
    assertEquals("组合数与中文公式笔记", vm.uiState.value.document.effectiveTitle)
    assertEquals(initialOriginal, vm.uiState.value.document.originalTitle)
    assertTrue(vm.uiState.value.canUndo)

    // 2. 开启隐藏卡片标题：保留文字但生效标题为空
    vm.updateDocumentTitle("组合数与中文公式笔记", hideTitle = true)
    assertTrue(vm.uiState.value.document.hideTitle)
    assertEquals("", vm.uiState.value.document.effectiveTitle)

    // 3. 补录提问时不得覆盖用户已自定义/隐藏的标题
    vm.prependUserTurn("补录一条测试提问")
    assertTrue(vm.uiState.value.document.hideTitle)
    assertEquals("组合数与中文公式笔记", vm.uiState.value.document.title)

    // 4. 连续撤销恢复隐藏状态与原标题
    vm.undo() // 撤销补录提问
    vm.undo() // 撤销隐藏开关
    assertFalse(vm.uiState.value.document.hideTitle)
    assertEquals("组合数与中文公式笔记", vm.uiState.value.document.effectiveTitle)
    vm.undo() // 撤销改名
    assertEquals(initialOriginal, vm.uiState.value.document.title)

    // 5. 重做恢复自定义标题
    vm.redo()
    assertEquals("组合数与中文公式笔记", vm.uiState.value.document.title)
  }

  @Test
  fun `cardHtmlBridge omits title when hidden or blank and serves all KaTeX woff2 fonts`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val labels = CardHtmlBridge.RenderLabels("提问", "回复", "省略 {count} 段", "空")
    val app = context as Application
    val vm = WorkbenchViewModel(app)

    vm.updateDocumentTitle("自定义标题", hideTitle = true)
    val hiddenPayload = CardHtmlBridge.buildRenderPayloadJson(
      context = context,
      document = vm.uiState.value.document,
      config = ExportConfig(),
      isDarkCanvas = false,
      tapClipMode = false,
      labels = labels,
    )
    assertTrue(hiddenPayload.contains("\"title\":\"\""))

    // 校验 katex.min.css 仅引用 .woff2 且全部存在于 assets/vendor/fonts/ 中（零 404）
    val katexCss = context.assets.open("vendor/katex.min.css").bufferedReader().use { it.readText() }
    assertFalse("katex.min.css must not reference .woff", katexCss.contains(".woff)"))
    assertFalse("katex.min.css must not reference .ttf", katexCss.contains(".ttf)"))
    val fontRefs = Regex("""url\(([^)]+)\)""").findAll(katexCss).map { it.groupValues[1].trim('"', '\'') }.toList()
    assertEquals(20, fontRefs.size)
    for (ref in fontRefs) {
      assertTrue("Expected fonts/*.woff2, got $ref", ref.startsWith("fonts/") && ref.endsWith(".woff2"))
      val byteCount = context.assets.open("vendor/$ref").use { it.readBytes().size }
      assertTrue("Font asset vendor/$ref must be non-empty", byteCount > 1000)
    }
  }
}
