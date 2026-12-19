-- Migração inicial sintética
CREATE TABLE IF NOT EXISTS chat_message (
  id BIGINT PRIMARY KEY,
  title VARCHAR(200) NOT NULL
);

create table radar_config (
  id bigint primary key
);

CREATE UNLOGGED TABLE app.audit_log (
  id bigint primary key,
  actor varchar(80)
);

-- CREATE TABLE commented_fake (id bigint);

INSERT INTO notes (body) VALUES ('CREATE TABLE string_fake (id bigint);');
