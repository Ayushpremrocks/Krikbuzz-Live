package com.krikbuzz.match;

/** The fixed facts of one edition: who plays and who bats first. */
public record EditionSetup(int edition, Team home, Team away, boolean homeBatsFirst) {

	public Team battingTeam(int innings) {
		return (innings == 1) == homeBatsFirst ? home : away;
	}

	public Team bowlingTeam(int innings) {
		return battingTeam(innings) == home ? away : home;
	}

}
