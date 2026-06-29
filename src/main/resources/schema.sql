-- Business table our batch job writes into.
-- Spring Boot runs this automatically on startup because we set
-- spring.sql.init.mode=always (Postgres is not an embedded DB).
CREATE TABLE IF NOT EXISTS people (
    person_id  BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    first_name VARCHAR(255),
    last_name  VARCHAR(255)
);
