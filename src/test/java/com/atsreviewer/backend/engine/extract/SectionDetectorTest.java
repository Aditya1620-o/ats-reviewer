package com.atsreviewer.backend.engine.extract;

import com.atsreviewer.backend.engine.model.Section;
import com.atsreviewer.backend.engine.model.TextBlock;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class SectionDetectorTest {
    @Test
    void recognisesCommonHeadingVariants() {
        assertThat(SectionDetector.headingOf("WORK EXPERIENCE")).isEqualTo(Section.EXPERIENCE);
        assertThat(SectionDetector.headingOf("Internships:")).isEqualTo(Section.EXPERIENCE);
        assertThat(SectionDetector.headingOf("Academic Projects")).isEqualTo(Section.PROJECTS);
        assertThat(SectionDetector.headingOf("Skills & Tools")).isEqualTo(Section.SKILLS);
        assertThat(SectionDetector.headingOf("S K I L L S")).isEqualTo(Section.SKILLS);
        assertThat(SectionDetector.headingOf("1. Education")).isEqualTo(Section.EDUCATION);
        assertThat(SectionDetector.headingOf("Certifications")).isEqualTo(Section.OTHER);
        assertThat(SectionDetector.headingOf("Built Java services")).isNull();
    }

    @Test
    void certificationsDoNotInheritTheProjectsSection() {
        Map<Section, String> sections = SectionDetector.group(blocks(
                "Projects", "Chat app in React", "Certifications", "AWS Cloud Practitioner"));

        assertThat(sections.get(Section.PROJECTS)).isEqualTo("Chat app in React");
        assertThat(sections.get(Section.OTHER)).isEqualTo("AWS Cloud Practitioner");
    }

    @Test
    void inlineHeadingsStartASectionButNotInsideAJob() {
        Map<Section, String> sections = SectionDetector.group(blocks(
                "Skills: Java, Python",
                "Experience",
                "Intern at Acme",
                "Tools: Docker, Kubernetes",
                "Wrote Kafka consumers"));

        assertThat(sections.get(Section.SKILLS)).isEqualTo("Java, Python");
        assertThat(sections.get(Section.EXPERIENCE))
                .isEqualTo("Intern at Acme\nDocker, Kubernetes\nWrote Kafka consumers");
    }

    private static List<TextBlock> blocks(String... lines) {
        return java.util.Arrays.stream(lines)
                .map(line -> new TextBlock(line, 1, 0, 0, 0, 0))
                .toList();
    }
}
