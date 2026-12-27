-- ADR-026: the W3C trace context of the transaction that wrote the event, so the event continues that trace.
ALTER TABLE travel.outbox ADD COLUMN traceparent text CHECK (length(traceparent) <= 100);
