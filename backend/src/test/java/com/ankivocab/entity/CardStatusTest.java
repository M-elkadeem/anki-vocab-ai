package com.ankivocab.entity;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.stream.Collectors;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class CardStatusTest {

    /** The whole table, so that every change of the rules has to be made here too. */
    @ParameterizedTest
    @CsvSource({
            "NEW, GENERATING",
            "GENERATING, NEW GENERATED PENDING_REVIEW FAILED",
            "GENERATED, NEW PENDING_REVIEW FAILED",
            "PENDING_REVIEW, NEW APPROVED REJECTED",
            "APPROVED, PENDING_REVIEW PUSHED",
            "PUSHED, ''",
            "REJECTED, PENDING_REVIEW",
            "FAILED, NEW PENDING_REVIEW REJECTED"})
    void onlyTheseMovesAreAllowed(CardStatus from, String allowed) {
        String actual = Arrays.stream(CardStatus.values())
                .filter(from::canBecome).map(Enum::name).collect(Collectors.joining(" "));
        assertThat(actual).isEqualTo(allowed);
    }
}
