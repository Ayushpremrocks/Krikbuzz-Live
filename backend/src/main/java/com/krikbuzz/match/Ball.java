package com.krikbuzz.match;

/**
 * One delivery as stored. {@code over} is 1-based; {@code ballInOver} is the count of legal
 * balls bowled so far in that over, including this one if legal (0–6).
 *
 * @param extraType  {@code wide}, {@code noball}, {@code bye}, {@code legbye} or null
 * @param extraRuns  all extra runs (a wide or no-ball includes its 1-run penalty)
 * @param wicketKind {@code bowled}, {@code caught}, {@code lbw}, {@code runout}, {@code stumped} or null
 */
public record Ball(long seq, int edition, int innings, int over, int ballInOver, boolean isLegal, String batter,
		String nonStriker, String bowler, int runsBat, String extraType, int extraRuns, String wicketKind,
		String playerOut, String fielder, boolean freeHit, long createdAt) {

	/** A drafted delivery gets its seq and commit time when it is written. */
	public Ball withSeq(long newSeq, long newCreatedAt) {
		return new Ball(newSeq, edition, innings, over, ballInOver, isLegal, batter, nonStriker, bowler, runsBat,
				extraType, extraRuns, wicketKind, playerOut, fielder, freeHit, newCreatedAt);
	}

	public int totalRuns() {
		return runsBat + extraRuns;
	}

	public boolean isWicket() {
		return wicketKind != null;
	}

	public boolean isBoundary() {
		return (extraType == null || "noball".equals(extraType)) && (runsBat == 4 || runsBat == 6);
	}

}
