package me.rerere.rikkahub.data.ai.prompts

import me.rerere.rikkahub.data.model.OutlinePlot
import me.rerere.rikkahub.data.model.StoryOutline

/**
 * 大纲提案应用器与变更摘要生成（纯逻辑，便于单元测试）。
 *
 * 两条不可违背的硬保护：
 * 1. **永远保留用户手写的 [StoryOutline.coreHook]**，绝不覆盖；
 * 2. 局部补丁（[OutlineProposal.Append] / [OutlineProposal.ReplaceFrom] / [OutlineProposal.Ops]）
 *    **绝不篡改或删除已完成的情节**（下标 `< outline.completedCount`）。
 */
object OutlinePatchApplier {

    data class ApplyPreview(
        val headline: String,
        val detail: String,
        val resultingOutline: StoryOutline,
    )

    fun apply(current: StoryOutline, proposal: OutlineProposal): StoryOutline =
        preview(current, proposal).resultingOutline

    fun preview(current: StoryOutline, proposal: OutlineProposal): ApplyPreview = when (proposal) {
        is OutlineProposal.Full -> {
            val next = StoryOutline(
                coreHook = current.coreHook,
                items = proposal.plots,
                currentIndex = 0,
            )
            val headline = if (current.items.isEmpty()) {
                "新建 ${proposal.plots.size} 个情节"
            } else {
                "替换为 ${proposal.plots.size} 个情节"
            }
            val detail = if (current.items.isEmpty()) {
                "将作为本阶段大纲写入（核心梗保持不变）"
            } else {
                "将覆盖现有 ${current.items.size} 个情节并从第 1 情节开始（核心梗保持不变）"
            }
            ApplyPreview(headline = headline, detail = detail, resultingOutline = next)
        }

        is OutlineProposal.Append -> {
            val merged = current.items + proposal.plots
            val nextIndex = if (current.items.isEmpty()) 0 else current.activeIndex
            val next = current.copy(items = merged, currentIndex = nextIndex)
            val headline = "末尾追加 ${proposal.plots.size} 个新情节"
            val detail = if (current.items.isEmpty()) {
                "将新增 ${proposal.plots.size} 个情节"
            } else {
                "保留原有 ${current.items.size} 个情节与当前进度，追加到末尾"
            }
            ApplyPreview(headline = headline, detail = detail, resultingOutline = next)
        }

        is OutlineProposal.ReplaceFrom -> {
            val protectedCount = current.completedCount
            val requestedIndex = (proposal.fromOneBased - 1).coerceIn(0, current.items.size)
            val safeStart = maxOf(requestedIndex, protectedCount)
            val kept = current.items.take(safeStart)
            val merged = kept + proposal.plots
            val nextIndex = when {
                merged.isEmpty() -> 0
                current.items.isEmpty() -> 0
                else -> current.activeIndex.coerceIn(0, merged.lastIndex)
            }
            val next = current.copy(items = merged, currentIndex = nextIndex)
            val headline = "从第 ${safeStart + 1} 情节起重排（${proposal.plots.size} 个）"
            val detail = buildString {
                if (kept.isNotEmpty()) append("保留前 ${kept.size} 个情节不动")
                else append("从第 1 情节起写入")
                if (requestedIndex < protectedCount) {
                    append("（已自动保护前 $protectedCount 个已完成情节）")
                }
            }
            ApplyPreview(headline = headline, detail = detail, resultingOutline = next)
        }

        is OutlineProposal.Ops -> applyOps(current, proposal.ops)
    }

    private fun applyOps(current: StoryOutline, ops: List<OutlinePatchOp>): ApplyPreview {
        val protectedCount = current.completedCount
        val originals = current.items

        val updatedByIndex = mutableMapOf<Int, OutlinePlot>()
        val removedIndices = mutableSetOf<Int>()
        val insertedAfter = mutableMapOf<Int, MutableList<OutlinePlot>>()
        var skippedProtected = 0

        for (op in ops) {
            when (op) {
                is OutlinePatchOp.Update -> {
                    val idx = op.targetOneBased - 1
                    if (idx !in originals.indices) continue
                    if (idx < protectedCount) {
                        skippedProtected++
                    } else {
                        val oldId = originals[idx].id
                        updatedByIndex[idx] = op.plot.copy(id = oldId)
                    }
                }
                is OutlinePatchOp.Remove -> {
                    val idx = op.targetOneBased - 1
                    if (idx !in originals.indices) continue
                    if (idx < protectedCount) {
                        skippedProtected++
                    } else {
                        removedIndices += idx
                        updatedByIndex.remove(idx)
                    }
                }
                is OutlinePatchOp.InsertAfter -> {
                    // 插入位置不能落在已完成情节内部（最早只能插在所有已完成情节之后）
                    val rawIdx = op.afterOneBased - 1
                    val clampedAfter = when {
                        originals.isEmpty() -> -1
                        rawIdx < protectedCount - 1 -> {
                            skippedProtected++
                            protectedCount - 1
                        }
                        else -> rawIdx.coerceIn(-1, originals.lastIndex)
                    }
                    insertedAfter.getOrPut(clampedAfter) { mutableListOf() }.addAll(op.plots)
                }
            }
        }

        val merged = mutableListOf<OutlinePlot>()
        insertedAfter[-1]?.let { merged += it }
        originals.forEachIndexed { index, item ->
            if (index !in removedIndices) {
                merged += (updatedByIndex[index] ?: item)
            }
            insertedAfter[index]?.let { merged += it }
        }

        val nextIndex = when {
            merged.isEmpty() -> 0
            originals.isEmpty() -> 0
            else -> current.activeIndex.coerceIn(0, merged.lastIndex)
        }
        val next = current.copy(items = merged, currentIndex = nextIndex)

        val insertedCount = insertedAfter.values.sumOf { it.size }
        val parts = buildList {
            if (updatedByIndex.isNotEmpty()) add("修改 ${updatedByIndex.size} 个")
            if (insertedCount > 0) add("新增 $insertedCount 个")
            if (removedIndices.isNotEmpty()) add("删除 ${removedIndices.size} 个")
        }
        val headline = if (parts.isEmpty()) "无有效未写情节变更" else "局部调整：${parts.joinToString(" · ")}"
        val detail = if (skippedProtected > 0) {
            "已自动跳过 $skippedProtected 处涉及已完成情节的操作"
        } else {
            "已完成情节与核心梗保持不变"
        }
        return ApplyPreview(headline = headline, detail = detail, resultingOutline = next)
    }
}
