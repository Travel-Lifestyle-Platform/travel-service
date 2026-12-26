package dev.lifestyle.travel;

import java.util.List;

/** Weather in words: the best month by climate, and what to pack a week before. Pure; thresholds are rules of thumb. */
final class Advice {

	private Advice() {
	}

	/** The month (1..12) closest to pleasant: daily highs near 26 °C, little rain. */
	static int bestMonth(double[][] months) {
		int best = 1;
		double bestScore = Double.MAX_VALUE;
		for (int m = 1; m <= 12; m++) {
			if (months[m][2] == 0) {
				continue;
			}
			double temp = months[m][0] / months[m][2];
			double score = Math.abs(temp - 26) + months[m][1] / 10;
			if (score < bestScore) {
				bestScore = score;
				best = m;
			}
		}
		return best;
	}

	/** "Rome next week: up to 24 °C, rain likely on 2 days — take an umbrella." */
	static String week(String city, List<Outside.Day> days) {
		double high = days.stream().mapToDouble(Outside.Day::maxTemp).max().orElse(Double.NaN);
		long rainy = days.stream().filter(d -> d.rainChance() >= 60).count();
		StringBuilder text = new StringBuilder(city).append(" next week: up to ").append(Math.round(high)).append(" °C");
		if (rainy > 0) {
			text.append(", rain likely on ").append(rainy).append(rainy == 1 ? " day" : " days").append(" — take an umbrella");
		}
		if (high >= 28) {
			text.append(rainy > 0 ? " and" : " —").append(" light clothes");
		}
		else if (high <= 8) {
			text.append(rainy > 0 ? " and" : " —").append(" warm clothes");
		}
		return text.append('.').toString();
	}

}
