package com.memi.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.memi.ui.theme.MemiDimens
import kotlin.math.abs

/**
 * 双栏等高瀑布流。
 *
 * 为什么不用 [androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid]：
 * 它按"当前最矮的一列"往下放，规则是对的，但只能在**整张卡**这个粒度上分配——
 * 卡片高低差很大时，两栏底部仍会差出接近一张卡的高度；条目只剩两三条时更是无从平衡。
 *
 * 这里先把每张卡按栏宽实量一遍，再按"谁矮放谁"分配，
 * 两栏底部就能对齐到"最矮那一列 + 一张卡"以内，视觉上基本平齐。
 *
 * 代价是失去懒加载：所有卡片都会被组合。记忆页本来就是一屏能扫完的量，
 * 而且改造前也是 `Column(verticalScroll)` + `forEach`，不算退步。
 */
@Composable
fun BalancedColumns(
    count: Int,
    modifier: Modifier = Modifier,
    horizontalGap: Dp = MemiDimens.SectionGap,
    verticalGap: Dp = 12.dp,
    itemContent: @Composable (index: Int) -> Unit,
) {
    Layout(
        content = { repeat(count) { index -> itemContent(index) } },
        modifier = modifier,
    ) { measurables, constraints ->
        val hGap = horizontalGap.roundToPx()
        val vGap = verticalGap.roundToPx()
        val width = constraints.maxWidth
        val columnWidth = ((width - hGap) / 2).coerceAtLeast(1)
        // 宽度锁死到栏宽，卡片自己不用再操心 fillMaxWidth 会不会撑出栏。
        val itemConstraints = Constraints.fixedWidth(columnWidth)

        val placeables = measurables.map { it.measure(itemConstraints) }

        // 谁矮放谁：按原顺序过一遍，每张卡进当前更矮的那一栏。
        // 顺序不变、只换列，扫读时"越往下越旧"的感觉还在。
        val lanes = Array(2) { mutableListOf<Int>() }
        val used = IntArray(2)
        placeables.forEachIndexed { index, placeable ->
            val lane = if (used[0] <= used[1]) 0 else 1
            lanes[lane] += index
            used[lane] += placeable.height + vGap
        }

        // used 里每栏末尾都多算了一个间距，最后统一扣掉。
        val contentHeight = if (count == 0) 0 else maxOf(used[0], used[1]) - vGap

        layout(width, contentHeight.coerceAtLeast(0)) {
            lanes.forEachIndexed { lane, indices ->
                var y = 0
                indices.forEach { index ->
                    placeables[index].placeRelative(lane * (columnWidth + hGap), y)
                    y += placeables[index].height + vGap
                }
            }
        }
    }
}

/**
 * 顺序双栏：按原顺序把内容分成前后两段，切点选在"两栏高度最接近"的那一处。
 *
 * 和 [BalancedColumns] 的分工：
 * - 卡片列表没有顺序语义，用 [BalancedColumns]，谁矮放谁，两栏底部最平；
 * - 人格页、设置页的区块有分组语义（她是怎样的人 / 她怎么说话），
 *   打乱顺序会把「模型接入」挪到右边、分组就散了。这里不动顺序，
 *   只在第 k 块后面下刀，让前后两段的总高度最接近。
 *
 * 高度是实量出来的，不是按块数平均分——所以"左四右六"这种固定分法换掉之后，
 * 两栏底部自然就齐了，而读起来仍然是"从上到下、从左到右"。
 */
@Composable
fun BalancedSplit(
    count: Int,
    modifier: Modifier = Modifier,
    horizontalGap: Dp = MemiDimens.SectionGap,
    verticalGap: Dp = MemiDimens.SectionGap,
    itemContent: @Composable (index: Int) -> Unit,
) {
    Layout(
        content = { repeat(count) { index -> itemContent(index) } },
        modifier = modifier,
    ) { measurables, constraints ->
        val hGap = horizontalGap.roundToPx()
        val vGap = verticalGap.roundToPx()
        val width = constraints.maxWidth
        val columnWidth = ((width - hGap) / 2).coerceAtLeast(1)
        val placeables = measurables.map { it.measure(Constraints.fixedWidth(columnWidth)) }
        if (placeables.isEmpty()) {
            layout(width, 0) {}
        } else {
            fun columnHeight(from: Int, until: Int): Int {
                if (from >= until) return 0
                var total = 0
                for (index in from until until) total += placeables[index].height
                return total + vGap * (until - from - 1)
            }

            // 只有一块时不切；否则在 1..n-1 里找高度差最小的切点。
            // n 通常不到十块，逐个试的代价可以忽略。
            val cut = if (placeables.size == 1) {
                1
            } else {
                var bestCut = 1
                var bestDiff = Int.MAX_VALUE
                for (k in 1 until placeables.size) {
                    val diff = abs(columnHeight(0, k) - columnHeight(k, placeables.size))
                    if (diff < bestDiff) {
                        bestDiff = diff
                        bestCut = k
                    }
                }
                bestCut
            }

            val contentHeight = maxOf(columnHeight(0, cut), columnHeight(cut, placeables.size))
            layout(width, contentHeight) {
                var y = 0
                for (index in 0 until cut) {
                    placeables[index].placeRelative(0, y)
                    y += placeables[index].height + vGap
                }
                y = 0
                for (index in cut until placeables.size) {
                    placeables[index].placeRelative(columnWidth + hGap, y)
                    y += placeables[index].height + vGap
                }
            }
        }
    }
}
