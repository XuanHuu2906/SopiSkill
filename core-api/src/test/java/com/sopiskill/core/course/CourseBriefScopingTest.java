package com.sopiskill.core.course;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CourseBriefScopingTest {

    @Test
    @SuppressWarnings("unchecked")
    void scopesBriefSectionsToSelectedAnchors() {
        Map<String, Object> brief = Map.of(
                "what", "Giao trinh Xac suat",
                "sections", List.of(
                        Map.of("anchor", "ch-1", "heading", "Chuong 1", "gist", "Co ban"),
                        Map.of("anchor", "ch-2", "heading", "Chuong 2", "gist", "Bayes"),
                        Map.of("anchor", "ch-3", "heading", "Chuong 3", "gist", "Phan phoi")
                )
        );

        Map<String, Object> scoped = CourseController.scopeBriefToSelectedSections(brief, List.of("ch-2"));
        List<Map<String, Object>> sections = (List<Map<String, Object>>) scoped.get("sections");

        assertThat(sections).hasSize(1);
        assertThat(sections.get(0).get("anchor")).isEqualTo("ch-2");
        assertThat((List<String>) scoped.get("selectedSectionAnchors")).containsExactly("ch-2");
    }

    @Test
    void returnsOriginalBriefWhenSelectionEmptyOrUnmatched() {
        Map<String, Object> brief = Map.of(
                "what", "Giao trinh",
                "sections", List.of(Map.of("anchor", "ch-1", "heading", "Chuong 1"))
        );

        assertThat(CourseController.scopeBriefToSelectedSections(brief, List.of())).isSameAs(brief);
        Map<String, Object> unmatched = CourseController.scopeBriefToSelectedSections(brief, List.of("missing"));
        assertThat((List<?>) unmatched.get("sections")).hasSize(1);
        assertThat(unmatched).doesNotContainKey("selectedSectionAnchors");
    }
}
