package com.example.export

import com.example.model.BlockBound

data class PageSlice(
  val startY: Int,
  val endY: Int,
  val pageIndex: Int,
  val totalPages: Int,
) {
  val heightPx: Int get() = (endY - startY).coerceAtLeast(1)
}

/**
 * Greedy block-boundary pagination engine.
 * Never slices through any content block (code, math, table, or paragraph); cuts occur strictly
 * at the vertical midpoint of the gap between consecutive blocks.
 */
object SmartPaginator {

  const val DEFAULT_MAX_PAGE_HEIGHT_PX = 4000

  fun computePages(
    totalHeightPx: Int,
    blocks: List<BlockBound>,
    thresholdPx: Int,
    maxPageHeightPx: Int = DEFAULT_MAX_PAGE_HEIGHT_PX,
  ): List<PageSlice> {
    val safeTotal = totalHeightPx.coerceAtLeast(1)
    if (thresholdPx <= 0 || safeTotal <= thresholdPx) {
      return listOf(PageSlice(0, safeTotal, pageIndex = 1, totalPages = 1))
    }

    val sortedBlocks = blocks
      .filter { it.bottomPx > it.topPx }
      .sortedWith(compareBy<BlockBound> { it.topPx }.thenBy { it.bottomPx })

    // Merge vertically overlapping blocks (e.g. 2-column USER image grid items sharing a row)
    // so pagination cuts never slice through any sibling image or content block.
    val atomicSpans = mutableListOf<BlockBound>()
    for (b in sortedBlocks) {
      val clampedBottom = b.bottomPx.coerceAtMost(safeTotal)
      val clampedTop = b.topPx.coerceIn(0, clampedBottom)
      if (clampedBottom <= clampedTop) continue
      val last = atomicSpans.lastOrNull()
      if (last != null && clampedTop < last.bottomPx) {
        atomicSpans[atomicSpans.lastIndex] = last.copy(
          bottomPx = maxOf(last.bottomPx, clampedBottom)
        )
      } else {
        atomicSpans.add(BlockBound(b.id, clampedTop, clampedBottom))
      }
    }

    if (atomicSpans.isEmpty()) {
      return fallbackEqualSlices(safeTotal, maxPageHeightPx)
    }

    val rawRanges = mutableListOf<IntRange>()
    var pageStart = 0
    var prevBlock: BlockBound? = null

    for (block in atomicSpans) {
      val wouldExceed = (block.bottomPx - pageStart) > maxPageHeightPx

      if (wouldExceed && prevBlock != null && prevBlock.bottomPx > pageStart) {
        val cutY = if (block.topPx >= prevBlock.bottomPx) {
          // Exact midpoint of gap between previous atomic span and current atomic span
          (prevBlock.bottomPx + block.topPx) / 2
        } else {
          prevBlock.bottomPx
        }.coerceIn(pageStart + 1, safeTotal)

        rawRanges.add(pageStart until cutY)
        pageStart = cutY
      }
      prevBlock = block
    }

    if (pageStart < safeTotal) {
      rawRanges.add(pageStart until safeTotal)
    }

    if (rawRanges.isEmpty()) {
      return listOf(PageSlice(0, safeTotal, pageIndex = 1, totalPages = 1))
    }

    val total = rawRanges.size
    return rawRanges.mapIndexed { idx, range ->
      PageSlice(
        startY = range.first,
        endY = range.last + 1,
        pageIndex = idx + 1,
        totalPages = total,
      )
    }
  }

  private fun fallbackEqualSlices(totalHeightPx: Int, maxPageHeightPx: Int): List<PageSlice> {
    val step = maxPageHeightPx.coerceAtLeast(1000)
    val ranges = mutableListOf<IntRange>()
    var y = 0
    while (y < totalHeightPx) {
      val end = (y + step).coerceAtMost(totalHeightPx)
      ranges.add(y until end)
      y = end
    }
    return ranges.mapIndexed { idx, range ->
      PageSlice(range.first, range.last + 1, idx + 1, ranges.size)
    }
  }
}
