# DELIVERY-STATUS.md — Klangraum Süd email handover (final record)

**Status: DELIVERY NOT COMPLETED — no email was sent.** Honest record per the client fallback
clause, applied under the AUTO ON deputy ruling (see docs/ADVISORY_LOG.md of the governance
repo, entry 2026-12-17 "Deputy ruling: Klangraum Süd SMTP delivery").

## Facts (all UTC 2026-12-17)

- Recipient: ts@ii.de — MX: `mail.ii.de` (priority 10; single MX). Port 25 open, EHLO
  `pi-playground` accepted (250). No Null-MX.
- Sender (authorized, from the environment; no APK_FROM set): `dev@pi-playground` — no
  invented foreign address.
- The server OFFERS STARTTLS. Its certificate: self-signed (subject=issuer `C=DE, ST=Some-State,
  O=ii.de`), **expired since 2019-04-18**, SHA-256 fingerprint
  `DF:86:34:95:EF:81:89:8E:C1:80:E6:71:8F:76:30:36:0A:72:FA:50:E1:A2:69:AB:CA:E5:8E:6F:15:1C:44:CB`;
  NOT contained in the environment's CA bundle (150 certificates, none for ii.de).
- Three attempts with strict certificate verification → `SSLCertVerificationError:
  certificate verify failed: self-signed certificate` each time (full protocol log:
  `tools/mail/out/delivery-log.txt`).
- Binding rule: "Nutze STARTTLS mit Zertifikatsprüfung, falls angeboten" — the server offers
  it, so plaintext and verification-disabled TLS were both impermissible (deputy ruling,
  option A). No plaintext probe was performed (cannot make a plaintext path compliant).
  No further delivery attempts after this record.

## Locally preserved artifacts (the delivery payload)

- `Klangraum-Sued.apk` — the final signed installable APK, 41,980,953 bytes,
  SHA-256 `0e35255b3be961d290ec3f59c80ab3212ed0a5c781ff79f72b542eeb255a8f8d`
  (identical bytes as intended for the attachment; verified by aapt/apksigner, see TEST-REPORT.md)
- `tools/mail/out/klangraum-sued.eml` — the prepared complete MIME message
  (subject "Klangraum Süd | Android-APK", German body incl. the measured status, the APK as
  the only attachment, base64, application/vnd.android.package-archive)
- `tools/mail/out/delivery-log.txt` — full attempt protocol (MX, times, EHLO, cert errors)
- `tools/mail/mail-body.txt` — the message text as composed before the attempt

## How to complete the handover later

Install the environment's proper trust anchor for `mail.ii.de` (a current, non-expired
certificate chain for the receiving server, e.g. via `APK_FROM` + CA bundle extension or a
server-side cert renewal), then run:
`python3 tools/mail/send-mail.py Klangraum-Sued.apk tools/mail/out "$(cat tools/mail/mail-body.txt)"`
The helper re-does MX lookup, STARTTLS with certificate verification, logging, and the
bounded-retry policy; it refuses double delivery after a confirmed or unclear outcome.
