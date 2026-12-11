"""Allowlisted diagnostics; never serialize exception messages or upstream bodies."""
class SpeechProcessingError(RuntimeError):
    def __init__(self, code):
        super().__init__(code)
        self.code = code


def classify_error(error):
    from openai import APIConnectionError, APITimeoutError, APIStatusError
    if isinstance(error, SpeechProcessingError):
        return error.code
    if isinstance(error, APITimeoutError):
        return "OPENAI_TIMEOUT"
    if isinstance(error, APIConnectionError):
        return "OPENAI_CONNECTION_FAILED"
    if isinstance(error, APIStatusError):
        return {400: "OPENAI_REQUEST_REJECTED", 401: "OPENAI_AUTHENTICATION_FAILED",
                403: "OPENAI_PERMISSION_DENIED", 404: "OPENAI_RESOURCE_UNAVAILABLE",
                429: "OPENAI_RATE_LIMITED"}.get(error.status_code, "OPENAI_UPSTREAM_FAILED")
    if isinstance(error, ImportError):
        return "AI_DEPENDENCY_UNAVAILABLE"
    if isinstance(error, OSError):
        return "AI_FILE_IO_FAILED"
    if isinstance(error, (ValueError, TypeError, KeyError)):
        return "AI_INPUT_OR_RESULT_INVALID"
    return "AI_PROCESSING_FAILED"
