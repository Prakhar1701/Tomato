#!/usr/bin/env python3
"""Create orders and move riders through Tomato's public HTTP APIs."""

import argparse
from concurrent.futures import ThreadPoolExecutor
from decimal import Decimal
import json
import math
import os
from pathlib import Path
import random
import threading
import time
from uuid import UUID, uuid4

from simulator_core import (Actor, ApiClient, ApiError, Order, Point, Rider,
                            SimulationError, World, distance, encode_json, offset, payment_signature)


def order_reply(reply, order_id, status, rider_id=None):
    try:
        total_matches = Decimal(str(reply.get("total"))) == Decimal("250.00")
    except (ArithmeticError, ValueError):
        total_matches = False
    if reply.get("id") != order_id or reply.get("status") != status or not total_matches:
        raise SimulationError("An order response has an unexpected identity, status or total")
    if rider_id is not None and reply.get("assigned_rider_id") != rider_id:
        raise SimulationError("The assigned rider in the order response does not match acceptance")


class Simulator:
    def __init__(self, args):
        self.args = args
        self.client = ApiClient(args.base_url, args.http_timeout)
        self.secret = os.environ.get("PAYMENT_WEBHOOK_SECRET", "whsec_aiopen_r2_test")
        if not self.secret.strip():
            raise ValueError("PAYMENT_WEBHOOK_SECRET cannot be blank")
        self.stop = threading.Event()
        self.run_id = uuid4().hex
        self.world = None
        self.started = 0

    def check_running(self):
        if self.stop.is_set():
            raise SimulationError("Simulation stopped")

    def create_order(self, index, customer, restaurant, delivery):
        self.check_running()
        reply = self.client.request("POST", "/api/orders", customer.token,
                payload={"restaurant_id": restaurant.id, "total": 250.00, "delivery": delivery.payload()},
                headers={"Idempotency-Key": f"sim-{self.run_id}-{index}"}, expected=201)
        order_id = str(UUID(reply["id"]))
        order_reply(reply, order_id, "PLACED")
        order = Order(order_id, customer, restaurant, delivery)
        self.world.register(order)
        self.check_running()
        raw = encode_json({"id": f"evt_sim_{self.run_id}_{index}", "type": "payment.succeeded",
                           "data": {"order_id": order_id, "amount": 250.00}})
        paid = self.client.request("POST", "/api/payments/webhook", raw=raw,
                headers={"X-Signature": payment_signature(self.secret, raw)})
        if paid.get("received") is not True:
            raise SimulationError("The payment webhook did not acknowledge the event")
        self.world.increment("paid")
        self.check_running()
        accepted = self.client.request("POST", f"/api/orders/{order_id}/status", restaurant.token,
                                       payload={"status": "ACCEPTED"})
        order_reply(accepted, order_id, "ACCEPTED")
        self.world.increment("restaurant_accepted")
        self.check_running()
        self.world.ready_start(order_id, time.monotonic())
        ready = self.client.request("POST", f"/api/orders/{order_id}/status", restaurant.token,
                                    payload={"status": "READY"})
        order_reply(ready, order_id, "READY")
        self.world.mark_ready(order_id)

    def ping(self, rider):
        self.check_running()
        point = self.world.next_position(rider.actor.id, time.monotonic(), self.args.speed_mps)
        reply = self.client.request("POST", f"/api/riders/{rider.actor.id}/location", rider.actor.token,
                                    payload=point.payload())
        if reply.get("id") != rider.actor.id or reply.get("online") is not True:
            raise SimulationError("A location ping was not accepted for its rider")
        location = reply.get("location") or {}
        try:
            stored = Point(float(location["lat"]), float(location["lng"]))
        except (KeyError, TypeError, ValueError):
            raise SimulationError("A location acknowledgement is missing its coordinates") from None
        if not math.isfinite(stored.lat) or not math.isfinite(stored.lng) or distance(stored, point) > 1:
            raise SimulationError("A location acknowledgement does not match the sent coordinates")
        self.world.pinged(rider.actor.id, stored, time.monotonic())

    def rider_tick(self, rider):
        self.check_running()
        reply = self.client.request("GET", f"/api/riders/{rider.actor.id}/offers", rider.actor.token)
        offers = reply.get("offers")
        if not isinstance(offers, list):
            raise SimulationError("The rider offers response is missing its offers list")
        for offer in offers:
            self.check_running()
            order_id, offer_id = offer["order_id"], offer["offer_id"]
            if not self.world.known(order_id):
                self.world.foreign(order_id, offer_id)
                continue
            try:
                assigned = self.client.request("POST", f"/api/riders/{rider.actor.id}/offers/{offer_id}/accept",
                                               rider.actor.token)
            except ApiError as error:
                if error.status == 409 and error.code in {
                        "OFFER_EXPIRED", "OFFER_CLOSED", "RIDER_OFFLINE", "RIDER_AT_CAPACITY"}:
                    self.world.increment("offer_conflicts")
                    continue
                raise
            order_reply(assigned, order_id, "READY", rider.actor.id)
            # Attempt every own offer; a local capacity filter would hide server over-assignment.
            self.world.assigned(order_id, rider.actor.id, time.monotonic())

        for order_id, picked_up, delivery in self.world.active(rider.actor.id):
            self.check_running()
            if not picked_up and distance(self.world.position(rider.actor.id), self.world.pickup) <= 3:
                picked = self.client.request("POST", f"/api/orders/{order_id}/status", rider.actor.token,
                                             payload={"status": "PICKED_UP"})
                order_reply(picked, order_id, "PICKED_UP", rider.actor.id)
                self.world.picked_up(order_id)
            # The next tick observes newly picked-up work and follows its delivery point.
            elif picked_up and distance(self.world.position(rider.actor.id), delivery) <= 3:
                delivered = self.client.request("POST", f"/api/orders/{order_id}/status", rider.actor.token,
                                                payload={"status": "DELIVERED"})
                order_reply(delivered, order_id, "DELIVERED", rider.actor.id)
                self.world.delivered(order_id, rider.actor.id)

    def actor(self, row):
        actor_id = str(UUID(row["id"]))
        if not isinstance(row.get("token"), str) or not row["token"]:
            raise SimulationError("Actor provisioning returned a missing token")
        return Actor(actor_id, row["token"])

    def verify(self, deadline):
        def read(order):
            if time.monotonic() >= deadline:
                raise SimulationError("Simulation deadline reached during final order verification")
            reply = self.client.request("GET", f"/api/orders/{order.id}", order.customer.token)
            order_reply(reply, order.id, "DELIVERED", order.owner)
        with ThreadPoolExecutor(max_workers=self.args.workers) as checks:
            for job in [checks.submit(read, order) for order in self.world.orders.values()]:
                job.result()

    def run(self):
        self.started = time.monotonic()
        deadline = self.started + self.args.timeout_seconds
        origin = Point(self.args.lat, self.args.lng)
        response = self.client.request("POST", "/api/eval/actors", payload={
            "riders": self.args.riders, "restaurants": self.args.restaurants,
            "customers": self.args.customers, "near": origin.payload(), "rider_capacity": self.args.capacity})
        for name, count in [("riders", self.args.riders), ("restaurants", self.args.restaurants),
                            ("customers", self.args.customers)]:
            if not isinstance(response.get(name), list) or len(response[name]) != count:
                raise SimulationError("Actor provisioning returned incorrect counts")
        restaurants = [self.actor(row) for row in response["restaurants"]]
        customers = [self.actor(row) for row in response["customers"]]
        riders = []
        for index, row in enumerate(response["riders"]):
            if type(row.get("capacity")) is not int or row["capacity"] != self.args.capacity:
                raise SimulationError("Actor provisioning returned incorrect rider capacity")
            angle = index * 2 * math.pi / self.args.riders
            riders.append(Rider(self.actor(row), row["capacity"],
                                offset(origin, 80 * math.cos(angle), 80 * math.sin(angle)), index))
        identities = [actor.id for actor in restaurants + customers] + [rider.actor.id for rider in riders]
        if len(identities) != len(set(identities)):
            raise SimulationError("Actor provisioning returned duplicate identities")
        self.world = World(riders, origin, self.args.orders, self.started)
        random_source = random.Random(self.args.seed)
        setup = ThreadPoolExecutor(max_workers=self.args.workers, thread_name_prefix="orders")
        riding = ThreadPoolExecutor(max_workers=self.args.workers, thread_name_prefix="riders")
        gps = ThreadPoolExecutor(max_workers=self.args.workers, thread_name_prefix="locations")
        creation = []
        rider_jobs = {}
        ping_jobs = []
        try:
            # Initial live pings are required; provisioning seed coordinates alone leaves riders offline.
            for job in [gps.submit(self.ping, rider) for rider in riders]:
                job.result()
            for index in range(self.args.orders):
                angle = random_source.uniform(0, 2 * math.pi)
                length = random_source.uniform(120, 240)
                target = offset(origin, length * math.cos(angle), length * math.sin(angle))
                creation.append(setup.submit(self.create_order, index, customers[index % len(customers)],
                                             restaurants[index % len(restaurants)], target))
            next_ping = time.monotonic() + 5
            next_poll = time.monotonic()
            next_progress = time.monotonic()
            while not self.world.complete():
                now = time.monotonic()
                if now >= deadline:
                    raise SimulationError("Simulation deadline reached before all deliveries and rider movements")
                for job in creation + ping_jobs + list(rider_jobs.values()):
                    if job.done():
                        job.result()
                if now >= next_ping and all(job.done() for job in ping_jobs):
                    ping_jobs = [gps.submit(self.ping, rider) for rider in riders]
                    next_ping = now + 5
                if now >= next_poll:
                    for rider in riders:
                        previous = rider_jobs.get(rider.actor.id)
                        if previous is None or previous.done():
                            rider_jobs[rider.actor.id] = riding.submit(self.rider_tick, rider)
                    next_poll = now + 1
                if now >= next_progress:
                    metrics = self.world.metrics()
                    print(f"created={metrics['created']} ready={metrics['ready']} assigned={metrics['assigned']} "
                          f"delivered={metrics['delivered']} moving_riders={metrics['moving_riders']} "
                          f"pings={metrics['location_pings']}", flush=True)
                    next_progress = now + 5
                self.stop.wait(0.05)
            # Surface failures from requests completing at the same time as the last delivery.
            for job in creation + ping_jobs + list(rider_jobs.values()):
                job.result()
        finally:
            self.stop.set()
            for pool in (setup, riding, gps):
                pool.shutdown(wait=True, cancel_futures=True)
        self.verify(deadline)

    def report(self, error=None):
        metrics = self.world.metrics() if self.world else {}
        return {"run_id": self.run_id, "success": error is None,
                "base_url": self.args.base_url, "requested_orders": self.args.orders,
                "requested_riders": self.args.riders, "rider_capacity": self.args.capacity,
                "target_ping_interval_seconds": 5, "movement_speed_mps": self.args.speed_mps,
                "workers_per_pool": self.args.workers, "seed": self.args.seed,
                "elapsed_seconds": round(time.monotonic() - self.started, 3) if self.started else 0,
                **metrics, **self.client.metrics(), "error": error}


def options(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base-url", default="http://localhost:8080")
    for name, default in [("orders", 200), ("riders", 100), ("restaurants", 10), ("customers", 20),
                           ("capacity", 2), ("workers", 16)]:
        parser.add_argument("--" + name, type=int, default=default)
    parser.add_argument("--lat", type=float, default=28.6139)
    parser.add_argument("--lng", type=float, default=77.2090)
    parser.add_argument("--speed-mps", type=float, default=10)
    parser.add_argument("--timeout-seconds", type=float, default=180)
    parser.add_argument("--http-timeout", type=float, default=5)
    parser.add_argument("--seed", type=int, default=7)
    parser.add_argument("--report", type=Path, default=Path("target/simulator-report.json"))
    args = parser.parse_args(argv)
    if any(getattr(args, name) < 1 for name in ("orders", "riders", "restaurants", "customers", "capacity", "workers")):
        parser.error("actor counts, order count, capacity and workers must be positive")
    if any(not math.isfinite(getattr(args, name)) or getattr(args, name) <= 0
           for name in ("speed_mps", "timeout_seconds", "http_timeout")):
        parser.error("speed and timeouts must be positive finite numbers")
    if not math.isfinite(args.lat) or abs(args.lat) > 85 or not math.isfinite(args.lng) or abs(args.lng) > 179:
        parser.error("the simulation origin must leave room for its generated nearby coordinates")
    return args


def main(argv=None):
    args = options(argv)
    simulation = None
    error = None
    try:
        simulation = Simulator(args)
        simulation.run()
    except KeyboardInterrupt:
        error = "Simulation interrupted; created actors and orders remain in the test environment"
    except Exception as failure:
        error = str(failure) if isinstance(failure, (SimulationError, ValueError)) else type(failure).__name__
    report = simulation.report(error) if simulation else {"success": False, "error": error}
    args.report.parent.mkdir(parents=True, exist_ok=True)
    args.report.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(report, indent=2))
    print(f"Report saved to {args.report}")
    return 0 if error is None else 1


if __name__ == "__main__":
    raise SystemExit(main())
