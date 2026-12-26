package dev.lifestyle.travel;

import java.util.Map;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.rabbitmq.RabbitMQContainer;
import org.testcontainers.utility.DockerImageName;

@TestConfiguration(proxyBeanMethods = false)
class TestcontainersConfiguration {

	/** Test queue that sees everything travel publishes. */
	static final String SEEN = "test.travel-events";

	@Bean
	@ServiceConnection
	PostgreSQLContainer postgresContainer() {
		return new PostgreSQLContainer(DockerImageName.parse("postgres:19"));
	}

	@Bean
	@ServiceConnection
	RabbitMQContainer rabbitContainer() {
		return new RabbitMQContainer(DockerImageName.parse("rabbitmq:4.4.2-management-alpine"));
	}

	/** The same shape as the broker definitions in platform-infrastructure, declared here because tests start empty. */
	@Bean
	Declarables topology() {
		TopicExchange identity = new TopicExchange("identity");
		TopicExchange travel = new TopicExchange("travel");
		Queue deletions = consumer(Events.DELETIONS);
		Queue seen = new Queue(SEEN);
		return new Declarables(identity, travel, deletions, seen,
			BindingBuilder.bind(deletions).to(identity).with("identity.deleted.v1"), bind(seen, travel));
	}

	private static Queue consumer(String name) {
		return QueueBuilder.durable(name).quorum().deliveryLimit(3).withArguments(Map.of("x-dead-letter-exchange", "dlx",
			"x-dead-letter-routing-key", name)).build();
	}

	private static Binding bind(Queue queue, TopicExchange exchange) {
		return BindingBuilder.bind(queue).to(exchange).with("#");
	}

}
