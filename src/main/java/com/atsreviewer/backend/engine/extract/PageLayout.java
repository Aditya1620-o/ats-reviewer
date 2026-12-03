package com.atsreviewer.backend.engine.extract;

import com.atsreviewer.backend.engine.model.TextBlock;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Turns positioned glyphs from one PDF page into text blocks in reading order.
 *
 * <p>Glyphs are grouped into lines top to bottom, words are separated by their horizontal
 * gaps (many PDFs, including LaTeX output, contain no space characters), and wide gaps split a
 * line into segments. When the segments show a second column that starts at a consistent x
 * position, the page is read as two columns: the whole left column first, then the right one.
 */
public final class PageLayout {
    private static final float MIN_COLUMN_GAP = 24f;
    private static final float COLUMN_START_TOLERANCE = 12f;
    private static final int MIN_COLUMN_SEGMENTS = 6;
    private static final float MIN_RIGHT_EDGE_SPREAD = 60f;

    private PageLayout() {
    }

    public record Result(List<TextBlock> blocks, boolean twoColumn) {
        public Result {
            blocks = List.copyOf(blocks);
        }
    }

    public static Result analyze(List<Glyph> glyphs, int pageNumber, float pageWidth) {
        Objects.requireNonNull(glyphs, "glyphs cannot be null");
        List<List<Glyph>> lines = groupLines(glyphs);
        List<List<Segment>> segmentedLines = new ArrayList<>();
        for (List<Glyph> line : lines) {
            List<Segment> segments = splitLine(line);
            if (!segments.isEmpty()) {
                segmentedLines.add(segments);
            }
        }

        float width = pageWidth > 0 ? pageWidth : maxRight(segmentedLines);
        Float columnStart = findSecondColumnStart(segmentedLines, width);
        List<TextBlock> blocks = new ArrayList<>();
        if (columnStart == null) {
            for (List<Segment> line : segmentedLines) {
                blocks.add(joined(line, pageNumber));
            }
            return new Result(blocks, false);
        }

        float splitX = columnStart - COLUMN_START_TOLERANCE / 2;
        List<Segment> left = new ArrayList<>();
        List<Segment> right = new ArrayList<>();
        for (List<Segment> line : segmentedLines) {
            for (Segment segment : line) {
                (segment.x0 < splitX ? left : right).add(segment);
            }
        }
        Comparator<Segment> readingOrder = Comparator.comparingDouble((Segment s) -> s.top)
                .thenComparingDouble(s -> s.x0);
        left.sort(readingOrder);
        right.sort(readingOrder);
        left.forEach(segment -> blocks.add(segment.toBlock(pageNumber)));
        right.forEach(segment -> blocks.add(segment.toBlock(pageNumber)));
        return new Result(blocks, true);
    }

    private static List<List<Glyph>> groupLines(List<Glyph> glyphs) {
        List<Glyph> sorted = new ArrayList<>();
        for (Glyph glyph : glyphs) {
            if (glyph != null && !glyph.text().isEmpty()) {
                sorted.add(glyph);
            }
        }
        sorted.sort(Comparator.comparingDouble(Glyph::y).thenComparingDouble(Glyph::x));

        List<List<Glyph>> lines = new ArrayList<>();
        List<Glyph> current = new ArrayList<>();
        float lineY = Float.NaN;
        for (Glyph glyph : sorted) {
            float tolerance = Math.max(2f, 0.4f * Math.abs(glyph.height()));
            if (current.isEmpty() || Math.abs(glyph.y() - lineY) <= tolerance) {
                if (current.isEmpty()) {
                    lineY = glyph.y();
                }
                current.add(glyph);
            } else {
                lines.add(current);
                current = new ArrayList<>();
                current.add(glyph);
                lineY = glyph.y();
            }
        }
        if (!current.isEmpty()) {
            lines.add(current);
        }
        lines.forEach(line -> line.sort(Comparator.comparingDouble(Glyph::x)));
        return lines;
    }

    private static List<Segment> splitLine(List<Glyph> line) {
        double averageWidth = line.stream()
                .filter(glyph -> !glyph.isWhitespace() && glyph.width() > 0)
                .mapToDouble(Glyph::width)
                .average()
                .orElse(5.0);
        float columnGap = (float) Math.max(MIN_COLUMN_GAP, 3.5 * averageWidth);

        List<Segment> segments = new ArrayList<>();
        Segment current = null;
        Glyph previous = null;
        boolean pendingSpace = false;
        for (Glyph glyph : line) {
            if (glyph.isWhitespace()) {
                pendingSpace = previous != null;
                continue;
            }
            if (previous == null) {
                current = new Segment(glyph);
            } else {
                float gap = glyph.x() - previous.right();
                float wordGap = previous.spaceWidth() > 0
                        ? Math.max(0.8f, 0.5f * previous.spaceWidth())
                        : (float) Math.max(0.8, 0.3 * averageWidth);
                if (gap > columnGap) {
                    segments.add(current);
                    current = new Segment(glyph);
                } else {
                    if (pendingSpace || gap > wordGap) {
                        current.text.append(' ');
                    }
                    current.add(glyph);
                }
            }
            previous = glyph;
            pendingSpace = false;
        }
        if (current != null) {
            segments.add(current);
        }
        segments.removeIf(segment -> segment.text.toString().isBlank());
        return segments;
    }

    /**
     * Returns the x position where a second column starts, or {@code null} for a single column.
     * Right-aligned dates are ignored because their right edges line up; real column text is
     * left-aligned, so its left edges line up and its right edges vary.
     */
    private static Float findSecondColumnStart(List<List<Segment>> lines, float pageWidth) {
        if (pageWidth <= 0) {
            return null;
        }
        List<Segment> all = new ArrayList<>();
        lines.forEach(all::addAll);
        List<Segment> candidates = all.stream()
                .filter(s -> s.x0 >= 0.30f * pageWidth && s.x0 <= 0.75f * pageWidth)
                .toList();
        if (candidates.size() < MIN_COLUMN_SEGMENTS) {
            return null;
        }

        float bestStart = 0;
        int bestCount = 0;
        for (Segment candidate : candidates) {
            int count = 0;
            for (Segment other : candidates) {
                if (Math.abs(other.x0 - candidate.x0) <= COLUMN_START_TOLERANCE) {
                    count++;
                }
            }
            if (count > bestCount) {
                bestCount = count;
                bestStart = candidate.x0;
            }
        }
        if (bestCount < MIN_COLUMN_SEGMENTS) {
            return null;
        }

        float anchor = bestStart;
        List<Segment> members = candidates.stream()
                .filter(s -> Math.abs(s.x0 - anchor) <= COLUMN_START_TOLERANCE)
                .toList();
        float minRight = Float.MAX_VALUE;
        float maxRight = -Float.MAX_VALUE;
        float minStart = Float.MAX_VALUE;
        for (Segment member : members) {
            minRight = Math.min(minRight, member.x1);
            maxRight = Math.max(maxRight, member.x1);
            minStart = Math.min(minStart, member.x0);
        }
        if (maxRight - minRight < MIN_RIGHT_EDGE_SPREAD) {
            return null;
        }
        float columnStart = minStart;
        long leftSegments = all.stream()
                .filter(s -> s.x0 < columnStart - COLUMN_START_TOLERANCE)
                .count();
        return leftSegments >= MIN_COLUMN_SEGMENTS ? columnStart : null;
    }

    private static TextBlock joined(List<Segment> line, int pageNumber) {
        StringBuilder text = new StringBuilder();
        float x0 = Float.MAX_VALUE;
        float y0 = Float.MAX_VALUE;
        float x1 = -Float.MAX_VALUE;
        float y1 = -Float.MAX_VALUE;
        for (Segment segment : line) {
            if (!text.isEmpty()) {
                text.append(' ');
            }
            text.append(segment.text.toString().trim());
            x0 = Math.min(x0, segment.x0);
            y0 = Math.min(y0, segment.top);
            x1 = Math.max(x1, segment.x1);
            y1 = Math.max(y1, segment.bottom);
        }
        return new TextBlock(text.toString(), pageNumber, x0, y0, x1, y1);
    }

    private static float maxRight(List<List<Segment>> lines) {
        float max = 0;
        for (List<Segment> line : lines) {
            for (Segment segment : line) {
                max = Math.max(max, segment.x1);
            }
        }
        return max;
    }

    private static final class Segment {
        private final StringBuilder text = new StringBuilder();
        private final float x0;
        private float x1;
        private float top;
        private float bottom;

        private Segment(Glyph first) {
            this.x0 = first.x();
            this.x1 = first.right();
            this.top = first.y() - Math.abs(first.height());
            this.bottom = first.y();
            this.text.append(first.text());
        }

        private void add(Glyph glyph) {
            text.append(glyph.text());
            x1 = Math.max(x1, glyph.right());
            top = Math.min(top, glyph.y() - Math.abs(glyph.height()));
            bottom = Math.max(bottom, glyph.y());
        }

        private TextBlock toBlock(int pageNumber) {
            return new TextBlock(text.toString().trim(), pageNumber, x0, top, x1, bottom);
        }
    }
}
