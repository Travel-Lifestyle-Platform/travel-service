package dev.lifestyle.travel;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class TravelController {

	record Amount(BigDecimal amount) {
	}

	record Email(String email) {
	}

	record Order(List<UUID> ids) {
	}

	private final Goals goals;

	private final People people;

	TravelController(Goals goals, People people) {
		this.goals = goals;
		this.people = people;
	}

	@GetMapping("/countries")
	List<Estimate.Country> countries() {
		return goals.countries();
	}

	/** Goals in the person's order with estimates and months until affordable, open invitations, and "go now?". */
	@GetMapping("/goals")
	Goals.Page page(@AuthenticationPrincipal Jwt jwt) {
		return goals.page(people.caller(jwt), jwt.getTokenValue());
	}

	@PostMapping("/goals")
	Map<String, UUID> create(@AuthenticationPrincipal Jwt jwt, @RequestBody Goals.NewGoal goal) {
		return Map.of("id", goals.create(people.identityId(jwt), goal));
	}

	@PutMapping("/goals/{id}")
	ResponseEntity<Void> change(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @RequestBody Goals.NewGoal goal) {
		goals.change(people.identityId(jwt), id, goal);
		return ResponseEntity.noContent().build();
	}

	@DeleteMapping("/goals/{id}")
	ResponseEntity<Void> remove(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
		goals.remove(people.identityId(jwt), id);
		return ResponseEntity.noContent().build();
	}

	@PutMapping("/goals/order")
	ResponseEntity<Void> order(@AuthenticationPrincipal Jwt jwt, @RequestBody Order order) {
		goals.order(people.identityId(jwt), order.ids() == null ? List.of() : order.ids());
		return ResponseEntity.noContent().build();
	}

	@PostMapping("/goals/{id}/contributions")
	ResponseEntity<Void> contribute(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @RequestBody Amount body) {
		goals.contribute(people.identityId(jwt), id, body.amount());
		return ResponseEntity.noContent().build();
	}

	@PutMapping("/goals/{id}/tickets")
	ResponseEntity<Void> tickets(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @RequestBody Amount body) {
		goals.tickets(people.identityId(jwt), id, body.amount());
		return ResponseEntity.noContent().build();
	}

	/** 202 whether or not someone has that email (no account disclosure). */
	@PostMapping("/goals/{id}/invitations")
	ResponseEntity<Void> invite(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @RequestBody Email body) {
		goals.invite(people.caller(jwt), id, body.email());
		return ResponseEntity.accepted().build();
	}

	@PostMapping("/invitations/{id}/accept")
	ResponseEntity<Void> accept(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
		goals.answer(people.caller(jwt), id, true);
		return ResponseEntity.noContent().build();
	}

	@PostMapping("/invitations/{id}/decline")
	ResponseEntity<Void> decline(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
		goals.answer(people.caller(jwt), id, false);
		return ResponseEntity.noContent().build();
	}

}
