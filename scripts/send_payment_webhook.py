#!/usr/bin/env python3
"""Send a mock-provider event using the evaluator's signing contract."""

import argparse
from decimal import Decimal, InvalidOperation
import hashlib
import hmac
import json
import os
import time
from urllib.error import HTTPError, URLError
from urllib.request import Request, urlopen
from uuid import UUID, uuid4


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("order_id", type=UUID)
    parser.add_argument("amount", type=Decimal)
    parser.add_argument("--event-id", default="evt_" + uuid4().hex)
    parser.add_argument("--base-url", default="http://localhost:8080")
    args = parser.parse_args()

    if not args.event_id.strip() or len(args.event_id) > 128:
        parser.error("event ID must be nonblank and at most 128 characters")
    amount = args.amount
    if not amount.is_finite() or amount <= 0 or amount > Decimal("9999999999.99"):
        parser.error("amount must be positive and fit NUMERIC(12,2)")
    try:
        normalized = amount.quantize(Decimal("0.01"))
    except InvalidOperation:
        parser.error("invalid amount")
    if normalized != amount:
        parser.error("amount must have at most two decimal places")

    secret = os.environ.get("PAYMENT_WEBHOOK_SECRET", "whsec_aiopen_r2_test")
    if not secret:
        parser.error("PAYMENT_WEBHOOK_SECRET cannot be blank")

    # Preserve the amount as a JSON number without converting it to a float.
    body = (
        '{"id":' + json.dumps(args.event_id)
        + ',"type":"payment.succeeded","data":{"order_id":'
        + json.dumps(str(args.order_id))
        + ',"amount":' + format(normalized, "f") + '}}'
    ).encode("utf-8")
    timestamp = str(int(time.time()))
    digest = hmac.new(secret.encode("utf-8"), timestamp.encode("ascii") + b"." + body,
                      hashlib.sha256).hexdigest()
    request = Request(args.base_url.rstrip("/") + "/api/payments/webhook", data=body,
                      headers={"Content-Type": "application/json",
                               "X-Signature": f"t={timestamp},v1={digest}"}, method="POST")
    try:
        with urlopen(request, timeout=15) as response:
            print("HTTP", response.status)
            print(response.read().decode("utf-8"))
    except HTTPError as error:
        print("HTTP", error.code)
        print(error.read().decode("utf-8"))
        raise SystemExit(1)
    except URLError as error:
        parser.exit(2, f"Request failed: {error.reason}\n")


if __name__ == "__main__":
    main()
