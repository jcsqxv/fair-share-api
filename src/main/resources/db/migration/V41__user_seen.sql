-- What a person has already been shown, such as the tour or a hint, so it isn't shown again on another
-- device. The names are the web app's own; the API gives them no meaning.
CREATE TABLE user_seen
(
    user_id UUID        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    name    VARCHAR(40) NOT NULL,
    PRIMARY KEY (user_id, name)
);
