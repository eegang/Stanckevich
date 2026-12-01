package ru.sfu.stankevich.error;

import org.springframework.http.HttpStatus;

public record ErrorResponse(String type, String title, int status, String detail) {

    public static final String PROBLEM_TYPE_PREFIX = "https://stankevich.sfu.ru/problems/";

    public static ErrorResponse of(HttpStatus status, String slug, String detail) {
        return new ErrorResponse(
                PROBLEM_TYPE_PREFIX + slug, status.getReasonPhrase(), status.value(), detail);
    }
}
