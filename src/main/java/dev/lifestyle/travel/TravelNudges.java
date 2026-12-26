package dev.lifestyle.travel;

import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.TextStyle;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Travel's nudges (ADR-022): time to book (remind-months before the trip, 3 by default) and the weather a week before
 * (needs a start date). Each member of a goal gets them. Old invitations are cleared here too.
 */
@Component
class TravelNudges {

	private record Due(UUID identityId, UUID goalId, String city, String country, String month, LocalDate start, int nights,
			int remind, boolean booked) {
	}

	private static final Logger log = LoggerFactory.getLogger(TravelNudges.class);

	private final JdbcClient db;

	private final Goals goals;

	private final Outside outside;

	private final TransactionTemplate tx;

	private final Clock clock;

	TravelNudges(JdbcClient db, Goals goals, Outside outside, TransactionTemplate tx, Clock clock) {
		this.db = db;
		this.goals = goals;
		this.outside = outside;
		this.tx = tx;
		this.clock = clock;
	}

	@Scheduled(cron = "${travel.nudge-cron:0 0 9 * * *}", zone = "Europe/Sofia")
	void daily() {
		LocalDate today = LocalDate.now(clock);
		List<Due> due = db.sql("""
				SELECT m.identity_id, g.goal_id, g.city, g.country, g.month, g.start_date, g.nights, g.remind_months, g.tickets IS NOT NULL
				FROM travel.goal g JOIN travel.member m USING (goal_id)
				""").query((rs, n) -> new Due(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getString(4),
				rs.getString(5), rs.getObject(6, LocalDate.class), rs.getInt(7), rs.getInt(8), rs.getBoolean(9))).list();
		for (Due d : due) {
			YearMonth month = YearMonth.parse(d.month());
			LocalDate tripStart = d.start() != null ? d.start() : month.atDay(1);
			if (!d.booked() && d.remind() > 0 && !today.isBefore(month.atDay(1).minusMonths(d.remind())) && today.isBefore(tripStart)) {
				String when = month.getMonth().getDisplayName(TextStyle.FULL, Locale.ENGLISH) + " " + month.getYear();
				tx.executeWithoutResult(s -> goals.nudge(d.identityId(), "book", d.goalId().toString(), "Time to book " + d.city() + " (" + when + ")."));
			}
			if (d.start() != null && !today.isBefore(d.start().minusDays(7)) && today.isBefore(d.start())) {
				weather(d, today);
			}
		}
		db.sql("DELETE FROM travel.invitation WHERE created_at < now() - interval '30 days'").update();
	}

	private void weather(Due d, LocalDate today) {
		try {
			outside.place(d.city(), d.country()).ifPresent(place -> {
				LocalDate end = d.start().plusDays(Math.min(d.nights(), 6));
				if (end.isAfter(today.plusDays(15))) {
					return;
				}
				String text = Advice.week(d.city(), outside.forecast(place, d.start(), end));
				tx.executeWithoutResult(s -> goals.nudge(d.identityId(), "weather", d.goalId() + ":" + d.start(), text));
			});
		}
		catch (Exception e) {
			log.warn("weather for {} not read: {}", d.city(), e.toString());
		}
	}

}
