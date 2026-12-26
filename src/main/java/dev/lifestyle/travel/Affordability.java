package dev.lifestyle.travel;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * When each goal is affordable: goals are funded in the person's order from what Finance says is left each month
 * (ADR-010: only that number). Pure.
 */
final class Affordability {

	/** {@code remaining}: estimate minus what was already put aside (all members together for a shared goal). */
	record Goal(UUID id, BigDecimal remaining) {
	}

	/** {@code months}: null when nothing is left per month (or no income set) and the goal is not covered yet. */
	record When(UUID id, Integer months, boolean now) {
	}

	/** "You can afford Rome now — go now and leave Thailand for later?" */
	record GoNow(UUID goal, UUID insteadOf) {
	}

	private Affordability() {
	}

	static List<When> plan(List<Goal> goals, BigDecimal leftPerMonth) {
		List<When> result = new ArrayList<>();
		BigDecimal before = BigDecimal.ZERO;
		for (Goal g : goals) {
			BigDecimal remaining = g.remaining().max(BigDecimal.ZERO);
			boolean now = remaining.signum() == 0;
			before = before.add(remaining);
			Integer months = now ? Integer.valueOf(0)
					: leftPerMonth == null || leftPerMonth.signum() <= 0 ? null
					: before.divide(leftPerMonth, 0, RoundingMode.CEILING).intValue();
			result.add(new When(g.id(), months, now));
		}
		return result;
	}

	/** A later goal that is already covered while an earlier one is not. */
	static GoNow goNow(List<When> plan) {
		for (int i = 0; i < plan.size(); i++) {
			if (plan.get(i).now()) {
				continue;
			}
			for (int j = i + 1; j < plan.size(); j++) {
				if (plan.get(j).now()) {
					return new GoNow(plan.get(j).id(), plan.get(i).id());
				}
			}
			return null;
		}
		return null;
	}

}
