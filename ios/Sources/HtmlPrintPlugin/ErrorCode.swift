/// The `code` of a rejected call. Mirrors HtmlPrintErrorCode in src/definitions.ts and ErrorCode.java.
enum ErrorCode: String {
    case busy = "BUSY"
    case invalidArgument = "INVALID_ARGUMENT"
    case unavailable = "UNAVAILABLE"
    case loadFailed = "LOAD_FAILED"
    case httpError = "HTTP_ERROR"
    case timeout = "TIMEOUT"
    case emptyPage = "EMPTY_PAGE"
    case unsupportedContent = "UNSUPPORTED_CONTENT"
    case pdfFailed = "PDF_FAILED"
    case prepareFailed = "PREPARE_FAILED"
    case dialogFailed = "DIALOG_FAILED"
}
