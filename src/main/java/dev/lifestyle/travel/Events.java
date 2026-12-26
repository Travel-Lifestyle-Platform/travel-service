package dev.lifestyle.travel;

import java.util.UUID;

import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

import tools.jackson.databind.json.JsonMapper;

/** "Delete with data" (identity-service, ADR-023). Deleting twice is harmless. */
@Component
class Events {

	static final String DELETIONS = "travel.identity-deleted";

	private final Goals goals;

	private final JsonMapper json;

	Events(Goals goals, JsonMapper json) {
		this.goals = goals;
		this.json = json;
	}

	@RabbitListener(queues = DELETIONS)
	void deleted(byte[] body) {
		goals.deleteAll(UUID.fromString(json.readTree(body).required("identityId").asString()));
	}

}
