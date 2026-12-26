package dev.lifestyle.travel;

import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
class Errors {

	/** An id that does not exist for this person; another person's id looks exactly like a missing one. */
	static class NotFound extends RuntimeException {
	}

	// Input checks throw IllegalArgumentException with our own message, safe to show.
	@ExceptionHandler(IllegalArgumentException.class)
	@ResponseStatus(HttpStatus.BAD_REQUEST)
	Map<String, String> badInput(IllegalArgumentException e) {
		return Map.of("error", e.getMessage());
	}

	@ExceptionHandler(NotFound.class)
	@ResponseStatus(HttpStatus.NOT_FOUND)
	void notFound() {
	}

}
