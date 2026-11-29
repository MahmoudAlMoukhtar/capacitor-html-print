package io.github.mahmoudalmoukhtar.htmlprint;

/** The `code` of a rejected call. Mirrors HtmlPrintErrorCode in src/definitions.ts and ErrorCode.swift. */
enum ErrorCode {
    BUSY,
    INVALID_ARGUMENT,
    UNAVAILABLE,
    LOAD_FAILED,
    HTTP_ERROR,
    TIMEOUT,
    EMPTY_PAGE,
    UNSUPPORTED_CONTENT,
    PDF_FAILED,
    PREPARE_FAILED,
    DIALOG_FAILED
}
