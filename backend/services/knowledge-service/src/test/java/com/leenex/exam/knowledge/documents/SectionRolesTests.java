package com.leenex.exam.knowledge.documents;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class SectionRolesTests {

    @ParameterizedTest
    @CsvSource(delimiter = '|', nullValues = "-", textBlock = """
            Contents                                         | FRONT_BACK_MATTER
            Table of Contents                                | FRONT_BACK_MATTER
            Preface                                          | FRONT_BACK_MATTER
            About OpenStax                                   | FRONT_BACK_MATTER
            Index                                            | FRONT_BACK_MATTER
            Appendix A The Periodic Table of Elements        | FRONT_BACK_MATTER
            Answer Key                                       | FRONT_BACK_MATTER
            Chapter Outline                                  | CHAPTER_EXTRAS
            Key Terms                                        | CHAPTER_EXTRAS
            Chapter Summary                                  | CHAPTER_EXTRAS
            Review Questions                                 | CHAPTER_EXTRAS
            Critical Thinking Questions                      | CHAPTER_EXTRAS
            Visual Connection Questions                      | CHAPTER_EXTRAS
            12.3 Review Questions                            | CHAPTER_EXTRAS
            Exercises                                        | CHAPTER_EXTRAS
            Chapter 1 The Study of Life                      | -
            1.1 The Science of Biology                       | -
            Introduction                                     | -
            8.1 Overview of Photosynthesis                   | -
            Mendel’s Experiments and the Laws of Probability | -
            Summary of cell types in plants                  | -
            Questions of scale in ecology                    | -
            """)
    void findsPartsThatArentTeachingText(String title, SectionRoles.Skip expected) {
        assertThat(SectionRoles.classify(title)).isEqualTo(expected);
    }
}
