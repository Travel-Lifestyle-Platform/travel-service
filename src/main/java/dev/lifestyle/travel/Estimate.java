package dev.lifestyle.travel;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Collection;
import java.util.List;

/**
 * A rough trip cost from the per-country table (ADR-020: orientational, always shown with a marker). Pure: the route
 * (car) and the table rows come from outside.
 */
final class Estimate {

	/** A table row, EUR. */
	record Country(String code, String name, Integer orsId, BigDecimal flight, BigDecimal hotel, BigDecimal food,
			BigDecimal fuel, BigDecimal vignette, BigDecimal ferry) {
	}

	/** One way by road: distance, the countries passed (destination included) and whether a ferry is on the way. */
	record Route(int km, List<Country> countries, boolean ferry, boolean straightLine) {
	}

	/** EUR; {@code tickets} replaces the flights when the person entered what they really paid. */
	record Cost(BigDecimal flights, BigDecimal stay, BigDecimal food, BigDecimal fuel, BigDecimal vignettes, BigDecimal ferry,
			BigDecimal total, Integer km, boolean straightLine) {
	}

	/** Litres per 100 km for an average car. */
	static final BigDecimal CONSUMPTION = new BigDecimal("7.0");

	private Estimate() {
	}

	static Cost plane(Country destination, int nights, int travellers, BigDecimal tickets) {
		BigDecimal flights = tickets != null ? tickets : destination.flight().multiply(BigDecimal.valueOf(travellers));
		return cost(flights, destination, nights, travellers, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, null, false);
	}

	/** There and back: fuel for twice the distance at the average price of the countries passed, their road charges once each. */
	static Cost car(Country destination, Route route, int nights, int travellers) {
		BigDecimal km = BigDecimal.valueOf(route.km() * 2L);
		BigDecimal price = average(route.countries().stream().map(Country::fuel).toList(), destination.fuel());
		BigDecimal fuel = km.multiply(CONSUMPTION).divide(BigDecimal.valueOf(100), 6, RoundingMode.HALF_EVEN).multiply(price);
		BigDecimal vignettes = route.countries().stream().map(Country::vignette).reduce(BigDecimal.ZERO, BigDecimal::add)
			.multiply(BigDecimal.TWO);
		BigDecimal ferry = route.ferry() && destination.ferry() != null ? destination.ferry().multiply(BigDecimal.TWO) : BigDecimal.ZERO;
		return cost(BigDecimal.ZERO, destination, nights, travellers, fuel, vignettes, ferry, route.km(), route.straightLine());
	}

	private static Cost cost(BigDecimal flights, Country d, int nights, int travellers, BigDecimal fuel, BigDecimal vignettes,
			BigDecimal ferry, Integer km, boolean straightLine) {
		// One room for every two travellers; food for every day of the trip (nights + 1).
		int rooms = (travellers + 1) / 2;
		BigDecimal stay = d.hotel().multiply(BigDecimal.valueOf((long) rooms * nights));
		BigDecimal food = d.food().multiply(BigDecimal.valueOf((long) (nights + 1) * travellers));
		BigDecimal total = flights.add(stay).add(food).add(fuel).add(vignettes).add(ferry);
		return new Cost(round(flights), round(stay), round(food), round(fuel), round(vignettes), round(ferry), round(total), km,
			straightLine);
	}

	/** Without a route service: the straight line between the two places, 1.3 times longer on real roads. */
	static int roadKm(double lat1, double lon1, double lat2, double lon2) {
		double r = 6371;
		double dLat = Math.toRadians(lat2 - lat1);
		double dLon = Math.toRadians(lon2 - lon1);
		double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
				+ Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * Math.sin(dLon / 2) * Math.sin(dLon / 2);
		return (int) Math.round(2 * r * Math.asin(Math.sqrt(a)) * 1.3);
	}

	private static BigDecimal average(Collection<BigDecimal> values, BigDecimal fallback) {
		if (values.isEmpty()) {
			return fallback;
		}
		return values.stream().reduce(BigDecimal.ZERO, BigDecimal::add).divide(BigDecimal.valueOf(values.size()), 4, RoundingMode.HALF_EVEN);
	}

	private static BigDecimal round(BigDecimal v) {
		return v.setScale(0, RoundingMode.HALF_UP);
	}

}
