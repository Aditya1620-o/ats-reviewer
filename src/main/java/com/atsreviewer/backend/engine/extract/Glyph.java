package com.atsreviewer.backend.engine.extract;

/**
 * One positioned character from a PDF page, independent of the PDF library.
 * Coordinates use a top-left origin: {@code y} grows downwards and is the glyph's baseline.
 */
public record Glyph(
        String text,
        float x,
        float y,
        float width,
        float height,
        float spaceWidth
) {
    public Glyph {
        text = text == null ? "" : text;
    }

    public float right() {
        return x + width;
    }

    public boolean isWhitespace() {
        return text.isBlank();
    }
}
