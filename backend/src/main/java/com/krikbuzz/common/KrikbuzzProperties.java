package com.krikbuzz.common;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Application settings under {@code krikbuzz.*}, bound from environment variables.
 *
 * @param instanceId name of this instance (app1, app2...). Shown in the WebSocket hello so
 *                   tests can prove two sockets landed on different instances, and used later
 *                   as the simulator lease owner.
 */
@ConfigurationProperties(prefix = "krikbuzz")
public record KrikbuzzProperties(String instanceId) {
}
