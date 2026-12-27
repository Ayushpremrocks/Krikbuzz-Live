package com.krikbuzz.match;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.krikbuzz.ai.AiCommentary;
import com.krikbuzz.realtime.FanPresence;

/**
 * Gives every ball exactly one commentary line, off the bowling thread so it never delays a
 * ball. While fans are watching, highlight balls try the LLM first (bounded by its timeout);
 * anything else, or any rejected or failed model line, gets the template. The DB update only
 * fills an empty line, so a ball can never get two.
 */
@Component
public class Commentator {

	private static final Logger log = LoggerFactory.getLogger(Commentator.class);

	private final MatchRepository repo;
	private final MatchPublisher publisher;
	private final BallMessages messages;
	private final AiCommentary ai;
	private final FanPresence fans;

	public Commentator(MatchRepository repo, MatchPublisher publisher, BallMessages messages, AiCommentary ai,
			FanPresence fans) {
		this.repo = repo;
		this.publisher = publisher;
		this.messages = messages;
		this.ai = ai;
		this.fans = fans;
	}

	AiCommentary.Line lineFor(Ball ball) {
		if (ai.worthCalling(ball) && fans.anyWatching()) {
			try {
				var line = ai.line(ball);
				if (line.isPresent()) {
					return line.get();
				}
			}
			catch (RuntimeException ex) {
				log.debug("LLM commentary failed for ball {}: {}", ball.seq(), ex.toString());
			}
		}
		return new AiCommentary.Line(CommentaryTemplates.line(ball), "template");
	}

	public void commentOn(String matchId, Ball ball) {
		Thread.ofVirtual().name("commentary-" + ball.seq()).start(() -> {
			try {
				AiCommentary.Line line = lineFor(ball);
				if (repo.setCommentary(matchId, ball.seq(), line.text(), line.source())) {
					publisher.publish(matchId, messages.commentary(ball.seq(), line.text(), line.source()));
				}
			}
			catch (RuntimeException ex) {
				log.warn("Commentary for ball {} failed: {}", ball.seq(), ex.toString());
			}
		});
	}

}
