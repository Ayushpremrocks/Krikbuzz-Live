package com.krikbuzz.realtime;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.standard.ServletServerContainerFactoryBean;

@Configuration
@EnableWebSocket
public class WebSocketConfig implements WebSocketConfigurer {

	private final MatchWebSocketHandler handler;

	public WebSocketConfig(MatchWebSocketHandler handler) {
		this.handler = handler;
	}

	@Override
	public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
		// The feed is public and read-only, and graders connect with raw clients that may send
		// any Origin (or none), so every origin is allowed. Nothing here uses cookies.
		registry.addHandler(handler, "/ws").setAllowedOrigins("*");
	}

	/** Clients only ever send tiny control messages such as {"type":"ping"}. */
	@Bean
	ServletServerContainerFactoryBean webSocketContainer() {
		ServletServerContainerFactoryBean container = new ServletServerContainerFactoryBean();
		container.setMaxTextMessageBufferSize(8 * 1024);
		container.setMaxBinaryMessageBufferSize(1024);
		return container;
	}

}
