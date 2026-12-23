package com.onlyoffice.document.share;

import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;

/** 固定截止时间与从成品发布起算的时长使用同一到期上限。@author WangYunL */
final class DocumentShareExpiry {
    private static final int ONE_DAY = 24;
    private static final int ONE_WEEK = 168;
    private static final int MAX_TIMESTAMP_LENGTH = 64;
    private final Instant deadline;
    private final int hours;

    private DocumentShareExpiry(Instant deadline, int hours) {
        this.deadline = deadline;
        this.hours = hours;
    }

    static DocumentShareExpiry read(JsonNode request, Instant now) {
        JsonNode absolute = request.path("expiresAt");
        JsonNode relative = request.path("expiresInHours");
        if (absolute.isMissingNode()) {
            return new DocumentShareExpiry(null, presetHours(relative));
        }
        if (!relative.isMissingNode()) {
            throw invalid("请选择有效期或指定到期时间，两者只能填写一个");
        }
        String text = absolute.textValue();
        if (text == null || text.length() > MAX_TIMESTAMP_LENGTH) {
            throw invalid("请填写带时区的有效到期时间");
        }
        try {
            DocumentShareExpiry expiry = new DocumentShareExpiry(OffsetDateTime.parse(text).toInstant(), 0);
            expiry.resolve(now);
            return expiry;
        } catch (DateTimeParseException failure) {
            throw invalid("请填写带时区的有效到期时间");
        }
    }

    /** 转换结束后复核指定截止时间，防止产生已过期的链接和快照。@author WangYunL */
    Instant resolve(Instant now) {
        if (deadline == null) {
            return now.plus(hours, ChronoUnit.HOURS);
        }
        if (!deadline.isAfter(now) || deadline.isAfter(now.plus(ONE_WEEK, ChronoUnit.HOURS))) {
            throw invalid("到期时间应晚于当前时间且不超过 7 天");
        }
        return deadline;
    }

    private static int presetHours(JsonNode hours) {
        if (hours.isIntegralNumber() && hours.canConvertToInt()) {
            int value = hours.intValue();
            if (value == 1 || value == ONE_DAY || value == ONE_WEEK) {
                return value;
            }
        }
        throw invalid("有效期请选择 1 小时、24 小时或 7 天");
    }

    private static ResponseStatusException invalid(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }
}
