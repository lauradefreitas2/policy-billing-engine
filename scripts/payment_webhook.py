"""Sign a portfolio payment webhook; sending requires an explicit --send."""

import argparse
import hashlib
import hmac
import json
import os
from pathlib import Path
import sys
import time
from urllib.error import HTTPError, URLError
from urllib.parse import urlsplit
from urllib.request import HTTPRedirectHandler, Request, build_opener


def build_request(base_url, payload, secret, timestamp=None):
    url = urlsplit(base_url)
    local = url.hostname in {"localhost", "127.0.0.1", "::1"}
    if (url.scheme != "https" and not (url.scheme == "http" and local)) or not url.hostname:
        raise ValueError("Use HTTPS; HTTP is allowed only for localhost.")
    if url.username or url.password or url.query or url.fragment:
        raise ValueError("URL must not contain credentials, query parameters or fragments.")
    if len(secret) < 32:
        raise ValueError("PAYMENT_WEBHOOK_SECRET must contain at least 32 characters.")
    if len(payload) > 65_536:
        raise ValueError("Payload exceeds 64 KiB.")
    if not isinstance(json.loads(payload), dict):
        raise ValueError("Payload must be a JSON object.")
    timestamp = str(int(time.time()) if timestamp is None else timestamp)
    signature = hmac.new(secret.encode(), timestamp.encode() + b"." + payload, hashlib.sha256).hexdigest()
    return Request(base_url.rstrip("/") + "/api/v1/webhooks/payments", data=payload, method="POST",
                   headers={"Content-Type": "application/json", "X-Payment-Timestamp": timestamp,
                            "X-Payment-Signature": "sha256=" + signature})


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        raise URLError("Refusing to forward a signed payment to a redirect.")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--url", default="http://localhost:8080")
    parser.add_argument("--body", required=True, type=Path, help="JSON file; exact bytes are signed and sent")
    parser.add_argument("--send", action="store_true", help="Actually submit the payment (default: preview only)")
    args = parser.parse_args()
    try:
        request = build_request(args.url, args.body.read_bytes(), os.environ.get("PAYMENT_WEBHOOK_SECRET", ""))
        if not args.send:
            print(json.dumps({"url": request.full_url, "headers": dict(request.header_items()),
                              "body": request.data.decode("utf-8")}, indent=2))
            return 0
        with build_opener(NoRedirect()).open(request, timeout=15) as response:
            print(response.status)
            print(response.read().decode("utf-8"))
        return 0
    except HTTPError as error:
        print(f"HTTP {error.code}: {error.read().decode('utf-8')}", file=sys.stderr)
    except (ValueError, OSError, URLError) as error:
        print(str(error), file=sys.stderr)
    return 1


if __name__ == "__main__":
    sys.exit(main())
