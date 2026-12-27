package com.krikbuzz.common;

/** An error that tells the client when to retry: the handler sends it as {@code Retry-After} (seconds). */
public interface RetryAfter {

	long retryAfterSeconds();

}
