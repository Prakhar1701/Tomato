"""HTTP, movement and observation helpers for the Tomato simulator."""

from collections import Counter
from dataclasses import dataclass, field
import hashlib
import hmac
import json
import math
import threading
import time
from urllib.error import HTTPError, URLError
from urllib.parse import urlsplit
from urllib.request import HTTPRedirectHandler, Request, build_opener


class SimulationError(RuntimeError):
    pass


class ApiError(SimulationError):
    def __init__(self, status, code, method, path):
        self.status = status
        self.code = code
        super().__init__(f"{method} {path} returned HTTP {status} {code}")


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def encode_json(value):
    return json.dumps(value, separators=(",", ":"), allow_nan=False).encode("utf-8")


def payment_signature(secret, raw_body, timestamp=None):
    stamp = str(int(time.time()) if timestamp is None else timestamp)
    digest = hmac.new(secret.encode("utf-8"), stamp.encode("ascii") + b"." + raw_body,
                      hashlib.sha256).hexdigest()
    return f"t={stamp},v1={digest}"


class ApiClient:
    def __init__(self, base_url, timeout=5):
        parsed = urlsplit(base_url)
        if parsed.scheme not in ("http", "https") or not parsed.hostname or parsed.username \
                or parsed.password or parsed.query or parsed.fragment:
            raise ValueError("base-url must be an HTTP(S) URL without credentials, query or fragment")
        if not math.isfinite(timeout) or timeout <= 0:
            raise ValueError("HTTP timeout must be positive")
        self.base_url = base_url.rstrip("/")
        self.timeout = timeout
        self.lock = threading.Lock()
        self.requests = 0
        self.responses = Counter()

    def request(self, method, path, token=None, payload=None, raw=None, headers=None, expected=200):
        data = encode_json(payload) if payload is not None else raw
        outgoing = {"Accept": "application/json", **(headers or {})}
        if token:
            outgoing["Authorization"] = "Bearer " + token
        if data is not None:
            outgoing["Content-Type"] = "application/json"
        request = Request(self.base_url + path, data=data, headers=outgoing, method=method)
        with self.lock:
            self.requests += 1
        try:
            # An opener per request avoids sharing mutable HTTP handlers between workers.
            with build_opener(NoRedirect()).open(request, timeout=self.timeout) as response:
                status = response.status
                body = response.read()
        except HTTPError as error:
            with self.lock:
                self.responses[str(error.code)] += 1
            try:
                code = json.loads(error.read()).get("error", {}).get("code", "HTTP_ERROR")
            except (ValueError, AttributeError):
                code = "HTTP_ERROR"
            finally:
                error.close()
            raise ApiError(error.code, code, method, path) from None
        except (URLError, OSError, TimeoutError):
            # Exclude raw headers and credentials from console output and reports.
            raise SimulationError(f"{method} {path} failed or timed out") from None
        with self.lock:
            self.responses[str(status)] += 1
        if status != expected:
            raise ApiError(status, "UNEXPECTED_STATUS", method, path)
        try:
            result = json.loads(body)
        except ValueError:
            raise SimulationError(f"{method} {path} returned non-JSON data") from None
        if not isinstance(result, dict):
            raise SimulationError(f"{method} {path} returned an unexpected JSON shape")
        return result

    def metrics(self):
        with self.lock:
            return {"http_requests": self.requests, "http_responses": dict(self.responses)}


@dataclass(frozen=True)
class Point:
    lat: float
    lng: float

    def payload(self):
        return {"lat": round(self.lat, 7), "lng": round(self.lng, 7)}


def offset(origin, east, north):
    return Point(origin.lat + north / 111_195,
                 origin.lng + east / (111_195 * math.cos(math.radians(origin.lat))))


def distance(a, b):
    dy = math.sin(math.radians(b.lat - a.lat) / 2)
    dx = math.sin(math.radians(b.lng - a.lng) / 2)
    value = dy * dy + math.cos(math.radians(a.lat)) * math.cos(math.radians(b.lat)) * dx * dx
    return 12_742_000 * math.asin(math.sqrt(min(1, max(0, value))))


def move_toward(start, target, meters):
    length = distance(start, target)
    if length == 0 or meters >= length:
        return target
    if meters <= 0:
        return start
    fraction = meters / length
    return Point(start.lat + (target.lat - start.lat) * fraction,
                 start.lng + (target.lng - start.lng) * fraction)


@dataclass(frozen=True)
class Actor:
    id: str
    token: str = field(repr=False)


@dataclass
class Order:
    id: str
    customer: Actor
    restaurant: Actor
    delivery: Point
    ready_started: float = 0
    ready: bool = False
    owner: str | None = None
    picked_up: bool = False
    delivered: bool = False


@dataclass
class Rider:
    actor: Actor
    capacity: int
    position: Point
    index: int
    active: list = field(default_factory=list)
    pings: int = 0
    moves: int = 0
    last_ping: float = 0
    max_gap: float = 0
    max_active: int = 0


class World:
    """Protect observations shared by setup, rider and GPS threads."""
    def __init__(self, riders, pickup, expected_orders, started):
        self.riders = {r.actor.id: r for r in riders}
        self.pickup = pickup
        self.expected_orders = expected_orders
        self.started = started
        self.orders = {}
        self.lock = threading.RLock()
        self.counts = Counter()
        self.latencies = []
        self.foreign_offers = set()

    def register(self, order):
        with self.lock:
            if order.id in self.orders:
                raise SimulationError("Different creation keys produced the same order ID")
            self.orders[order.id] = order

    def increment(self, name):
        with self.lock:
            self.counts[name] += 1

    def ready_start(self, order_id, now):
        with self.lock:
            self.orders[order_id].ready_started = now

    def mark_ready(self, order_id):
        with self.lock:
            self.orders[order_id].ready = True

    def known(self, order_id):
        with self.lock:
            return order_id in self.orders

    def foreign(self, order_id, offer_id):
        with self.lock:
            self.foreign_offers.add((order_id, offer_id))

    def assigned(self, order_id, rider_id, now):
        with self.lock:
            order = self.orders[order_id]
            rider = self.riders[rider_id]
            if order.owner is not None and order.owner != rider_id:
                self.counts["double_assignment_violations"] += 1
                raise SimulationError("One order was successfully assigned to two riders")
            if order.owner is None:
                order.owner = rider_id
                rider.active.append(order_id)
                rider.max_active = max(rider.max_active, len(rider.active))
                if order.ready_started:
                    self.latencies.append(max(0, now - order.ready_started))
            if len(rider.active) > rider.capacity:
                self.counts["capacity_violations"] += 1
                raise SimulationError("A rider exceeded the returned capacity")

    def active(self, rider_id):
        with self.lock:
            rider = self.riders[rider_id]
            return [(order_id, self.orders[order_id].picked_up, self.orders[order_id].delivery)
                    for order_id in rider.active]

    def position(self, rider_id):
        with self.lock:
            return self.riders[rider_id].position

    def picked_up(self, order_id):
        with self.lock:
            self.orders[order_id].picked_up = True

    def delivered(self, order_id, rider_id):
        with self.lock:
            order = self.orders[order_id]
            if order.owner != rider_id or not order.picked_up:
                raise SimulationError("Delivery observation has an invalid owner or stage")
            order.delivered = True
            if order_id in self.riders[rider_id].active:
                self.riders[rider_id].active.remove(order_id)

    def next_position(self, rider_id, now, speed):
        with self.lock:
            rider = self.riders[rider_id]
            active = [self.orders[order_id] for order_id in rider.active]
            if any(not order.picked_up for order in active):
                target = self.pickup
            elif active:
                target = active[0].delivery
            else:
                angle = rider.index * 2 * math.pi / len(self.riders) + (now - self.started) * 0.1
                target = offset(self.pickup, 80 * math.cos(angle), 80 * math.sin(angle))
            elapsed = max(0, now - rider.last_ping) if rider.pings else 0
            return move_toward(rider.position, target, speed * elapsed)

    def pinged(self, rider_id, point, now):
        with self.lock:
            rider = self.riders[rider_id]
            if rider.pings:
                rider.max_gap = max(rider.max_gap, now - rider.last_ping)
                if distance(rider.position, point) > 0.1:
                    rider.moves += 1
            rider.position = point
            rider.last_ping = now
            rider.pings += 1

    def metrics(self):
        with self.lock:
            values = list(self.orders.values())
            fleet = list(self.riders.values())
            ordered = sorted(self.latencies)
            p95 = ordered[math.ceil(len(ordered) * 0.95) - 1] if ordered else None
            return {**dict(self.counts), "created": len(values), "ready": sum(o.ready for o in values),
                    "assigned": sum(o.owner is not None for o in values),
                    "picked_up": sum(o.picked_up for o in values), "delivered": sum(o.delivered for o in values),
                    "moving_riders": sum(r.moves > 0 for r in fleet), "location_pings": sum(r.pings for r in fleet),
                    "max_active_per_rider": max((r.max_active for r in fleet), default=0),
                    "max_ping_gap_seconds": round(max((r.max_gap for r in fleet), default=0), 3),
                    "ready_request_to_accept_p95_seconds": round(p95, 3) if p95 is not None else None,
                    "double_assignment_violations": self.counts["double_assignment_violations"],
                    "capacity_violations": self.counts["capacity_violations"],
                    "foreign_offers_seen": sum(order_id not in self.orders for order_id, _ in self.foreign_offers)}

    def complete(self):
        data = self.metrics()
        return data["created"] == data["ready"] == data["delivered"] == self.expected_orders \
            and data["moving_riders"] == len(self.riders)
