package com.atsreviewer.backend.engine.extract;

import com.atsreviewer.backend.engine.model.Section;
import com.atsreviewer.backend.engine.model.TextBlock;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Splits résumé text into sections by recognising common headings.
 *
 * <p>Headings that are not scored on their own (certifications, achievements, summary and so on)
 * still start a new {@link Section#OTHER} section, so the text under them is never credited to the
 * experience or projects section above. A heading may carry content after a colon, as in
 * {@code "Skills: Java, Python"}.
 */
public final class SectionDetector {
    private static final int MAX_HEADING_WORDS = 6;
    private static final Map<String, Section> HEADINGS = new HashMap<>();
    private static final Map<String, Section> COMPACT_HEADINGS = new HashMap<>();

    static {
        register(Section.EXPERIENCE, Set.of(
                "experience", "work experience", "professional experience", "relevant experience",
                "industry experience", "employment", "employment history", "work history",
                "career history", "internship", "internships", "internship experience",
                "internships and training", "training and internships", "experience and internships",
                "work experience and internships", "professional experience and internships",
                "research experience", "industrial training", "work and internships"));
        register(Section.PROJECTS, Set.of(
                "projects", "project", "personal projects", "academic projects", "key projects",
                "major projects", "technical projects", "project experience", "projects undertaken",
                "notable projects", "selected projects", "side projects", "project work",
                "academic and personal projects", "personal and academic projects", "mini projects",
                "capstone project", "final year project", "open source", "open source contributions"));
        register(Section.SKILLS, Set.of(
                "skills", "technical skills", "key skills", "core skills", "skills and tools",
                "tools and technologies", "technologies", "tech stack", "technical proficiency",
                "core competencies", "competencies", "skill set", "skillset", "areas of expertise",
                "technical expertise", "programming languages", "languages and tools",
                "languages and technologies", "skills and interests", "skills summary", "it skills",
                "computer skills", "technical skills and tools", "tools", "software skills",
                "skills and technologies", "technical summary", "frameworks and tools"));
        register(Section.EDUCATION, Set.of(
                "education", "academic background", "academics", "academic qualifications",
                "educational qualifications", "qualifications", "academic details",
                "education and qualifications", "educational background", "scholastic record",
                "academic qualification", "educational qualification", "academic profile",
                "academic education"));
        register(Section.OTHER, Set.of(
                "certifications", "certification", "certificates", "licenses and certifications",
                "certifications and courses", "courses and certifications", "achievements",
                "awards", "honors", "honours", "awards and achievements", "achievements and awards",
                "honors and awards", "accomplishments", "extracurricular activities",
                "extra curricular activities", "extracurriculars", "co curricular activities",
                "positions of responsibility", "position of responsibility", "leadership",
                "leadership and activities", "activities", "hobbies", "interests",
                "hobbies and interests", "languages", "languages known", "publications", "research",
                "volunteering", "volunteer experience", "summary", "professional summary",
                "profile", "profile summary", "career summary", "objective", "career objective",
                "about me", "declaration", "personal details", "personal information", "contact",
                "contact information", "references", "coursework", "relevant coursework",
                "training", "courses", "workshops", "seminars and workshops"));
    }

    private SectionDetector() {
    }

    private static void register(Section section, Set<String> headings) {
        headings.forEach(heading -> {
            HEADINGS.put(heading, section);
            COMPACT_HEADINGS.put(heading.replace(" ", ""), section);
        });
    }

    /** Returns the section a heading line starts, or {@code null} if the line is not a heading. */
    public static Section headingOf(String line) {
        if (line == null) {
            return null;
        }
        String lower = line.toLowerCase(Locale.ROOT).replace("&", " and ");
        String normalized = lower.replaceAll("[^a-z ]", " ").replaceAll("\\s+", " ").trim();
        if (normalized.isEmpty()) {
            return null;
        }
        // Headings drawn with letter spacing, such as "S K I L L S", come out as single letters.
        if (normalized.matches("([a-z] )+[a-z]")) {
            return COMPACT_HEADINGS.get(normalized.replace(" ", ""));
        }
        if (normalized.split(" ").length > MAX_HEADING_WORDS) {
            return null;
        }
        return HEADINGS.get(normalized);
    }

    public static Map<Section, String> group(List<TextBlock> blocks) {
        Map<Section, StringBuilder> texts = new EnumMap<>(Section.class);
        Section current = Section.OTHER;
        for (TextBlock block : blocks) {
            String text = block.text() == null ? "" : block.text().trim();
            if (text.isEmpty()) {
                continue;
            }
            Section heading = headingOf(text);
            if (heading != null) {
                current = heading;
                continue;
            }
            Section target = current;
            int colon = text.indexOf(':');
            if (colon > 0) {
                Section inlineHeading = headingOf(text.substring(0, colon));
                String rest = text.substring(colon + 1).trim();
                if (inlineHeading != null && !rest.isEmpty()) {
                    text = rest;
                    // "Tools: Docker" inside a job or project stays with that job or project.
                    if (current != Section.EXPERIENCE && current != Section.PROJECTS) {
                        current = inlineHeading;
                        target = inlineHeading;
                    }
                }
            }
            StringBuilder sectionText = texts.computeIfAbsent(target, ignored -> new StringBuilder());
            if (!sectionText.isEmpty()) {
                sectionText.append('\n');
            }
            sectionText.append(text);
        }

        Map<Section, String> sections = new EnumMap<>(Section.class);
        texts.forEach((section, text) -> sections.put(section, text.toString()));
        return sections;
    }
}
