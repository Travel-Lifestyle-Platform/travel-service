package dev.lifestyle.travel;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import tools.jackson.databind.json.JsonMapper;

/**
 * Trip goals: estimates, the person's own order, shared goals (invitation by email, private contributions) and when
 * each goal is affordable. Every statement is scoped by the caller's membership; a goal one is not a member of looks
 * like a missing one.
 */
@Service
class Goals {

	record NewGoal(String city, String country, String origin, String month, LocalDate startDate, Integer nights,
			Integer travellers, String mode, Integer remindMonths) {
	}

	record View(UUID id, String city, String country, String countryName, String origin, String month, LocalDate startDate,
			int nights, int travellers, String mode, int remindMonths, BigDecimal tickets, Estimate.Cost cost,
			BigDecimal saved, BigDecimal mine, Integer months, boolean now, boolean owner, int members, Integer bestMonth) {
	}

	record Invitation(UUID id, UUID goalId, String city, String countryName, String month) {
	}

	/** {@code leftPerMonth} null = no income in Finance (or not reachable): months cannot be told. */
	record Page(BigDecimal leftPerMonth, List<View> goals, List<Invitation> invitations, Affordability.GoNow goNow) {
	}

	private record Row(UUID id, UUID ownerId, String city, String country, String origin, String month, LocalDate startDate,
			int nights, int travellers, String mode, int remindMonths, BigDecimal tickets, String estimate, Instant estimatedAt,
			Integer bestMonth) {
	}

	private static final Pattern EMAIL = Pattern.compile("^[^@\\s]{1,64}@[^@\\s]{1,190}\\.[^@\\s]{2,}$");

	private final JdbcClient db;

	private final Outside outside;

	private final Outbox outbox;

	private final JsonMapper json;

	private final TransactionTemplate tx;

	private final Clock clock;

	Goals(JdbcClient db, Outside outside, Outbox outbox, JsonMapper json, TransactionTemplate tx, Clock clock) {
		this.db = db;
		this.outside = outside;
		this.outbox = outbox;
		this.json = json;
		this.tx = tx;
		this.clock = clock;
	}

	List<Estimate.Country> countries() {
		return db.sql("SELECT code, name, ors_id, flight, hotel, food, fuel, vignette, ferry FROM travel.country ORDER BY name")
			.query(this::country).list();
	}

	// --- the page -----------------------------------------------------------------------------------------------

	Page page(People.Caller caller, String accessToken) {
		UUID me = caller.identityId();
		List<Row> rows = db.sql("""
				SELECT g.* FROM travel.goal g JOIN travel.member m USING (goal_id)
				WHERE m.identity_id = ? ORDER BY m.position, g.created_at
				""").param(me).query(this::row).list();
		Map<UUID, BigDecimal> saved = sums("SELECT goal_id, sum(amount) FROM travel.contribution WHERE goal_id IN (SELECT goal_id FROM travel.member WHERE identity_id = ?) GROUP BY goal_id", me);
		Map<UUID, BigDecimal> mine = sums("SELECT goal_id, sum(amount) FROM travel.contribution WHERE identity_id = ? GROUP BY goal_id", me);
		Map<UUID, Integer> members = new HashMap<>();
		db.sql("SELECT goal_id, count(*) FROM travel.member WHERE goal_id IN (SELECT goal_id FROM travel.member WHERE identity_id = ?) GROUP BY goal_id")
			.param(me).query((rs, n) -> members.put(rs.getObject(1, UUID.class), rs.getInt(2))).list();

		List<Estimate.Cost> costs = rows.stream().map(this::estimate).toList();
		// The estimate may have just found the best month: read it after.
		Map<UUID, Integer> best = new HashMap<>();
		db.sql("SELECT goal_id, best_month FROM travel.goal WHERE goal_id IN (SELECT goal_id FROM travel.member WHERE identity_id = ?)")
			.param(me).query((rs, n) -> best.put(rs.getObject(1, UUID.class), (Integer) rs.getObject(2))).list();
		List<Affordability.Goal> order = new ArrayList<>();
		for (int i = 0; i < rows.size(); i++) {
			order.add(new Affordability.Goal(rows.get(i).id(), costs.get(i).total().subtract(saved.getOrDefault(rows.get(i).id(), BigDecimal.ZERO))));
		}
		BigDecimal left = outside.leftPerMonth(accessToken).orElse(null);
		noticeBudgetChange(me, left, rows, order);
		List<Affordability.When> plan = Affordability.plan(order, left);

		List<View> views = new ArrayList<>();
		for (int i = 0; i < rows.size(); i++) {
			Row r = rows.get(i);
			views.add(new View(r.id(), r.city(), r.country(), countryName(r.country()), r.origin(), r.month(), r.startDate(), r.nights(),
				r.travellers(), r.mode(), r.remindMonths(), r.tickets(), costs.get(i), saved.getOrDefault(r.id(), BigDecimal.ZERO),
				mine.getOrDefault(r.id(), BigDecimal.ZERO), plan.get(i).months(), plan.get(i).now(), r.ownerId().equals(me),
				members.getOrDefault(r.id(), 1), best.get(r.id())));
		}
		List<Invitation> invitations = caller.email() == null ? List.of() : db.sql("""
				SELECT i.invitation_id, i.goal_id, g.city, c.name, g.month FROM travel.invitation i
				JOIN travel.goal g USING (goal_id) JOIN travel.country c ON c.code = g.country
				WHERE i.email = ? AND i.created_at > now() - interval '30 days'
				  AND NOT EXISTS (SELECT 1 FROM travel.member m WHERE m.goal_id = i.goal_id AND m.identity_id = ?)
				""").params(caller.email(), me)
			.query((rs, n) -> new Invitation(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getString(4), rs.getString(5)))
			.list();
		return new Page(left, views, invitations, Affordability.goNow(plan));
	}

	/** Finance's "left per month" moved by more than 10% since last time: the plan changed, say so once. */
	private void noticeBudgetChange(UUID me, BigDecimal left, List<Row> rows, List<Affordability.Goal> order) {
		if (left == null) {
			return;
		}
		Optional<BigDecimal> before = db.sql("SELECT left_eur FROM travel.budget_seen WHERE identity_id = ?").param(me)
			.query(BigDecimal.class).optional();
		tx.executeWithoutResult(s -> {
			db.sql("""
					INSERT INTO travel.budget_seen (identity_id, left_eur) VALUES (?, ?)
					ON CONFLICT (identity_id) DO UPDATE SET left_eur = excluded.left_eur, seen_at = now()
					""").params(me, left).update();
			if (before.isEmpty() || rows.isEmpty() || before.get().signum() == 0) {
				return;
			}
			BigDecimal change = left.subtract(before.get()).abs().divide(before.get().abs(), 4, RoundingMode.HALF_EVEN);
			if (change.compareTo(new BigDecimal("0.10")) > 0) {
				Affordability.When first = Affordability.plan(order, left).getFirst();
				String when = first.now() ? "you can go now" : first.months() == null ? "no date yet"
						: "in about " + first.months() + (first.months() == 1 ? " month" : " months");
				// Once a day for each new amount: a second change the same day is news too.
				nudge(me, "budget", LocalDate.now(clock) + ":" + left.stripTrailingZeros().toPlainString(),
					"What you can put aside changed: " + rows.getFirst().city() + " — " + when + ".");
			}
		});
	}

	// --- changes ------------------------------------------------------------------------------------------------

	@Transactional
	UUID create(UUID me, NewGoal g) {
		Valid v = valid(g);
		UUID id = db.sql("""
				INSERT INTO travel.goal (owner_id, city, country, origin, month, start_date, nights, travellers, mode, remind_months)
				VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING goal_id
				""").params(me, v.city, v.country, v.origin, v.month, g.startDate(), v.nights, v.travellers, v.mode, v.remind)
			.query(UUID.class).single();
		join(id, me, "OWNER");
		return id;
	}

	@Transactional
	void change(UUID me, UUID id, NewGoal g) {
		owned(me, id);
		Valid v = valid(g);
		db.sql("""
				UPDATE travel.goal SET city = ?, country = ?, origin = ?, month = ?, start_date = ?, nights = ?, travellers = ?, mode = ?,
				remind_months = ?, estimate = NULL, estimated_at = NULL, best_month = NULL WHERE goal_id = ?
				""").params(v.city, v.country, v.origin, v.month, g.startDate(), v.nights, v.travellers, v.mode, v.remind, id).update();
	}

	/** The owner deletes the goal (for everyone in it); a member only leaves it, taking their contributions along. */
	@Transactional
	void remove(UUID me, UUID id) {
		String role = role(me, id);
		if (role.equals("OWNER")) {
			db.sql("DELETE FROM travel.goal WHERE goal_id = ?").param(id).update();
		}
		else {
			db.sql("DELETE FROM travel.contribution WHERE goal_id = ? AND identity_id = ?").params(id, me).update();
			db.sql("DELETE FROM travel.member WHERE goal_id = ? AND identity_id = ?").params(id, me).update();
		}
	}

	/** The person's own order: the first goal is funded first. */
	@Transactional
	void order(UUID me, List<UUID> ids) {
		for (int i = 0; i < ids.size(); i++) {
			db.sql("UPDATE travel.member SET position = ? WHERE identity_id = ? AND goal_id = ?").params(i + 1, me, ids.get(i)).update();
		}
	}

	@Transactional
	void contribute(UUID me, UUID id, BigDecimal amount) {
		role(me, id);
		if (amount == null || amount.signum() <= 0 || amount.compareTo(new BigDecimal("1000000")) > 0 || amount.stripTrailingZeros().scale() > 2) {
			throw new IllegalArgumentException("An amount put aside is a positive number with up to two decimals.");
		}
		db.sql("INSERT INTO travel.contribution (goal_id, identity_id, amount) VALUES (?, ?, ?)").params(id, me, amount).update();
	}

	/** What the tickets really cost; replaces the flight estimate. Null removes it. */
	@Transactional
	void tickets(UUID me, UUID id, BigDecimal amount) {
		owned(me, id);
		if (amount != null && (amount.signum() < 0 || amount.compareTo(new BigDecimal("1000000")) > 0)) {
			throw new IllegalArgumentException("Tickets cost a positive amount.");
		}
		db.sql("UPDATE travel.goal SET tickets = ?, estimate = NULL WHERE goal_id = ?").params(amount, id).update();
	}

	/**
	 * Always the same answer, whoever the email belongs to (ADR-016: nobody can find out who has an account). The
	 * invitation waits until someone signs in with that email.
	 */
	@Transactional
	void invite(People.Caller caller, UUID id, String email) {
		owned(caller.identityId(), id);
		String e = email == null ? "" : email.trim().toLowerCase(java.util.Locale.ROOT);
		if (!EMAIL.matcher(e).matches()) {
			throw new IllegalArgumentException("That does not look like an email address.");
		}
		if (e.equals(caller.email())) {
			return;
		}
		long open = db.sql("SELECT count(*) FROM travel.invitation WHERE goal_id = ?").param(id).query(Long.class).single();
		if (open >= 10) {
			throw new IllegalArgumentException("A goal can have up to 10 open invitations.");
		}
		db.sql("INSERT INTO travel.invitation (goal_id, email) VALUES (?, ?) ON CONFLICT DO NOTHING").params(id, e).update();
	}

	@Transactional
	void answer(People.Caller caller, UUID invitationId, boolean accept) {
		UUID goal = db.sql("SELECT goal_id FROM travel.invitation WHERE invitation_id = ? AND email = ? AND created_at > now() - interval '30 days'")
			.params(invitationId, caller.email()).query(UUID.class).optional().orElseThrow(Errors.NotFound::new);
		if (accept) {
			join(goal, caller.identityId(), "MEMBER");
		}
		db.sql("DELETE FROM travel.invitation WHERE invitation_id = ?").param(invitationId).update();
	}

	/** "Delete with data": the person's memberships, contributions and the goals they own (with their members). */
	@Transactional
	void deleteAll(UUID identityId) {
		db.sql("DELETE FROM travel.goal WHERE owner_id = ?").param(identityId).update();
		for (String table : List.of("contribution", "member", "budget_seen", "nudge_sent")) {
			db.sql("DELETE FROM travel." + table + " WHERE identity_id = ?").param(identityId).update();
		}
	}

	/** Called inside a transaction: the marker and the event are written together, once per kind and period. */
	void nudge(UUID identityId, String kind, String period, String text) {
		int fresh = db.sql("INSERT INTO travel.nudge_sent (identity_id, kind, period) VALUES (?, ?, ?) ON CONFLICT DO NOTHING")
			.params(identityId, kind, period).update();
		if (fresh == 1) {
			outbox.add("nudge.ready", 1, identityId, Map.of("recipient", identityId, "text", text, "topic", "TRAVEL",
				"expiresAt", clock.instant().plusSeconds(7 * 86_400), "url", "/travel"));
		}
	}

	// --- estimate -----------------------------------------------------------------------------------------------

	/** Cached on the goal; refreshed monthly (prices and routes move) or after a change. */
	private Estimate.Cost estimate(Row r) {
		if (r.estimate() != null && r.estimatedAt() != null && r.estimatedAt().isAfter(clock.instant().minusSeconds(30L * 86_400))) {
			return json.readValue(r.estimate(), Estimate.Cost.class);
		}
		Estimate.Country destination = countryRow(r.country());
		Optional<Outside.Place> to = outside.place(r.city(), r.country());
		Estimate.Cost cost;
		if (r.mode().equals("PLANE")) {
			cost = Estimate.plane(destination, r.nights(), r.travellers(), r.tickets());
		}
		else {
			cost = Estimate.car(destination, route(r, destination, to), r.nights(), r.travellers());
		}
		Integer best = r.bestMonth() != null ? r.bestMonth() : to.flatMap(outside::climate).map(Advice::bestMonth).orElse(null);
		db.sql("UPDATE travel.goal SET estimate = ?, estimated_at = now(), best_month = ? WHERE goal_id = ?")
			.params(json.writeValueAsString(cost), best, r.id()).update();
		return cost;
	}

	private Estimate.Route route(Row r, Estimate.Country destination, Optional<Outside.Place> to) {
		Optional<Outside.Place> from = outside.place(r.origin(), null);
		Optional<Outside.Road> road = from.isPresent() && to.isPresent() ? outside.road(from.get(), to.get()) : Optional.empty();
		if (road.isPresent()) {
			List<Estimate.Country> passed = countries().stream().filter(c -> c.orsId() != null && road.get().countryIds().contains(c.orsId())).toList();
			return new Estimate.Route(road.get().km(), passed, road.get().ferry(), false);
		}
		// No route service: straight line x 1.3, charges of the destination only.
		int km = from.isPresent() && to.isPresent() ? Estimate.roadKm(from.get().lat(), from.get().lon(), to.get().lat(), to.get().lon()) : 0;
		return new Estimate.Route(km, List.of(destination), false, true);
	}

	// --- helpers ------------------------------------------------------------------------------------------------

	private record Valid(String city, String country, String origin, String month, int nights, int travellers, String mode, int remind) {
	}

	private Valid valid(NewGoal g) {
		String city = text(g.city(), "Where to? (a city)");
		String country = g.country() == null ? "" : g.country().trim().toUpperCase(java.util.Locale.ROOT);
		if (db.sql("SELECT count(*) FROM travel.country WHERE code = ?").param(country).query(Long.class).single() == 0) {
			throw new IllegalArgumentException("Pick a country from the list.");
		}
		String origin = g.origin() == null || g.origin().isBlank() ? "Sofia" : text(g.origin(), "From where?");
		YearMonth month;
		try {
			month = YearMonth.parse(g.month());
		}
		catch (Exception e) {
			throw new IllegalArgumentException("Which month? (like 2027-05)");
		}
		if (month.isBefore(YearMonth.now(clock))) {
			throw new IllegalArgumentException("That month has passed.");
		}
		if (g.startDate() != null && !YearMonth.from(g.startDate()).equals(month)) {
			throw new IllegalArgumentException("The start date must be in the trip's month.");
		}
		int nights = g.nights() == null ? 0 : g.nights();
		int travellers = g.travellers() == null ? 1 : g.travellers();
		if (nights < 1 || nights > 60 || travellers < 1 || travellers > 12) {
			throw new IllegalArgumentException("Nights 1–60, travellers 1–12.");
		}
		String mode = g.mode() == null ? "PLANE" : g.mode().toUpperCase(java.util.Locale.ROOT);
		if (!mode.equals("PLANE") && !mode.equals("CAR")) {
			throw new IllegalArgumentException("By plane or by car?");
		}
		int remind = g.remindMonths() == null ? 3 : g.remindMonths();
		if (remind < 0 || remind > 12) {
			throw new IllegalArgumentException("Remind 0–12 months before.");
		}
		return new Valid(city, country, origin, month.toString(), nights, travellers, mode, remind);
	}

	private static String text(String value, String question) {
		String v = value == null ? "" : value.trim();
		if (v.isEmpty() || v.length() > 100) {
			throw new IllegalArgumentException(question);
		}
		return v;
	}

	private void join(UUID goal, UUID person, String role) {
		db.sql("""
				INSERT INTO travel.member (goal_id, identity_id, role, position)
				VALUES (?, ?, ?, (SELECT coalesce(max(position), 0) + 1 FROM travel.member WHERE identity_id = ?))
				ON CONFLICT DO NOTHING
				""").params(goal, person, role, person).update();
	}

	private String role(UUID me, UUID goal) {
		return db.sql("SELECT role FROM travel.member WHERE goal_id = ? AND identity_id = ?").params(goal, me).query(String.class)
			.optional().orElseThrow(Errors.NotFound::new);
	}

	private void owned(UUID me, UUID goal) {
		if (!role(me, goal).equals("OWNER")) {
			throw new Errors.NotFound();
		}
	}

	private Map<UUID, BigDecimal> sums(String sql, UUID me) {
		Map<UUID, BigDecimal> result = new HashMap<>();
		db.sql(sql).param(me).query((rs, n) -> result.put(rs.getObject(1, UUID.class), rs.getBigDecimal(2))).list();
		return result;
	}

	private Estimate.Country countryRow(String code) {
		return db.sql("SELECT code, name, ors_id, flight, hotel, food, fuel, vignette, ferry FROM travel.country WHERE code = ?").param(code)
			.query(this::country).single();
	}

	private String countryName(String code) {
		return countryRow(code).name();
	}

	private Estimate.Country country(ResultSet rs, int n) throws SQLException {
		return new Estimate.Country(rs.getString(1), rs.getString(2), (Integer) rs.getObject(3), rs.getBigDecimal(4), rs.getBigDecimal(5),
			rs.getBigDecimal(6), rs.getBigDecimal(7), rs.getBigDecimal(8), rs.getBigDecimal(9));
	}

	private Row row(ResultSet rs, int n) throws SQLException {
		return new Row(rs.getObject("goal_id", UUID.class), rs.getObject("owner_id", UUID.class), rs.getString("city"), rs.getString("country"),
			rs.getString("origin"), rs.getString("month"), rs.getObject("start_date", LocalDate.class), rs.getInt("nights"), rs.getInt("travellers"),
			rs.getString("mode"), rs.getInt("remind_months"), rs.getBigDecimal("tickets"), rs.getString("estimate"),
			rs.getTimestamp("estimated_at") == null ? null : rs.getTimestamp("estimated_at").toInstant(), (Integer) rs.getObject("best_month"));
	}

}
