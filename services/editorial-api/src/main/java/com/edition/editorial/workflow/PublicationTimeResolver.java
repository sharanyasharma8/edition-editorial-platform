package com.edition.editorial.workflow;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;

/**
 * Resolves an editor-entered local wall-clock time using an explicit IANA zone.
 *
 * A daylight-saving gap is rejected. During an overlap the editor must choose
 * one of the two valid offsets; the system never guesses which occurrence they
 * intended. The result is an Instant suitable for TIMESTAMPTZ persistence.
 */
public final class PublicationTimeResolver {

    public Instant resolve(
            LocalDateTime localDateTime,
            String publicationTimeZone,
            ZoneOffset selectedOffset) {
        Objects.requireNonNull(localDateTime, "local publication time is required");

        if (!isIanaTimeZone(publicationTimeZone)) {
            throw violation(WorkflowErrorCode.INVALID_TIME_ZONE,
                    "A valid IANA publication timezone is required.");
        }

        ZoneId zoneId;
        try {
            zoneId = ZoneId.of(publicationTimeZone);
        } catch (DateTimeException exception) {
            throw violation(WorkflowErrorCode.INVALID_TIME_ZONE,
                    "The publication timezone is not recognized.");
        }

        List<ZoneOffset> validOffsets = zoneId.getRules().getValidOffsets(localDateTime);
        if (validOffsets.isEmpty()) {
            throw violation(WorkflowErrorCode.NONEXISTENT_LOCAL_TIME,
                    "The selected local time does not exist because the clock moves forward.");
        }

        if (validOffsets.size() > 1 && selectedOffset == null) {
            throw violation(WorkflowErrorCode.AMBIGUOUS_LOCAL_TIME,
                    "The selected local time occurs twice; choose the intended UTC offset.");
        }

        ZoneOffset offset = selectedOffset == null ? validOffsets.getFirst() : selectedOffset;
        if (!validOffsets.contains(offset)) {
            throw violation(WorkflowErrorCode.INVALID_SELECTED_OFFSET,
                    "The selected UTC offset is not valid for this local time and timezone.");
        }

        return localDateTime.toInstant(offset);
    }

    public boolean isIanaTimeZone(String value) {
        return value != null
                && (value.equals("UTC") || ZoneId.getAvailableZoneIds().contains(value));
    }

    private WorkflowRuleViolation violation(WorkflowErrorCode code, String message) {
        return new WorkflowRuleViolation(code, message);
    }
}
