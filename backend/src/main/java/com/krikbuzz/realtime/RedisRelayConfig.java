package com.krikbuzz.realtime;

import java.nio.charset.StandardCharsets;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

import com.krikbuzz.match.MatchPublisher;

/** Every instance subscribes to the match channel and hands messages to its hub. */
@Configuration
class RedisRelayConfig {

	@Bean
	RedisMessageListenerContainer matchListener(RedisConnectionFactory redis, MatchHub hub) {
		RedisMessageListenerContainer container = new RedisMessageListenerContainer();
		container.setConnectionFactory(redis);
		container.addMessageListener(
				(message, pattern) -> hub.onPublished(new String(message.getBody(), StandardCharsets.UTF_8)),
				new ChannelTopic(MatchPublisher.channel(MatchHub.MATCH)));
		return container;
	}

}
