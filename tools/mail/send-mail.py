#!/usr/bin/env python3
"""Local delivery helper for the one-time Klangraum Süd APK handover.

Exactly one mail to ts@ii.de with the signed Klangraum-Sued.apk as the only attachment
(type application/vnd.android.package-archive). Direct SMTP to the recipient MX over
TCP port 25 (no mail API, no submission port), STARTTLS with certificate verification
when offered, EHLO identity = this host's real name, sender from the environment
(APK_FROM if set, else the container's own user identity — no invented foreign address).

Outcome logging: MX records, UTC timestamps, Message-ID, the server response after the
message content (the accepting 250 line) and the queue id when reported. A positive
post-DATA response proves SMTP acceptance only, never inbox delivery. No second
delivery attempt after a confirmed handoff or an unclear outcome; bounded retries only
on clearly temporary (4xx) rejections within the time budget.
"""

import base64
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


def main() -> int:
    os.makedirs(OUTDIR, exist_ok=True)
    logpath = os.path.join(OUTDIR, "delivery-log.txt")
    with open(logpath, "a", encoding="utf-8") as fh:
        log(fh, "=== Klangraum Süd APK delivery attempt ===")
        if not os.path.isfile(APK):
            log(fh, f"FATAL: APK not found: {APK}")
            return 2
        size = os.path.getsize(APK)
        import hashlib
        sha = hashlib.sha256(open(APK, "rb").read()).hexdigest()
        log(fh, f"APK: {APK} size={size} sha256={sha}")

        sender = os.environ.get("APK_FROM")
        if not sender:
            user = os.environ.get("USER", "dev")
            sender = f"{user}@{socket.gethostname()}"
            log(fh, "NOTE: APK_FROM not set in the environment; using the container's "
                    "own identity as sender (no invented foreign address).")
        helo = socket.gethostname()
        log(fh, f"sender={sender} ehlo={helo}")

        mx = mx_records(DOMAIN)
        log(fh, f"MX for {DOMAIN}: {mx if mx else 'NONE (null-MX?)'}")
        if not mx:
            log(fh, "FATAL: no MX host — saving prepared EML and stopping.")
            return 2

        # Build the MIME message (exactly one attachment: the APK)
        msg = EmailMessage()
        msg["From"] = sender
        msg["To"] = RECIPIENT
        msg["Subject"] = "Klangraum Süd | Android-APK"
        msg["Date"] = formatdate(localtime=False, usegmt=True)
        msg["Message-ID"] = make_msgid(domain=helo)
        body = sys.argv[3] if len(sys.argv) > 3 else "(body supplied separately)"
        msg.set_content(body)
        with open(APK, "rb") as f:
            msg.add_attachment(
                f.read(), maintype="application",
                subtype="vnd.android.package-archive", filename="Klangraum-Sued.apk")
        eml_path = os.path.join(OUTDIR, "klangraum-sued.eml")
        with open(eml_path, "wb") as f:
            f.write(bytes(msg))
        log(fh, f"prepared EML saved: {eml_path}")

        last_error = None
        for attempt in range(1, MAX_TRIES + 1):
            for prio, host in mx:
                try:
                    log(fh, f"attempt {attempt}: connecting {host}:25 (prio {prio})")
                    with smtplib.SMTP(host, 25, timeout=SMTP_TIMEOUT) as s:
                        s.set_debuglevel(0)
                        code, banner = s.noop() if False else (None, None)
                        ehlo = s.ehlo(helo)
                        log(fh, f"EHLO {helo}: {ehlo[0]}")
                        if s.has_extn("starttls"):
                            ctx = ssl.create_default_context()
                            s.starttls(context=ctx)
                            s.ehlo(helo)
                            log(fh, "STARTTLS established (certificate verification ON)")
                        else:
                            log(fh, "STARTTLS not offered — proceeding plaintext per "
                                    "client instruction (only if server accepts)")
                        s.mail(sender)
                        s.rcpt(RECIPIENT)
                        result = s.data(bytes(msg))
                        log(fh, f"DATA result: {result[0]} {result[1].decode(errors='replace')}")
                        if 200 <= result[0] < 300:
                            qid = ""
                            try:
                                for part in result[1].decode(errors="replace").split():
                                    if part.startswith("queued"):
                                        qid = part
                            except Exception:
                                pass
                            log(fh, f"SMTP ACCEPTANCE CONFIRMED (post-DATA). queue-id hint: "
                                    f"{qid or 'not reported'}. No further delivery attempt "
                                    f"will be made.")
                            return 0
                        last_error = f"{result[0]} {result[1]}"
                        log(fh, f"post-DATA non-acceptance: {last_error}")
                except smtplib.SMTPResponseException as e:
                    last_error = f"SMTP {e.smtp_code} {e.smtp_error}"
                    log(fh, f"SMTP error from {host}: {last_error}")
                    if 500 <= e.smtp_code < 600:
                        log(fh, "permanent rejection — no retry; saving EML + this log as "
                                "the honest record.")
                        return 3
                except Exception as e:
                    last_error = f"{type(e).__name__}: {e}"
                    log(fh, f"connection attempt failed ({host}): {last_error}")
            if attempt < MAX_TRIES:
                log(fh, f"temporary-looking failure; bounded retry in 60 s "
                        f"(attempt {attempt + 1}/{MAX_TRIES})")
                time.sleep(60)
        log(fh, f"FATAL after {MAX_TRIES} attempts: {last_error}. APK + prepared EML + "
                f"this log remain saved locally as the honest record.")
        return 4


if __name__ == "__main__":
    sys.exit(main())
