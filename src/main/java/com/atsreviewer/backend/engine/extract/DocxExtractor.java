package com.atsreviewer.backend.engine.extract;

import com.atsreviewer.backend.engine.model.ParsedResume;
import com.atsreviewer.backend.engine.model.TextBlock;
import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

public final class DocxExtractor {
    private static final int MAX_TABLE_DEPTH = 5;

    public ParsedResume extract(byte[] docxBytes) throws IOException {
        if (docxBytes == null || docxBytes.length == 0) {
            throw new IllegalArgumentException("DOCX bytes cannot be empty");
        }

        List<TextBlock> blocks = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        try (XWPFDocument document = new XWPFDocument(new ByteArrayInputStream(docxBytes))) {
            boolean[] sawTable = {false};
            readBody(document.getBodyElements(), blocks, sawTable, 0);
            if (sawTable[0]) {
                warnings.add("TABLE_LAYOUT");
            }
            if (document.getDocument().xmlText().contains("txbxContent")) {
                // Many parsers skip text boxes entirely; their text is not read here either.
                warnings.add("TEXT_BOXES");
            }
        }

        if (blocks.isEmpty()) {
            warnings.add("NO_TEXT_EXTRACTED");
        }
        return new ParsedResume(blocks, SectionDetector.group(blocks), List.copyOf(warnings));
    }

    private void readBody(List<IBodyElement> elements, List<TextBlock> blocks, boolean[] sawTable, int depth) {
        for (IBodyElement element : elements) {
            if (element instanceof XWPFParagraph paragraph) {
                addParagraph(paragraph, blocks);
            } else if (element instanceof XWPFTable table && depth < MAX_TABLE_DEPTH) {
                sawTable[0] = true;
                for (XWPFTableRow row : table.getRows()) {
                    for (XWPFTableCell cell : row.getTableCells()) {
                        readBody(cell.getBodyElements(), blocks, sawTable, depth + 1);
                    }
                }
            }
        }
    }

    private void addParagraph(XWPFParagraph paragraph, List<TextBlock> blocks) {
        String text = paragraph.getText();
        if (text == null) {
            return;
        }
        // Soft line breaks and tabs inside one paragraph still separate distinct lines of text.
        for (String line : text.split("[\\r\\n\\u000B]+")) {
            String trimmed = line.replace('\t', ' ').trim();
            if (!trimmed.isEmpty()) {
                blocks.add(new TextBlock(trimmed, 1, 0, 0, 0, 0));
            }
        }
    }
}
