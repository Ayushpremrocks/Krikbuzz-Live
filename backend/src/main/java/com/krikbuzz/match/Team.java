package com.krikbuzz.match;

import java.util.List;

/**
 * A fictional side. {@code players} is the batting order (11). By convention index 4 keeps
 * wicket and indexes 5–10 are the six bowling options.
 */
public record Team(String name, String shortName, List<String> players) {

	public static final int KEEPER = 4;
	public static final int FIRST_BOWLER = 5;

	public Team {
		players = List.copyOf(players);
		if (players.size() != 11) {
			throw new IllegalArgumentException("A team needs 11 players");
		}
	}

	public List<String> bowlers() {
		return players.subList(FIRST_BOWLER, 11);
	}

	public String keeper() {
		return players.get(KEEPER);
	}

}
