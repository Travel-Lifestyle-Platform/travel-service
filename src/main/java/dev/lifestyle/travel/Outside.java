package dev.lifestyle.travel;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import tools.jackson.databind.JsonNode;

/**
 * Everything Travel asks outside the platform, all free (ADR-020): places, forecasts and climate from Open-Meteo (no
 * key), car routes from openrouteservice (free key; without it the caller falls back to a straight line), and the
 * derived "left per month" from finance-service with the person's own token (ADR-010).
 */
@Component
class Outside {

	record Place(double lat, double lon) {
	}

	/** Raw route: km one way, the openrouteservice ids of the countries passed, a ferry on the way. */
	record Road(int km, Set<Integer> countryIds, boolean ferry) {
	}

	/** One forecast day. */
	record Day(LocalDate date, double maxTemp, int rainChance) {
	}

	private static final Logger log = LoggerFactory.getLogger(Outside.class);

	private static final int FERRY = 9; // openrouteservice waytype

	private final RestClient geocode;

	private final RestClient forecast;

	private final RestClient climate;

	private final RestClient ors;

	private final RestClient finance;

	private final String orsKey;

	Outside(@Value("${travel.geocode-url}") String geocodeUrl, @Value("${travel.forecast-url}") String forecastUrl,
			@Value("${travel.climate-url}") String climateUrl, @Value("${travel.ors-url}") String orsUrl,
			@Value("${travel.ors-key}") String orsKey, @Value("${finance.url}") String financeUrl) {
		this.geocode = RestClient.create(geocodeUrl);
		this.forecast = RestClient.create(forecastUrl);
		this.climate = RestClient.create(climateUrl);
		this.ors = RestClient.create(orsUrl);
		this.finance = RestClient.create(financeUrl);
		this.orsKey = orsKey;
	}

	Optional<Place> place(String city, String countryCode) {
		try {
			JsonNode answer = geocode.get().uri(u -> {
				u.path("/v1/search").queryParam("name", city).queryParam("count", 1).queryParam("language", "en");
				if (countryCode != null) {
					u.queryParam("countryCode", countryCode);
				}
				return u.build();
			}).retrieve().body(JsonNode.class);
			JsonNode first = answer == null ? null : answer.path("results").path(0);
			if (first == null || first.isMissingNode()) {
				return Optional.empty();
			}
			return Optional.of(new Place(first.path("latitude").asDouble(), first.path("longitude").asDouble()));
		}
		catch (Exception e) {
			log.warn("place {} not found: {}", city, e.toString());
			return Optional.empty();
		}
	}

	boolean routes() {
		return !orsKey.isBlank();
	}

	Optional<Road> road(Place from, Place to) {
		if (!routes()) {
			return Optional.empty();
		}
		try {
			JsonNode answer = ors.post().uri("/v2/directions/driving-car").header("Authorization", orsKey)
				.contentType(MediaType.APPLICATION_JSON)
				.body(Map.of("coordinates", List.of(List.of(from.lon(), from.lat()), List.of(to.lon(), to.lat())),
					"extra_info", List.of("countryinfo", "waytype")))
				.retrieve().body(JsonNode.class);
			JsonNode route = answer.path("routes").path(0);
			int km = (int) Math.round(route.path("summary").path("distance").asDouble() / 1000);
			Set<Integer> countries = new HashSet<>();
			for (JsonNode v : route.path("extras").path("countryinfo").path("values")) {
				countries.add(v.path(2).asInt());
			}
			boolean ferry = false;
			for (JsonNode v : route.path("extras").path("waytypes").path("values")) {
				ferry |= v.path(2).asInt() == FERRY;
			}
			return km > 0 ? Optional.of(new Road(km, countries, ferry)) : Optional.empty();
		}
		catch (Exception e) {
			// Quota used up or the service down: the estimate falls back to a straight line, marked as such.
			log.warn("route not found: {}", e.toString());
			return Optional.empty();
		}
	}

	/** Up to 16 days ahead. */
	List<Day> forecast(Place p, LocalDate from, LocalDate to) {
		JsonNode daily = forecast.get().uri(u -> u.path("/v1/forecast").queryParam("latitude", p.lat()).queryParam("longitude", p.lon())
			.queryParam("daily", "temperature_2m_max,precipitation_probability_max").queryParam("timezone", "auto")
			.queryParam("start_date", from).queryParam("end_date", to).build()).retrieve().body(JsonNode.class).path("daily");
		List<Day> days = new ArrayList<>();
		for (int i = 0; i < daily.path("time").size(); i++) {
			days.add(new Day(LocalDate.parse(daily.path("time").path(i).asString()), daily.path("temperature_2m_max").path(i).asDouble(),
				daily.path("precipitation_probability_max").path(i).asInt()));
		}
		return days;
	}

	/** Mean daily maximum temperature and rain per month (index 1..12) from a climate model year. */
	Optional<double[][]> climate(Place p) {
		try {
			JsonNode daily = climate.get().uri(u -> u.path("/v1/climate").queryParam("latitude", p.lat()).queryParam("longitude", p.lon())
				.queryParam("start_date", "2025-01-01").queryParam("end_date", "2025-12-31").queryParam("models", "EC_Earth3P_HR")
				.queryParam("daily", "temperature_2m_max,precipitation_sum").build()).retrieve().body(JsonNode.class).path("daily");
			double[][] months = new double[13][3]; // [month][sum temp, sum rain, days]
			for (int i = 0; i < daily.path("time").size(); i++) {
				int m = LocalDate.parse(daily.path("time").path(i).asString()).getMonthValue();
				months[m][0] += daily.path("temperature_2m_max").path(i).asDouble();
				months[m][1] += daily.path("precipitation_sum").path(i).asDouble();
				months[m][2]++;
			}
			return months[1][2] == 0 ? Optional.empty() : Optional.of(months);
		}
		catch (Exception e) {
			log.warn("climate not found: {}", e.toString());
			return Optional.empty();
		}
	}

	/** What finance-service says is left per month for this person; empty without income or when it cannot be reached. */
	Optional<BigDecimal> leftPerMonth(String accessToken) {
		try {
			JsonNode answer = finance.get().uri("/available").header("Authorization", "Bearer " + accessToken).retrieve()
				.body(JsonNode.class);
			JsonNode left = answer == null ? null : answer.path("leftPerMonth");
			return left == null || left.isNull() || left.isMissingNode() ? Optional.empty() : Optional.of(left.decimalValue());
		}
		catch (Exception e) {
			log.warn("finance /available not reached: {}", e.toString());
			return Optional.empty();
		}
	}

}
