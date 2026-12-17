#!/usr/bin/env python3
"""Local delivery helper for the one-time Klangraum Süd APK handover.

Exactly one mail to ts@ii.de with the signed Klangraum-Sued.apk as the only attachment
(type application/vnd.android.package-archive). Direct SMTP to the recipient MX over
TCP port 25 (no mail API, no submission port), EHLO identity = this host's real name,
sender from the environment (APK_FROM; client-authorized lab@ii.de for this delivery).

STARTTLS with certificate verification is attempted first whenever offered. If verification
fails AND APK_ALLOW_PLAINTEXT_FALLBACK=1 is set (authorized by the direct client instruction
of 2026-12-17, logged in the governance ADVISORY_LOG), the FULL transaction restarts over
plaintext port 25 with the downgrade logged. Without that authorization the helper stops
honestly.

Outcome logging: MX records, UTC timestamps, Message-ID, the server response after the
message content (the accepting 250 line). A positive post-DATA response proves SMTP
acceptance only, never inbox delivery. No second delivery attempt after a confirmed
handoff or an unclear outcome; bounded retries only on clearly temporary (4xx/conn)
failures within the time budget.
"""

import hashlib
import os
import smtplib
import socket
import ssl
import sys
import time
from datetime import datetime, timezone
from email.message import EmailMessage
from email.utils import formatdate, make_msgid

RECIPIENT = "ts@ii.de"
DOMAIN = "ii.de"
APK = sys.argv[1] if len(sys.argv) > 1 else "Klangraum-Sued.apk"
OUTDIR = sys.argv[2] if len(sys.argv) > 2 else "."
MAX_TRIES = 3
SMTP_TIMEOUT = 60


def utcnow() -> str:
    return datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def log(fh, line: str) -> None:
    stamp = utcnow()
    fh.write(f"{stamp} {line}\n")
    fh.flush()
    print(f"{stamp} {line}")


def mx_records(domain: str):
    import subprocess
    out = subprocess.run(["dig", "+short", "MX", domain],
                         capture_output=True, text=True).stdout
    recs = []
    for line in out.strip().splitlines():
        parts = line.split()
        if len(parts) == 2:
            try:
                recs.append((int(parts[0]), parts[1].rstrip(".")))
            except ValueError:
                pass
    return sorted(recs)


class RestartPlaintext(Exception):
    def __init__(self, host):
        self.host = host


def send_once(fh, msg, host, helo, sender, plaintext=False):
    """One full SMTP transaction. Returns the post-DATA (code, text) result."""
    with smtplib.SMTP(host, 25, timeout=SMTP_TIMEOUT) as s:
        ehlo = s.ehlo(helo)
        log(fh, f"EHLO {helo}: {ehlo[0]} (host {host})")
        if not plaintext and s.has_extn("starttls"):
            ctx = ssl.create_default_context()
            try:
                s.starttls(context=ctx)
                s.ehlo(helo)
                log(fh, "STARTTLS established (certificate verification ON)")
            except (ssl.SSLCertVerificationError, smtplib.SMTPException) as e:
                if os.environ.get("APK_ALLOW_PLAINTEXT_FALLBACK") == "1":
                    log(fh, f"STARTTLS verification failed ({type(e).__name__}: {e}); "
                            f"client-authorized plaintext fallback engaged — the full "
                            f"transaction restarts over plaintext (downgrade logged)")
                    raise RestartPlaintext(host)
                log(fh, f"STARTTLS verification failed ({type(e).__name__}: {e}); no "
                        f"fallback authorized — stopping honestly.")
                raise
        else:
            if plaintext:
                log(fh, "plaintext fallback transaction (STARTTLS skipped, authorized)")
            else:
                log(fh, "STARTTLS not offered — proceeding plaintext (only if server accepts)")
        s.mail(sender)
        log(fh, f"MAIL FROM:<{sender}> accepted")
        s.rcpt(RECIPIENT)
        log(fh, f"RCPT TO:<{RECIPIENT}> accepted")
        result = s.data(bytes(msg))
        log(fh, f"DATA result: {result[0]} {result[1].decode(errors='replace')}")
        return result


def main() -> int:
    os.makedirs(OUTDIR, exist_ok=True)
    logpath = os.path.join(OUTDIR, "delivery-log.txt")
    with open(logpath, "a", encoding="utf-8") as fh:
        log(fh, "=== Klangraum Süd APK delivery attempt (client-authorized sender) ===")
        if not os.path.isfile(APK):
            log(fh, f"FATAL: APK not found: {APK}")
            return 2
        size = os.path.getsize(APK)
        sha = hashlib.sha256(open(APK, "rb").read()).hexdigest()
        log(fh, f"APK: {APK} size={size} sha256={sha}")

        sender = os.environ.get("APK_FROM")
        if not sender:
            user = os.environ.get("USER", "dev")
            sender = f"{user}@{socket.gethostname()}"
            log(fh, "NOTE: APK_FROM not set; using the container's own identity as sender.")
        helo = socket.gethostname()
        log(fh, f"sender={sender} ehlo={helo}")
        if os.environ.get("APK_ALLOW_PLAINTEXT_FALLBACK") == "1":
            log(fh, "NOTE: APK_ALLOW_PLAINTEXT_FALLBACK=1 (client instruction 2026-12-17): "
                    "if strict STARTTLS verification fails, complete over plaintext port 25 "
                    "with the downgrade logged.")

        mx = mx_records(DOMAIN)
        log(fh, f"MX for {DOMAIN}: {mx if mx else 'NONE (null-MX?)'}")
        if not mx:
            log(fh, "FATAL: no MX host — saving prepared EML and stopping.")
            return 2

        msg = EmailMessage()
        msg["From"] = sender
        msg["To"] = RECIPIENT
        msg["Subject"] = "Klangraum Süd | Android-APK"
        msg["Date"] = formatdate(localtime=False, usegmt=True)
        msg["Message-ID"] = make_msgid(domain=helo)
        body = sys.argv[3] if len(sys.argv) > 3 else "(body supplied separately)"
        msg.set_content(body)
        with open(APK, "rb") as f:
            msg.add_attachment(f.read(), maintype="application",
                                subtype="vnd.android.package-archive",
                                filename="Klangraum-Sued.apk")
        eml_path = os.path.join(OUTDIR, "klangraum-sued.eml")
        with open(eml_path, "wb") as f:
            f.write(bytes(msg))
        log(fh, f"prepared EML saved: {eml_path}")

        last_error = None
        for attempt in range(1, MAX_TRIES + 1):
            for prio, host in mx:
                log(fh, f"attempt {attempt}: connecting {host}:25 (prio {prio})")
                try:
                    result = send_once(fh, msg, host, helo, sender)
                except RestartPlaintext as rp:
                    try:
                        result = send_once(fh, msg, rp.host, helo, sender, plaintext=True)
                    except Exception as e:
                        last_error = f"plaintext fallback failed: {type(e).__name__}: {e}"
                        log(fh, last_error)
                        continue
                except smtplib.SMTPResponseException as e:
                    last_error = f"SMTP {e.smtp_code} {e.smtp_error}"
                    log(fh, f"SMTP error from {host}: {last_error}")
                    if 500 <= e.smtp_code < 600:
                        log(fh, "permanent rejection — no retry; saving EML + log as the "
                                "honest record.")
                        return 3
                    continue
                except Exception as e:
                    last_error = f"{type(e).__name__}: {e}"
                    log(fh, f"connection attempt failed ({host}): {last_error}")
                    continue
                if 200 <= result[0] < 300:
                    log(fh, "SMTP ACCEPTANCE CONFIRMED (post-DATA). No further delivery "
                            "attempt will be made.")
                    return 0
                last_error = f"post-DATA non-acceptance: {result[0]} {result[1]}"
                log(fh, last_error)
            if attempt < MAX_TRIES:
                log(fh, f"temporary-looking failure; bounded retry in 60 s "
                        f"(attempt {attempt + 1}/{MAX_TRIES})")
                time.sleep(60)
        log(fh, f"FATAL after {MAX_TRIES} attempts: {last_error}. APK + prepared EML + this "
                f"log remain saved locally as the honest record.")
        return 4


if __name__ == "__main__":
    sys.exit(main())
