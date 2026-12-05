package com.leenex.exam.knowledge.graph;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class NamesTests {

    @Test
    void theSameTopicFromTwoBooksGetsTheSameKey() {
        assertThat(Names.key("Chapter 3 Enzymes")).isEqualTo("enzymes");
        assertThat(Names.key("3.1 ENZYMES")).isEqualTo("enzymes");
        assertThat(Names.key("Unit 2: The cell")).isEqualTo(Names.key("2) The  Cell"));
        assertThat(Names.key("A. Cells")).isEqualTo("cells");
        assertThat(Names.withoutNumbering("Chapter 3 Enzymes")).isEqualTo("Enzymes");
    }

    @Test
    void aNameThatIsOnlyNumberingKeepsIt() {
        assertThat(Names.key("Chapter 3")).isEqualTo("chapter 3");
        assertThat(Names.withoutNumbering("1.2")).isEqualTo("1.2");
    }
}
