package dev.lifestyle.travel;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

/**
 * Who is calling, as a Platform Identity: asked from identity-service {@code /me} with the caller's own token and
 * remembered briefly. identity-service answers 403 for blocked or deleted people, so they are refused here too within
 * the cache time. Same contract as food-service's People; here the answer also carries the email from the caller's own
 * token (identity-service passes it on, never stores it), which is how invitations find their person.
 */
@Component
class People {

	record Caller(UUID identityId, String email) {
	}

	private record Known(Caller caller, Instant until) {
	}

	private record Me(UUID identityId, String email) {
	}

	private final RestClient http;

	private final Duration ttl;

	private final Clock clock;

	private final Map<String, Known> known = new ConcurrentHashMap<>();

	People(@Value("${identity.url}") String url, @Value("${identity.cache}") Duration ttl, Clock clock,
			RestClient.Builder builder) {
		// The auto-configured builder: the call to identity-service is part of the caller's trace (ADR-026).
		this.http = builder.baseUrl(url).build();
		this.ttl = ttl;
		this.clock = clock;
	}

	UUID identityId(Jwt jwt) {
		return caller(jwt).identityId();
	}

	Caller caller(Jwt jwt) {
		String subject = jwt.getSubject();
		if (subject == null) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN);
		}
		Instant now = clock.instant();
		Known hit = known.get(subject);
		if (hit != null && now.isBefore(hit.until())) {
			return hit.caller();
		}
		Me me;
		try {
			me = http.get().uri("/me").header("Authorization", "Bearer " + jwt.getTokenValue()).retrieve().body(Me.class);
		}
		catch (HttpClientErrorException e) {
			known.remove(subject);
			throw new ResponseStatusException(HttpStatus.FORBIDDEN);
		}
		if (me == null) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN);
		}
		// shortcut: the cache is only bounded by clearing it; fine for a household, use Caffeine if people ever number thousands.
		if (known.size() > 10_000) {
			known.clear();
		}
		Caller caller = new Caller(me.identityId(), me.email());
		known.put(subject, new Known(caller, now.plus(ttl)));
		return caller;
	}

}
