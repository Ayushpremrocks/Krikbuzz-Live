package com.krikbuzz.match;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Simulator settings (env: SIM_*).
 *
 * @param enabled        run the simulator on this instance (it still needs the lease to bowl)
 * @param ballInterval   time between balls; 2.5 s in production
 * @param retainEditions editions of ball data to keep
 * @param leaseTtl       Redis lease lifetime; a crashed holder is replaced within about this long
 * @param leaseRenew     how often the holder renews
 * @param leaseRetry     how often a standby tries to take over
 * @param seed           fixed random seed, for tests only; null in production (SecureRandom)
 */
@ConfigurationProperties(prefix = "krikbuzz.sim")
public record SimProperties(boolean enabled, Duration ballInterval, int retainEditions, Duration leaseTtl,
		Duration leaseRenew, Duration leaseRetry, Long seed) {
}
