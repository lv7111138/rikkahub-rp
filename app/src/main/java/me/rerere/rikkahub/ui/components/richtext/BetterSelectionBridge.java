package me.rerere.rikkahub.ui.components.richtext;

import android.text.StaticLayout;
import androidx.annotation.Nullable;
import androidx.compose.runtime.CompositionLocal;
import kotlin.ranges.IntRange;
import me.rerere.bettertext.text.SelectableText;
import me.rerere.bettertext.text.Selection;
import me.rerere.bettertext.text.SelectionKt;
import me.rerere.bettertext.text.SelectionPoint;
import me.rerere.bettertext.text.SelectionRegistry;

/**
 * 本项目：直连 BetterText 的模块内选择注册表（Kotlin internal 类在字节码层为 public，
 * 通过 Java 桥接直接静态调用，无反射开销且 R8 可自动追踪）。
 */
final class BetterSelectionBridge {
    private BetterSelectionBridge() {}

    static final class Snapshot {
        final Object rawSelection;
        final Object startText;
        final int startOffset;
        final Object endText;
        final int endOffset;

        Snapshot(Object rawSelection, Object startText, int startOffset, Object endText, int endOffset) {
            this.rawSelection = rawSelection;
            this.startText = startText;
            this.startOffset = startOffset;
            this.endText = endText;
            this.endOffset = endOffset;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof Snapshot)) return false;
            Snapshot other = (Snapshot) o;
            return rawSelection == other.rawSelection
                && startText == other.startText
                && startOffset == other.startOffset
                && endText == other.endText
                && endOffset == other.endOffset;
        }

        @Override
        public int hashCode() {
            int result = System.identityHashCode(rawSelection);
            result = 31 * result + System.identityHashCode(startText);
            result = 31 * result + startOffset;
            result = 31 * result + System.identityHashCode(endText);
            result = 31 * result + endOffset;
            return result;
        }
    }

    @SuppressWarnings("unchecked")
    static CompositionLocal<Object> localRegistry() {
        return (CompositionLocal<Object>) (CompositionLocal<?>) SelectionKt.getLocalSelectionRegistry();
    }

    @Nullable
    static Snapshot readSelection(Object registryObj) {
        if (!(registryObj instanceof SelectionRegistry)) return null;
        Selection selection = ((SelectionRegistry) registryObj).getSelection();
        if (selection == null) return null;
        SelectionPoint start = selection.getStart();
        SelectionPoint end = selection.getEnd();
        return new Snapshot(
            selection,
            start.getText(),
            start.getOffset(),
            end.getText(),
            end.getOffset()
        );
    }

    static boolean isAllSelected(Object registryObj) {
        if (!(registryObj instanceof SelectionRegistry)) return false;
        return ((SelectionRegistry) registryObj).isAllSelected();
    }

    @Nullable
    static CharSequence layoutTextOf(Object selectableObj) {
        if (!(selectableObj instanceof SelectableText)) return null;
        StaticLayout layout = ((SelectableText) selectableObj).getLayout();
        return layout != null ? layout.getText() : null;
    }

    @Nullable
    static ClauseSpan snapRange(Object selectableObj, int start, int end) {
        if (!(selectableObj instanceof SelectableText)) return null;
        IntRange snapped = ((SelectableText) selectableObj).snap(start, end);
        if (snapped.isEmpty()) return null;
        return new ClauseSpan(snapped.getFirst(), snapped.getLast() + 1);
    }

    static void setSingleTextSelection(Object registryObj, Object selectableObj, int start, int end) {
        if (!(registryObj instanceof SelectionRegistry) || !(selectableObj instanceof SelectableText)) return;
        SelectableText selectable = (SelectableText) selectableObj;
        Selection updated = new Selection(
            new SelectionPoint(selectable, start),
            new SelectionPoint(selectable, end)
        );
        ((SelectionRegistry) registryObj).setSelection(updated);
    }
}
