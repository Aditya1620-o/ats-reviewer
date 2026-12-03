package com.atsreviewer.backend.engine.extract;

import com.atsreviewer.backend.engine.model.Section;
import com.atsreviewer.backend.engine.model.TextBlock;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class PageLayoutTest {
    private static final float PAGE_WIDTH = 612f;
    private static final float CHAR_WIDTH = 5f;

    @Test
    void readsLinesTopToBottomAndSeparatesWordsWithoutSpaceGlyphs() {
        List<Glyph> glyphs = new ArrayList<>();
        // Added bottom line first to prove the order comes from positions, not input order.
        glyphs.addAll(words(50, 140, "Docker and AWS"));
        glyphs.addAll(words(50, 120, "SKILLS"));
        glyphs.addAll(words(50, 100, "Built Java services"));
        glyphs.addAll(words(50, 80, "EXPERIENCE"));

        PageLayout.Result result = PageLayout.analyze(glyphs, 1, PAGE_WIDTH);

        assertThat(result.twoColumn()).isFalse();
        assertThat(result.blocks()).extracting(TextBlock::text)
                .containsExactly("EXPERIENCE", "Built Java services", "SKILLS", "Docker and AWS");
        Map<Section, String> sections = SectionDetector.group(result.blocks());
        assertThat(sections.get(Section.EXPERIENCE)).isEqualTo("Built Java services");
        assertThat(sections.get(Section.SKILLS)).isEqualTo("Docker and AWS");
    }

    @Test
    void keepsRightAlignedDatesOnTheirLineInSingleColumnLayouts() {
        List<Glyph> glyphs = new ArrayList<>();
        float y = 80;
        for (int index = 0; index < 8; index++) {
            glyphs.addAll(words(50, y, "Intern at Company " + index));
            glyphs.addAll(rightAligned(562, y, "Jun 2023 - Aug 2023"));
            y += 20;
            glyphs.addAll(words(50, y, "Built REST APIs with Spring Boot"));
            y += 20;
        }

        PageLayout.Result result = PageLayout.analyze(glyphs, 1, PAGE_WIDTH);

        assertThat(result.twoColumn()).isFalse();
        assertThat(result.blocks().getFirst().text()).isEqualTo("Intern at Company 0 Jun 2023 - Aug 2023");
    }

    @Test
    void readsTwoColumnPagesOneColumnAtATime() {
        List<String> left = List.of("SKILLS", "Python", "Docker", "Kubernetes", "Terraform", "Linux", "Git");
        List<String> right = List.of("EXPERIENCE", "DevOps Intern at CloudCo",
                "Automated CI pipelines with Jenkins", "Wrote Ansible playbooks",
                "PROJECTS", "Provisioned AWS with Terraform", "Grafana dashboards for services");
        List<Glyph> glyphs = new ArrayList<>();
        float y = 80;
        for (int index = 0; index < left.size(); index++) {
            glyphs.addAll(words(40, y, left.get(index)));
            glyphs.addAll(words(240, y, right.get(index)));
            y += 18;
        }

        PageLayout.Result result = PageLayout.analyze(glyphs, 1, PAGE_WIDTH);

        assertThat(result.twoColumn()).isTrue();
        assertThat(result.blocks()).extracting(TextBlock::text)
                .startsWith("SKILLS", "Python", "Docker")
                .contains("EXPERIENCE", "Automated CI pipelines with Jenkins");
        Map<Section, String> sections = SectionDetector.group(result.blocks());
        assertThat(sections.get(Section.SKILLS)).contains("Kubernetes").doesNotContain("Jenkins");
        assertThat(sections.get(Section.EXPERIENCE)).contains("Jenkins");
        assertThat(sections.get(Section.PROJECTS)).contains("Terraform");
    }

    private static List<Glyph> words(float x, float baseline, String text) {
        List<Glyph> glyphs = new ArrayList<>();
        float cursor = x;
        for (char character : text.toCharArray()) {
            if (character == ' ') {
                cursor += CHAR_WIDTH * 0.6f;
                continue;
            }
            glyphs.add(new Glyph(String.valueOf(character), cursor, baseline, CHAR_WIDTH, 10f, 2.8f));
            cursor += CHAR_WIDTH;
        }
        return glyphs;
    }

    private static List<Glyph> rightAligned(float rightEdge, float baseline, String text) {
        float width = 0;
        for (char character : text.toCharArray()) {
            width += character == ' ' ? CHAR_WIDTH * 0.6f : CHAR_WIDTH;
        }
        return words(rightEdge - width, baseline, text);
    }
}
