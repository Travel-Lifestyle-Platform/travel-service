package dev.lifestyle.travel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

/** Pure rules: no Spring, no database. */
class RulesTest {

	static Estimate.Country country(String code, String flight, String hotel, String food, String fuel, String vignette, String ferry) {
		return new Estimate.Country(code, code, null, new BigDecimal(flight), new BigDecimal(hotel), new BigDecimal(food), new BigDecimal(fuel),
			new BigDecimal(vignette), ferry == null ? null : new BigDecimal(ferry));
	}

	static final Estimate.Country BG = country("BG", "0", "60", "25", "1.30", "8", null);
	static final Estimate.Country RS = country("RS", "120", "60", "25", "1.60", "25", null);
	static final Estimate.Country IT = country("IT", "140", "110", "45", "1.85", "60", "90");

	@Test
	void planeTripCostsFlightsRoomsAndFood() {
		Estimate.Cost c = Estimate.plane(IT, 5, 3, null);
		assertEquals(new BigDecimal("420"), c.flights()); // 3 x 140
		assertEquals(new BigDecimal("1100"), c.stay()); // 2 rooms x 5 nights x 110
		assertEquals(new BigDecimal("810"), c.food()); // 6 days x 3 x 45
		assertEquals(new BigDecimal("2330"), c.total());
		// Real tickets replace the flight estimate.
		assertEquals(new BigDecimal("300"), Estimate.plane(IT, 5, 3, new BigDecimal("300")).flights());
	}

	@Test
	void carTripCostsFuelChargesAndFerryBothWays() {
		Estimate.Cost c = Estimate.car(IT, new Estimate.Route(1000, List.of(BG, RS, IT), true, false), 2, 2);
		// 2000 km x 7 l/100 km x average(1.30, 1.60, 1.85) = 140 l x 1.5833 = 221.67
		assertEquals(new BigDecimal("222"), c.fuel());
		assertEquals(new BigDecimal("186"), c.vignettes()); // (8 + 25 + 60) x 2
		assertEquals(new BigDecimal("180"), c.ferry()); // 90 each way
		assertEquals(new BigDecimal("0"), c.flights());
		assertEquals(1000, c.km());
	}

	@Test
	void straightLineIsAThirdLongerOnRoads() {
		int km = Estimate.roadKm(42.6977, 23.3219, 41.9028, 12.4964); // Sofia → Rome, ~890 km in a straight line
		assertTrue(km > 1100 && km < 1220, "got " + km);
	}

	@Test
	void goalsAreFundedInOrder() {
		UUID rome = UUID.randomUUID();
		UUID thai = UUID.randomUUID();
		var plan = Affordability.plan(List.of(new Affordability.Goal(rome, new BigDecimal("1200")), new Affordability.Goal(thai, new BigDecimal("2000"))),
			new BigDecimal("500"));
		assertEquals(3, plan.get(0).months());
		assertEquals(7, plan.get(1).months()); // 3200 / 500, after Rome
		assertNull(Affordability.goNow(plan));
		assertNull(Affordability.plan(List.of(new Affordability.Goal(rome, BigDecimal.TEN)), null).getFirst().months());

		var covered = Affordability.plan(List.of(new Affordability.Goal(thai, new BigDecimal("2000")), new Affordability.Goal(rome, BigDecimal.ZERO)),
			new BigDecimal("500"));
		assertTrue(covered.get(1).now());
		assertEquals(new Affordability.GoNow(rome, thai), Affordability.goNow(covered));
	}

	@Test
	void weatherInWords() {
		var days = List.of(new Outside.Day(LocalDate.of(2027, 5, 3), 24.4, 70), new Outside.Day(LocalDate.of(2027, 5, 4), 22, 10));
		assertEquals("Rome next week: up to 24 °C, rain likely on 1 day — take an umbrella.", Advice.week("Rome", days));
		assertEquals("Dubai next week: up to 35 °C — light clothes.", Advice.week("Dubai", List.of(new Outside.Day(LocalDate.of(2027, 5, 3), 35, 0))));
		double[][] months = new double[13][3];
		for (int m = 1; m <= 12; m++) {
			months[m] = new double[] { (10 + m) * 30.0, 30.0, 30 }; // highs 11..22 °C, same rain
		}
		months[7] = new double[] { 26 * 31.0, 10.0, 31 };
		assertEquals(7, Advice.bestMonth(months));
	}

}
