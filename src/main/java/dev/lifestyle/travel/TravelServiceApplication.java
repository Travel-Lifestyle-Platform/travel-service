package dev.lifestyle.travel;

import java.time.Clock;
import java.time.ZoneId;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class TravelServiceApplication {

	public static void main(String[] args) {
		SpringApplication.run(TravelServiceApplication.class, args);
	}

	// Trip months, reminders and "a week before" follow the person's calendar.
	@Bean
	Clock clock(@Value("${travel.zone}") String zone) {
		return Clock.system(ZoneId.of(zone));
	}

}
