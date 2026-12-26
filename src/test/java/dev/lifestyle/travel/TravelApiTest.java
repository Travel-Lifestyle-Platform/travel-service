package dev.lifestyle.travel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.jayway.jsonpath.JsonPath;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * Real tokens, Postgres and RabbitMQ; identity-service, finance-service, Open-Meteo and openrouteservice are stand-ins
 * that answer like the real ones (the route answer is the real Sofia → Rome one, shortened).
 */
@SpringBootTest(properties = { "identity.cache=PT0S", "travel.outbox-delay=PT0.2S", "travel.ors-key=test" })
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class TravelApiTest {

	static final String ISSUER = "http://auth.test/application/o/platform-web/";

	static final String AUDIENCE = "platform-web";

	static final KeyPair KEYS = keys();

	/** subject → what Finance says is left per month (absent = no income). */
	static final Map<String, String> LEFT = new ConcurrentHashMap<>();

	static final Set<String> BLOCKED = ConcurrentHashMap.newKeySet();

	static final AtomicInteger ROUTES = new AtomicInteger();

	@DynamicPropertySource
	static void fakes(DynamicPropertyRegistry registry) throws Exception {
		byte[] jwks = new JWKSet(new RSAKey.Builder((RSAPublicKey) KEYS.getPublic()).keyID("test").build()).toString().getBytes();
		HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/jwks", ex -> send(ex, 200, new String(jwks)));
		server.createContext("/me", ex -> {
			String subject = subject(ex);
			if (BLOCKED.contains(subject)) {
				send(ex, 403, "");
			}
			else {
				send(ex, 200, "{\"identityId\":\"" + id(subject) + "\",\"status\":\"ACTIVE\",\"email\":\"" + subject.toLowerCase() + "@example.com\"}");
			}
		});
		server.createContext("/available", ex -> {
			String left = LEFT.get(subject(ex));
			send(ex, 200, "{\"leftPerMonth\":" + (left == null ? "null" : left) + ",\"rough\":true}");
		});
		server.createContext("/v1/search", ex -> {
			String q = ex.getRequestURI().getQuery();
			String latLon = q.contains("Sofia") ? "42.6977,\"longitude\":23.3219" : "41.9028,\"longitude\":12.4964";
			send(ex, 200, "{\"results\":[{\"latitude\":" + latLon + "}]}");
		});
		server.createContext("/v2/directions/driving-car", ex -> {
			ROUTES.incrementAndGet();
			send(ex, 200, """
					{"routes":[{"summary":{"distance":1675432.1,"duration":56880},
					"extras":{"countryinfo":{"values":[[0,10,30],[10,20,175],[20,30,49],[30,40,180],[40,50,97]]},
					"waytypes":{"values":[[0,50,1]]}}}]}""");
		});
		server.createContext("/v1/forecast", ex -> send(ex, 200, """
				{"daily":{"time":["2027-01-01","2027-01-02"],"temperature_2m_max":[24.2,21.0],"precipitation_probability_max":[80,20]}}"""));
		server.createContext("/v1/climate", ex -> {
			StringBuilder time = new StringBuilder();
			StringBuilder temp = new StringBuilder();
			StringBuilder rain = new StringBuilder();
			for (LocalDate d = LocalDate.of(2025, 1, 1); d.getYear() == 2025; d = d.plusDays(1)) {
				time.append(time.isEmpty() ? "" : ",").append('"').append(d).append('"');
				temp.append(temp.isEmpty() ? "" : ",").append(d.getMonthValue() == 6 ? 26 : 12);
				rain.append(rain.isEmpty() ? "" : ",").append(1);
			}
			send(ex, 200, "{\"daily\":{\"time\":[" + time + "],\"temperature_2m_max\":[" + temp + "],\"precipitation_sum\":[" + rain + "]}}");
		});
		server.start();
		String base = "http://127.0.0.1:" + server.getAddress().getPort();
		registry.add("identity.url", () -> base);
		registry.add("finance.url", () -> base);
		registry.add("travel.geocode-url", () -> base);
		registry.add("travel.forecast-url", () -> base);
		registry.add("travel.climate-url", () -> base);
		registry.add("travel.ors-url", () -> base);
		registry.add("spring.security.oauth2.resourceserver.jwt.jwk-set-uri", () -> base + "/jwks");
		registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", () -> ISSUER);
		registry.add("spring.security.oauth2.resourceserver.jwt.audiences", () -> AUDIENCE);
	}

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcClient db;

	@Autowired
	RabbitTemplate rabbit;

	@Autowired
	TravelNudges nudges;

	@Autowired
	Clock clock;

	String nextMonth() {
		return YearMonth.now(clock).plusMonths(2).toString();
	}

	@Test
	void noTokenNoAccessAndBlockedRefused() throws Exception {
		mvc.perform(get("/goals")).andExpect(status().isUnauthorized());
		mvc.perform(get("/actuator/health/readiness")).andExpect(status().isOk());
		Person p = new Person();
		BLOCKED.add(p.subject);
		p.call(get("/goals")).andExpect(status().isForbidden());
	}

	@Test
	void planeEstimateAndMonthsFromWhatIsLeft() throws Exception {
		Person p = new Person();
		LEFT.put(p.subject, "500");
		p.call(get("/countries")).andExpect(jsonPath("$[?(@.code == 'IT')].orsId").value(97));
		p.goal("Rome", "IT", "PLANE", 5, 2, null);
		p.call(get("/goals")).andExpect(jsonPath("$.leftPerMonth").value(500))
			.andExpect(jsonPath("$.goals[0].cost.flights").value(280)) // 2 x 140
			.andExpect(jsonPath("$.goals[0].cost.stay").value(550)) // 1 room x 5 x 110
			.andExpect(jsonPath("$.goals[0].cost.food").value(540)) // 6 days x 2 x 45
			.andExpect(jsonPath("$.goals[0].cost.total").value(1370))
			.andExpect(jsonPath("$.goals[0].months").value(3)).andExpect(jsonPath("$.goals[0].bestMonth").value(6));
	}

	@Test
	void carEstimateFromTheRealRouteAndCachedForAMonth() throws Exception {
		Person p = new Person();
		int before = ROUTES.get();
		p.goal("Rome", "IT", "CAR", 5, 2, null);
		p.call(get("/goals")).andExpect(jsonPath("$.goals[0].cost.km").value(1675))
			.andExpect(jsonPath("$.goals[0].cost.fuel").value(366)) // 3350 km x 7 l x avg(1.30, 1.60, 1.50, 1.55, 1.85)
			.andExpect(jsonPath("$.goals[0].cost.vignettes").value(298)) // (8 + 25 + 40 + 16 + 60) x 2
			.andExpect(jsonPath("$.goals[0].cost.total").value(1754)).andExpect(jsonPath("$.goals[0].cost.straightLine").value(false));
		p.call(get("/goals"));
		assertThat(ROUTES.get() - before).isEqualTo(1);
	}

	@Test
	void orderSavingsAndGoNow() throws Exception {
		Person p = new Person();
		LEFT.put(p.subject, "500");
		String thai = p.goal("Bangkok", "TH", "PLANE", 10, 1, null);
		String rome = p.goal("Rome", "IT", "PLANE", 2, 1, null);
		p.json(post("/goals/" + rome + "/contributions"), "{\"amount\":5000}").andExpect(status().isNoContent());
		p.call(get("/goals")).andExpect(jsonPath("$.goals[1].now").value(true)).andExpect(jsonPath("$.goNow.goal").value(rome))
			.andExpect(jsonPath("$.goNow.insteadOf").value(thai));
		p.json(put("/goals/order"), "{\"ids\":[\"" + rome + "\",\"" + thai + "\"]}").andExpect(status().isNoContent());
		p.call(get("/goals")).andExpect(jsonPath("$.goals[0].city").value("Rome")).andExpect(jsonPath("$.goNow").doesNotExist());
		p.json(put("/goals/" + rome + "/tickets"), "{\"amount\":150}").andExpect(status().isNoContent());
		p.call(get("/goals")).andExpect(jsonPath("$.goals[0].cost.flights").value(150));
		p.json(post("/goals"), "{\"city\":\"Rome\",\"country\":\"XX\",\"month\":\"" + nextMonth() + "\",\"nights\":2}").andExpect(status().isBadRequest());
		p.json(post("/goals"), "{\"city\":\"Rome\",\"country\":\"IT\",\"month\":\"2020-01\",\"nights\":2}").andExpect(status().isBadRequest());
	}

	@Test
	void sharedGoalByInvitationKeepsContributionsPrivate() throws Exception {
		Person alice = new Person("alice-" + UUID.randomUUID());
		Person bob = new Person("bob-" + UUID.randomUUID());
		Person carol = new Person("carol-" + UUID.randomUUID());
		String rome = alice.goal("Rome", "IT", "PLANE", 3, 2, null);
		alice.json(post("/goals/" + rome + "/invitations"), "{\"email\":\"" + bob.subject + "@Example.com\"}").andExpect(status().isAccepted());
		// Same answer for an email nobody has: no account disclosure.
		alice.json(post("/goals/" + rome + "/invitations"), "{\"email\":\"nobody-" + UUID.randomUUID() + "@example.com\"}").andExpect(status().isAccepted());
		carol.json(post("/goals/" + rome + "/invitations"), "{\"email\":\"x@example.com\"}").andExpect(status().isNotFound());

		String invitation = JsonPath.read(bob.call(get("/goals")).andExpect(jsonPath("$.invitations[0].city").value("Rome"))
			.andReturn().getResponse().getContentAsString(), "$.invitations[0].id");
		carol.call(post("/invitations/" + invitation + "/accept")).andExpect(status().isNotFound());
		bob.call(post("/invitations/" + invitation + "/accept")).andExpect(status().isNoContent());

		bob.json(post("/goals/" + rome + "/contributions"), "{\"amount\":100}").andExpect(status().isNoContent());
		alice.json(post("/goals/" + rome + "/contributions"), "{\"amount\":50}").andExpect(status().isNoContent());
		alice.call(get("/goals")).andExpect(jsonPath("$.goals[0].saved").value(150)).andExpect(jsonPath("$.goals[0].mine").value(50))
			.andExpect(jsonPath("$.goals[0].members").value(2)).andExpect(jsonPath("$.goals[0].owner").value(true));
		bob.call(get("/goals")).andExpect(jsonPath("$.goals[0].saved").value(150)).andExpect(jsonPath("$.goals[0].mine").value(100))
			.andExpect(jsonPath("$.goals[0].owner").value(false)).andExpect(jsonPath("$.invitations.length()").value(0));
		carol.json(post("/goals/" + rome + "/contributions"), "{\"amount\":1}").andExpect(status().isNotFound());
		bob.json(put("/goals/" + rome + "/tickets"), "{\"amount\":1}").andExpect(status().isNotFound()); // only the owner changes the goal

		// Bob leaves: his money goes with him, Alice keeps the goal.
		bob.call(delete("/goals/" + rome)).andExpect(status().isNoContent());
		alice.call(get("/goals")).andExpect(jsonPath("$.goals[0].saved").value(50)).andExpect(jsonPath("$.goals[0].members").value(1));
	}

	@Test
	void nudgesBookingWeatherAndBudgetChangeOnce() throws Exception {
		Person p = new Person();
		LEFT.put(p.subject, "500");
		LocalDate start = LocalDate.now(clock).plusDays(3);
		p.goal("Rome", "IT", "PLANE", 4, 1, start);
		p.call(get("/goals"));
		LEFT.put(p.subject, "300");
		drain();
		p.call(get("/goals"));
		nudges.daily();
		nudges.daily();
		List<String> texts = mine(p);
		assertThat(texts).hasSize(3).anyMatch(t -> t.startsWith("Time to book Rome"))
			.contains("Rome next week: up to 24 °C, rain likely on 1 day — take an umbrella.")
			.anyMatch(t -> t.startsWith("What you can put aside changed: Rome"));
	}

	@Test
	void identityDeletedRemovesEverything() throws Exception {
		Person p = new Person();
		String rome = p.goal("Rome", "IT", "PLANE", 2, 1, null);
		p.json(post("/goals/" + rome + "/contributions"), "{\"amount\":10}").andExpect(status().isNoContent());
		rabbit.send("identity", "identity.deleted.v1", MessageBuilder.withBody(("{\"identityId\":\"" + p.identityId + "\",\"data\":{}}").getBytes())
			.setContentType(MessageProperties.CONTENT_TYPE_JSON).build());
		await(() -> db.sql("SELECT count(*) FROM travel.goal WHERE owner_id = ?").param(p.identityId).query(Long.class).single() == 0
				&& db.sql("SELECT count(*) FROM travel.contribution WHERE identity_id = ?").param(p.identityId).query(Long.class).single() == 0);
	}

	// --- helpers ------------------------------------------------------------------------------------------------

	private void drain() {
		while (rabbit.receive(TestcontainersConfiguration.SEEN) != null) {
			// events of other tests
		}
	}

	private List<String> mine(Person p) {
		List<String> texts = new ArrayList<>();
		for (Message m; (m = rabbit.receive(TestcontainersConfiguration.SEEN, 2000)) != null;) {
			String json = new String(m.getBody(), StandardCharsets.UTF_8);
			if (json.contains(p.identityId.toString()) && json.contains("nudge.ready")) {
				texts.add(JsonPath.read(json, "$.data.text"));
			}
		}
		return texts;
	}

	private class Person {

		final String subject;

		final UUID identityId;

		Person() {
			this(UUID.randomUUID().toString());
		}

		Person(String subject) {
			this.subject = subject;
			this.identityId = id(subject);
		}

		ResultActions call(MockHttpServletRequestBuilder request) throws Exception {
			return mvc.perform(request.header("Authorization", "Bearer " + token(subject)));
		}

		ResultActions json(MockHttpServletRequestBuilder request, String body) throws Exception {
			return call(request.contentType(MediaType.APPLICATION_JSON).content(body));
		}

		String goal(String city, String country, String mode, int nights, int travellers, LocalDate start) throws Exception {
			String month = start == null ? nextMonth() : YearMonth.from(start).toString();
			String body = "{\"city\":\"" + city + "\",\"country\":\"" + country + "\",\"month\":\"" + month + "\",\"nights\":" + nights
					+ ",\"travellers\":" + travellers + ",\"mode\":\"" + mode + "\"" + (start == null ? "" : ",\"startDate\":\"" + start + "\"") + "}";
			return JsonPath.read(json(post("/goals"), body).andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.id");
		}

	}

	interface Check {

		boolean ok() throws Exception;

	}

	static void await(Check check) throws Exception {
		Instant until = Instant.now().plus(Duration.ofSeconds(10));
		while (Instant.now().isBefore(until)) {
			if (check.ok()) {
				return;
			}
			Thread.sleep(100);
		}
		throw new AssertionError("timed out");
	}

	static String subject(HttpExchange ex) {
		try {
			return SignedJWT.parse(ex.getRequestHeaders().getFirst("Authorization").substring(7)).getJWTClaimsSet().getSubject();
		}
		catch (Exception e) {
			return "";
		}
	}

	static void send(HttpExchange ex, int status, String body) throws java.io.IOException {
		byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
		ex.getResponseHeaders().add("Content-Type", "application/json");
		ex.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
		if (bytes.length > 0) {
			ex.getResponseBody().write(bytes);
		}
		ex.close();
	}

	static UUID id(String subject) {
		return UUID.nameUUIDFromBytes(subject.getBytes());
	}

	static String token(String subject) throws Exception {
		JWTClaimsSet claims = new JWTClaimsSet.Builder().issuer(ISSUER).audience(AUDIENCE).subject(subject).claim("scope", "openid profile email")
			.issueTime(new Date()).expirationTime(Date.from(Instant.now().plusSeconds(300))).build();
		SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("test").build(), claims);
		jwt.sign(new RSASSASigner((RSAPrivateKey) KEYS.getPrivate()));
		return jwt.serialize();
	}

	static KeyPair keys() {
		try {
			KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
			generator.initialize(2048);
			return generator.generateKeyPair();
		}
		catch (Exception e) {
			throw new IllegalStateException(e);
		}
	}

}
