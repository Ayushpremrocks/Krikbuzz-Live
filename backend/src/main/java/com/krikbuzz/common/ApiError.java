package com.krikbuzz.common;

/** Error body used by every failing API response: {"error": code, "message": text}. */
public record ApiError(String error, String message) {
}
