package com.edition.editorial.workflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

class PublicationTimeResolverTest {

    private final PublicationTimeResolver resolver = new PublicationTimeResolver();

    @Test
    void resolvesAnOrdinaryLondonSummerTimeToUtc() {
        Instant instant = resolver.resolve(
                LocalDateTime.parse("2026-04-15T12:00:00"),
                "Europe/London",
                null);

        assertThat(instant).isEqualTo(Instant.parse("2026-04-15T11:00:00Z"));
    }

    @Test
    void rejectsLocalTimesThatFallInsideTheSpringForwardGap() {
        assertThatThrownBy(() -> resolver.resolve(
                LocalDateTime.parse("2026-03-29T01:30:00"),
                "Europe/London",
                null))
                .isInstanceOf(WorkflowRuleViolation.class)
                .satisfies(error -> assertThat(
                        ((WorkflowRuleViolation) error).getCode())
                        .isEqualTo(WorkflowErrorCode.NONEXISTENT_LOCAL_TIME));
    }

    @Test
    void requiresAnExplicitOffsetForTheAutumnOverlap() {
        assertThatThrownBy(() -> resolver.resolve(
                LocalDateTime.parse("2026-10-25T01:30:00"),
                "Europe/London",
                null))
                .isInstanceOf(WorkflowRuleViolation.class)
                .satisfies(error -> assertThat(
                        ((WorkflowRuleViolation) error).getCode())
                        .isEqualTo(WorkflowErrorCode.AMBIGUOUS_LOCAL_TIME));
    }

    @Test
    void resolvesBothExplicitOccurrencesOfAnAutumnOverlap() {
        LocalDateTime ambiguous = LocalDateTime.parse("2026-10-25T01:30:00");

        Instant summerOccurrence = resolver.resolve(
                ambiguous, "Europe/London", ZoneOffset.ofHours(1));
        Instant winterOccurrence = resolver.resolve(
                ambiguous, "Europe/London", ZoneOffset.UTC);

        assertThat(summerOccurrence).isEqualTo(Instant.parse("2026-10-25T00:30:00Z"));
        assertThat(winterOccurrence).isEqualTo(Instant.parse("2026-10-25T01:30:00Z"));
    }

    @Test
    void rejectsAnOffsetThatIsNotValidForTheChosenZoneAndLocalTime() {
        assertThatThrownBy(() -> resolver.resolve(
                LocalDateTime.parse("2026-10-25T01:30:00"),
                "Europe/London",
                ZoneOffset.ofHours(-5)))
                .isInstanceOf(WorkflowRuleViolation.class)
                .satisfies(error -> assertThat(
                        ((WorkflowRuleViolation) error).getCode())
                        .isEqualTo(WorkflowErrorCode.INVALID_SELECTED_OFFSET));
    }

    @Test
    void rejectsAValidFixedOffsetThatIsNotAnIanaTimezone() {
        assertThatThrownBy(() -> resolver.resolve(
                LocalDateTime.parse("2026-04-15T12:00:00"),
                "+01:00",
                null))
                .isInstanceOf(WorkflowRuleViolation.class)
                .satisfies(error -> assertThat(
                        ((WorkflowRuleViolation) error).getCode())
                        .isEqualTo(WorkflowErrorCode.INVALID_TIME_ZONE));
    }

    @Test
    void rejectsUnknownTimezoneIdentifiers() {
        assertThatThrownBy(() -> resolver.resolve(
                LocalDateTime.parse("2026-04-15T12:00:00"),
                "Mars/Olympus",
                null))
                .isInstanceOf(WorkflowRuleViolation.class)
                .satisfies(error -> assertThat(
                        ((WorkflowRuleViolation) error).getCode())
                        .isEqualTo(WorkflowErrorCode.INVALID_TIME_ZONE));
    }
}
