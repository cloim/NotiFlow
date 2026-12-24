-- One row per signed-in NotiFlow install. A push only reaches devices of the same Firebase uid.
CREATE TABLE IF NOT EXISTS devices (
  uid TEXT NOT NULL,
  device_id TEXT NOT NULL,
  name TEXT NOT NULL,
  token TEXT NOT NULL,
  app_version TEXT NOT NULL DEFAULT '',
  updated_at INTEGER NOT NULL,
  PRIMARY KEY (uid, device_id)
);

-- An FCM token belongs to one install; registering it again moves it to the new owner.
CREATE UNIQUE INDEX IF NOT EXISTS devices_token ON devices (token);

-- Pushes accepted per uid and UTC hour, for the hourly limit.
CREATE TABLE IF NOT EXISTS push_usage (
  uid TEXT NOT NULL,
  hour INTEGER NOT NULL,
  count INTEGER NOT NULL,
  PRIMARY KEY (uid, hour)
);
