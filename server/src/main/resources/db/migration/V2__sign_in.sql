-- Indexes for sign-in: OTP limits (LLD 4.5), sessions of a phone, phones and shops of a person.
CREATE INDEX otp_request_by_mobile ON otp_request (mobile, created_at);
CREATE INDEX otp_request_by_install ON otp_request (install_id, created_at);
CREATE INDEX otp_request_by_ip ON otp_request (ip, created_at);
CREATE INDEX otp_request_by_time ON otp_request (created_at);
CREATE INDEX session_by_device ON session (device_id);
CREATE INDEX device_by_user ON device (app_user_id);
CREATE INDEX membership_by_user ON membership (app_user_id);

-- A refused code is logged once for a request, so that nobody can fill the log with one.
ALTER TABLE otp_request ADD COLUMN refusal_logged boolean NOT NULL DEFAULT false;
