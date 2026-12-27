package com.krikbuzz.match;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Gives every ball exactly one commentary line, off the bowling thread so it never delays a
 * ball. Phase 3 uses templates; Phase 6 tries the LLM first and falls back to these.
 * The DB update only fills an empty line, so a ball can never get two.
 */
@Component
public class Commentator {

	private static final Logger log = LoggerFactory.getLogger(Commentator.class);

	private final MatchRepository repo;
	private final MatchPublisher publisher;
	private final BallMessages messages;

	public Commentator(MatchRepository repo, MatchPublisher publisher, BallMessages messages) {
		this.repo = repo;
		this.publisher = publisher;
		this.messages = messages;
	}

	public void commentOn(String matchId, Ball ball) {
		Thread.ofVirtual().name("commentary-" + ball.seq()).start(() -> {
			try {
				String line = CommentaryTemplates.line(ball);
				if (repo.setCommentary(matchId, ball.seq(), line, "template")) {
					publisher.publish(matchId, messages.commentary(ball.seq(), line, "template"));
				}
			}
			catch (RuntimeException ex) {
				log.warn("Commentary for ball {} failed: {}", ball.seq(), ex.toString());
			}
		});
	}

}
