CREATE TABLE orders (
  id BIGINT PRIMARY KEY,
  status VARCHAR(40)
);

CREATE TABLE order_items (
  id BIGINT PRIMARY KEY,
  order_id BIGINT
);

CREATE TABLE customers (
  id BIGINT PRIMARY KEY,
  name VARCHAR(100)
);

CREATE TABLE tags (
  id BIGINT PRIMARY KEY,
  label VARCHAR(100)
);

CREATE TABLE invoices (
  id BIGINT PRIMARY KEY,
  number VARCHAR(100)
);
