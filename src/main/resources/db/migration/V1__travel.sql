-- Every person sees only goals they own or were invited to and accepted; statements are scoped by identity_id.

-- Rough per-country averages (EUR, 2026), seeded by hand and marked orientational everywhere they are shown (ADR-020).
-- flight: return ticket from Sofia per person; hotel: mid-range room per night; food: per person per day;
-- fuel: petrol per litre; vignette: road charges for passing through by car; ferry: a typical car ferry if one is needed.
-- ors_id: the country's id in openrouteservice route answers (countryinfo).
CREATE TABLE travel.country (
    code     char(2) PRIMARY KEY,
    name     text NOT NULL,
    ors_id   int UNIQUE,
    flight   numeric(8, 2) NOT NULL,
    hotel    numeric(8, 2) NOT NULL,
    food     numeric(8, 2) NOT NULL,
    fuel     numeric(6, 2) NOT NULL,
    vignette numeric(8, 2) NOT NULL,
    ferry    numeric(8, 2)
);
INSERT INTO travel.country (code, name, ors_id, flight, hotel, food, fuel, vignette, ferry) VALUES
    ('BG', 'Bulgaria', 30, 0, 60, 25, 1.30, 8, NULL),
    ('GR', 'Greece', 78, 120, 90, 40, 1.85, 25, 120),
    ('TR', 'Turkey', 206, 150, 70, 25, 1.40, 20, NULL),
    ('RO', 'Romania', 162, 120, 60, 25, 1.45, 7, NULL),
    ('RS', 'Serbia', 175, 120, 60, 25, 1.60, 25, NULL),
    ('MK', 'North Macedonia', 118, 150, 50, 20, 1.35, 10, NULL),
    ('AL', 'Albania', 2, 150, 55, 22, 1.80, 5, NULL),
    ('ME', 'Montenegro', 132, 160, 70, 30, 1.55, 5, NULL),
    ('XK', 'Kosovo', 106, 150, 50, 20, 1.40, 5, NULL),
    ('BA', 'Bosnia and Herzegovina', 23, 150, 55, 25, 1.50, 15, NULL),
    ('HR', 'Croatia', 49, 180, 100, 40, 1.50, 40, 60),
    ('SI', 'Slovenia', 180, 180, 100, 40, 1.55, 16, NULL),
    ('HU', 'Hungary', 88, 140, 70, 30, 1.55, 16, NULL),
    ('AT', 'Austria', 11, 180, 120, 45, 1.65, 13, NULL),
    ('DE', 'Germany', 74, 160, 110, 45, 1.80, 0, NULL),
    ('CH', 'Switzerland', 193, 220, 180, 70, 1.90, 42, NULL),
    ('IT', 'Italy', 97, 140, 110, 45, 1.85, 60, 90),
    ('FR', 'France', 70, 180, 120, 50, 1.85, 70, NULL),
    ('ES', 'Spain', 187, 200, 100, 40, 1.65, 30, NULL),
    ('PT', 'Portugal', 160, 250, 90, 35, 1.80, 30, NULL),
    ('NL', 'Netherlands', 200, 200, 140, 50, 2.00, 0, NULL),
    ('BE', 'Belgium', 17, 180, 120, 50, 1.80, 0, NULL),
    ('CZ', 'Czechia', 52, 150, 80, 30, 1.55, 12, NULL),
    ('SK', 'Slovakia', 179, 150, 70, 30, 1.60, 12, NULL),
    ('PL', 'Poland', 159, 150, 70, 28, 1.45, 15, NULL),
    ('GB', 'United Kingdom', 213, 220, 150, 55, 1.75, 0, 120),
    ('IE', 'Ireland', 94, 250, 140, 55, 1.80, 0, NULL),
    ('DK', 'Denmark', 53, 220, 150, 60, 1.95, 0, 60),
    ('CY', 'Cyprus', 51, 150, 90, 40, 1.45, 0, NULL),
    ('MT', 'Malta', 124, 180, 100, 40, 1.35, 0, NULL),
    ('GE', 'Georgia', 73, 250, 50, 20, 1.10, 0, NULL),
    ('MA', 'Morocco', 134, 300, 70, 25, 1.30, 0, NULL),
    ('EG', 'Egypt', 59, 450, 60, 20, 0.40, 0, NULL),
    ('AE', 'United Arab Emirates', 212, 450, 130, 45, 0.75, 0, NULL),
    ('TH', 'Thailand', 198, 800, 50, 20, 1.10, 0, NULL),
    ('JP', 'Japan', 100, 1100, 110, 40, 1.10, 0, NULL),
    ('US', 'United States', 214, 900, 160, 60, 0.90, 0, NULL);

-- A trip goal. The estimate is cached (routes cost quota) and refreshed monthly or when the goal changes.
CREATE TABLE travel.goal (
    goal_id        uuid PRIMARY KEY DEFAULT uuidv7(),
    owner_id       uuid NOT NULL,
    city           text NOT NULL CHECK (length(city) BETWEEN 1 AND 100),
    country        char(2) NOT NULL REFERENCES travel.country,
    origin         text NOT NULL DEFAULT 'Sofia' CHECK (length(origin) BETWEEN 1 AND 100),
    month          text NOT NULL CHECK (month ~ '^\d{4}-(0[1-9]|1[0-2])$'),
    start_date     date,
    nights         int NOT NULL CHECK (nights BETWEEN 1 AND 60),
    travellers     int NOT NULL CHECK (travellers BETWEEN 1 AND 12),
    mode           text NOT NULL CHECK (mode IN ('PLANE', 'CAR')),
    remind_months  int NOT NULL DEFAULT 3 CHECK (remind_months BETWEEN 0 AND 12),
    tickets        numeric(10, 2) CHECK (tickets >= 0),
    estimate       text,
    estimated_at   timestamptz,
    best_month     int CHECK (best_month BETWEEN 1 AND 12),
    created_at     timestamptz NOT NULL DEFAULT now()
);

-- Who has the goal in their list, in their own order. The owner is a member too.
CREATE TABLE travel.member (
    goal_id     uuid NOT NULL REFERENCES travel.goal ON DELETE CASCADE,
    identity_id uuid NOT NULL,
    role        text NOT NULL CHECK (role IN ('OWNER', 'MEMBER')),
    position    int NOT NULL,
    PRIMARY KEY (goal_id, identity_id)
);
CREATE INDEX member_by_person ON travel.member (identity_id);

-- Money put aside for a goal. Only the total is shown to the others; each person sees their own share.
CREATE TABLE travel.contribution (
    contribution_id uuid PRIMARY KEY DEFAULT uuidv7(),
    goal_id         uuid NOT NULL REFERENCES travel.goal ON DELETE CASCADE,
    identity_id     uuid NOT NULL,
    amount          numeric(10, 2) NOT NULL CHECK (amount > 0),
    at              timestamptz NOT NULL DEFAULT now()
);

-- An open invitation to a shared goal; the email is kept only until it is answered or for 30 days.
CREATE TABLE travel.invitation (
    invitation_id uuid PRIMARY KEY DEFAULT uuidv7(),
    goal_id       uuid NOT NULL REFERENCES travel.goal ON DELETE CASCADE,
    email         text NOT NULL,
    created_at    timestamptz NOT NULL DEFAULT now(),
    UNIQUE (goal_id, email)
);
CREATE INDEX invitation_by_email ON travel.invitation (email);

-- What Finance said was left per month last time: a change of more than 10% re-evaluates and tells the person.
CREATE TABLE travel.budget_seen (
    identity_id uuid PRIMARY KEY,
    left_eur    numeric(12, 2) NOT NULL,
    seen_at     timestamptz NOT NULL DEFAULT now()
);

-- Nudges (ADR-022) published once per kind and period.
CREATE TABLE travel.nudge_sent (
    identity_id uuid NOT NULL,
    kind        text NOT NULL,
    period      text NOT NULL,
    sent_at     timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (identity_id, kind, period)
);

-- Transactional outbox (ADR-023).
CREATE TABLE travel.outbox (
    event_id    uuid PRIMARY KEY,
    exchange    text NOT NULL,
    routing_key text NOT NULL,
    body        text NOT NULL,
    created_at  timestamptz NOT NULL DEFAULT now()
);
