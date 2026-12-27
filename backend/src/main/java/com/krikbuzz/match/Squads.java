package com.krikbuzz.match;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

/**
 * The pool of fictional teams. Rosters are fixed (generated once from a constant seed) so a
 * team keeps its players across editions, and no name appears in two teams. All names are
 * invented; no real player or franchise is used.
 */
public final class Squads {

	private static final String[][] TEAMS = {
			{ "Coastal Comets", "COM" }, { "Highland Hawks", "HAW" }, { "Desert Drifters", "DRI" },
			{ "River Rangers", "RAN" }, { "Monsoon Mavericks", "MAV" }, { "Valley Vipers", "VIP" },
			{ "Harbour Herons", "HER" }, { "Summit Strikers", "STR" } };

	private static final String INITIALS = "ABDGHJKMNPRSTVY";

	private static final String[] SURNAMES = { "Kale", "Mistry", "Rao", "Bhat", "Naik", "Dalvi", "Gokhale",
			"Pillai", "Menon", "Shetty", "Kamath", "Bose", "Sen", "Dutta", "Ghosh", "Lal", "Mehra", "Sood", "Bakshi",
			"Arora", "Sethi", "Bajwa", "Sandhu", "Dhillon", "Toor", "Brar", "Grewal",
			"Nair", "Varma", "Reddy", "Naidu", "Chari", "Hegde", "Kini", "Pai", "Prabhu", "Desai", "Parikh",
			"Shah", "Modak", "Joshi", "Kulkarni", "Pawar", "More", "Salve",
			"Negi", "Bisht", "Rawat", "Mahto", "Oraon", "Tirkey", "Lakra", "Ekka", "Minj", "Barla", "Soren",
			"Hansda", "Murmu", "Tudu", "Baskey", "Hembrom", "Kisku", "Marandi", "Besra", "Mardi", "Saren", "Haque",
			"Ansari", "Qureshi", "Siddiqui", "Farooqui", "Rizvi", "Zaidi", "Abidi", "Naqvi", "Jafri", "Kazmi",
			"Fernandes", "Pinto", "Dsouza", "Lobo", "Rodrigues", "Gomes", "Pereira", "Noronha", "Vaz", "Acharya", "Bapat", "Chitnis", "Dharap", "Ekbote", "Phadke", "Gadre",
			"Hardikar", "Inamdar", "Jog", "Karnik", "Limaye", "Mhatre", "Nadkarni", "Oak", "Paranjpe", "Ranade", "Sathe",
			"Tilak", "Vaidya", "Wagle", "Apte", "Bhave", "Datar", "Godbole", "Khare", "Lele", "Sapre", "Tamhane",
			"Kanitkar", "Ketkar", "Dabholkar", "Pendse", "Bhide", "Agashe", "Barve" };

	private static final List<Team> ALL = build();

	private Squads() {
	}

	public static List<Team> all() {
		return ALL;
	}

	/** Every player name in every team, for grounding checks (commentary, Ask). */
	public static Set<String> allPlayers() {
		Set<String> names = new LinkedHashSet<>();
		ALL.forEach(t -> names.addAll(t.players()));
		return names;
	}

	private static List<Team> build() {
		Random random = new Random(20261227L);
		Set<String> used = new LinkedHashSet<>();
		List<Team> teams = new ArrayList<>();
		for (String[] t : TEAMS) {
			List<String> players = new ArrayList<>();
			int attempts = 0;
			while (players.size() < 11) {
				if (++attempts > 10_000) {
					throw new IllegalStateException("Surname pool too small for unique rosters");
				}
				String name = INITIALS.charAt(random.nextInt(INITIALS.length())) + ". "
						+ SURNAMES[random.nextInt(SURNAMES.length)];
				String surname = name.substring(3);
				// Unique surnames across the league keep names unambiguous for Ask and grounding.
				if (used.add(surname)) {
					players.add(name);
				}
			}
			teams.add(new Team(t[0], t[1], players));
		}
		return List.copyOf(teams);
	}

}
