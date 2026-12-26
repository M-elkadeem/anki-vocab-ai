"""One error type for everything that can go wrong with the AI or the audio."""


class ServiceError(Exception):
    """`retryable` tells the caller whether the same request can work a little later."""

    def __init__(self, status: int, code: str, detail: str, retryable: bool, retry_after: str | None = None):
        super().__init__(detail)
        self.status = status
        self.code = code
        self.detail = detail
        self.retryable = retryable
        self.retry_after = retry_after
