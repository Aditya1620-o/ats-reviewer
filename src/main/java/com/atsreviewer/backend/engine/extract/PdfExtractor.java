package com.atsreviewer.backend.engine.extract;

import com.atsreviewer.backend.engine.model.ParsedResume;
import com.atsreviewer.backend.engine.model.TextBlock;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

public final class PdfExtractor {
    /** Pages with fewer visible characters than this are treated as scanned images. */
    private static final int MIN_TEXT_CHARACTERS_PER_PAGE = 20;

    public ParsedResume extract(byte[] pdfBytes) throws IOException {
        if (pdfBytes == null || pdfBytes.length == 0) {
            throw new IllegalArgumentException("PDF bytes cannot be empty");
        }

        List<TextBlock> blocks = new ArrayList<>();
        List<String> warnings = new ArrayList<>();

        try (PDDocument document = Loader.loadPDF(pdfBytes)) {
            for (int pageNumber = 1; pageNumber <= document.getNumberOfPages(); pageNumber++) {
                PositionedTextStripper stripper = new PositionedTextStripper();
                stripper.setStartPage(pageNumber);
                stripper.setEndPage(pageNumber);
                stripper.getText(document);

                long visibleCharacters = stripper.glyphs.stream()
                        .filter(glyph -> !glyph.isWhitespace())
                        .count();
                if (visibleCharacters < MIN_TEXT_CHARACTERS_PER_PAGE) {
                    warnings.add("IMAGE_ONLY_PAGE:" + pageNumber);
                    if (visibleCharacters == 0) {
                        continue;
                    }
                }

                PDPage page = document.getPage(pageNumber - 1);
                float pageWidth = page.getMediaBox() == null ? 0 : page.getMediaBox().getWidth();
                PageLayout.Result layout = PageLayout.analyze(stripper.glyphs, pageNumber, pageWidth);
                if (layout.twoColumn()) {
                    warnings.add("TWO_COLUMN_LAYOUT:" + pageNumber);
                }
                blocks.addAll(layout.blocks());
            }
        }

        if (blocks.isEmpty()) {
            warnings.add("NO_TEXT_EXTRACTED");
        }
        return new ParsedResume(blocks, SectionDetector.group(blocks), List.copyOf(warnings));
    }

    private static final class PositionedTextStripper extends PDFTextStripper {
        private final List<Glyph> glyphs = new ArrayList<>();

        PositionedTextStripper() throws IOException {
            super();
        }

        @Override
        protected void processTextPosition(TextPosition text) {
            // PDFBox measures y from the top of the page, so smaller values are higher up.
            glyphs.add(new Glyph(
                    text.getUnicode(),
                    text.getXDirAdj(),
                    text.getYDirAdj(),
                    text.getWidthDirAdj(),
                    text.getHeightDir(),
                    text.getWidthOfSpace()));
        }
    }
}
