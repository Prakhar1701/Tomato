"""Run with python3 -m unittest discover -s scripts -p 'test_simulator.py' -v."""

from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import threading
import unittest
from unittest.mock import patch

from simulate import Simulator, options, order_reply
from simulator_core import Actor, ApiClient, ApiError, Order, Point, Rider, SimulationError, World, distance, move_toward, offset


class MovementTests(unittest.TestCase):
    def test_offset_and_distance_use_meters(self):
        start = Point(28.6139, 77.209)
        self.assertAlmostEqual(distance(start, offset(start, 0, 100)), 100, delta=0.1)
        self.assertAlmostEqual(distance(start, offset(start, 100, 0)), 100, delta=0.1)

    def test_movement_does_not_overshoot_a_delivery_point(self):
        start = Point(28.6139, 77.209)
        target = offset(start, 0, 100)
        halfway = move_toward(start, target, 40)
        self.assertAlmostEqual(distance(start, halfway), 40, delta=0.1)
        self.assertEqual(move_toward(start, target, 200), target)
        self.assertEqual(move_toward(start, start, 10), start)
        self.assertEqual(move_toward(start, target, 0), start)


class ObservationTests(unittest.TestCase):
    def setUp(self):
        self.center = Point(28.6139, 77.209)
        self.first = Rider(Actor("r1", "secret-token-r1"), 2, offset(self.center, 80, 0), 0)
        self.second = Rider(Actor("r2", "secret-token-r2"), 2, offset(self.center, -80, 0), 1)
        self.world = World([self.first, self.second], self.center, 3, 100)
        self.customer = Actor("customer", "secret-customer")
        self.restaurant = Actor("restaurant", "secret-restaurant")
        for index in range(3):
            self.world.register(Order(str(index), self.customer, self.restaurant, offset(self.center, 0, 150)))
            self.world.ready_start(str(index), 100)
            self.world.mark_ready(str(index))

    def test_duplicate_order_creation_is_an_error(self):
        with self.assertRaises(SimulationError):
            self.world.register(Order("0", self.customer, self.restaurant, self.center))

    def test_two_successful_rider_assignments_for_one_order_are_detected(self):
        self.world.assigned("0", "r1", 102)
        with self.assertRaises(SimulationError):
            self.world.assigned("0", "r2", 103)
        self.assertEqual(self.world.metrics()["double_assignment_violations"], 1)

    def test_server_over_capacity_is_observed_instead_of_filtered_out(self):
        self.world.assigned("0", "r1", 102)
        self.world.assigned("1", "r1", 102)
        with self.assertRaises(SimulationError):
            self.world.assigned("2", "r1", 103)
        self.assertEqual(self.world.metrics()["capacity_violations"], 1)
        self.assertEqual(self.world.metrics()["max_active_per_rider"], 3)

    def test_delivery_releases_the_observed_slot_but_keeps_assignment_history(self):
        self.world.assigned("0", "r1", 102)
        self.world.assigned("1", "r1", 102)
        self.world.picked_up("0")
        self.world.delivered("0", "r1")
        self.world.assigned("2", "r1", 104)
        self.assertEqual(len(self.world.active("r1")), 2)
        self.assertEqual(self.world.metrics()["max_active_per_rider"], 2)
        with self.assertRaises(SimulationError):
            self.world.assigned("0", "r2", 105)

    def test_repeated_same_owner_observation_does_not_double_count_load(self):
        self.world.assigned("0", "r1", 102)
        self.world.assigned("0", "r1", 103)
        self.assertEqual(len(self.world.active("r1")), 1)

    def test_pickup_precedes_delivery_and_owner_is_checked(self):
        self.world.assigned("0", "r1", 102)
        with self.assertRaises(SimulationError):
            self.world.delivered("0", "r1")
        self.world.picked_up("0")
        with self.assertRaises(SimulationError):
            self.world.delivered("0", "r2")

    def test_idle_riders_move_and_same_coordinates_are_not_counted_as_movement(self):
        self.world.pinged("r1", self.first.position, 100)
        self.world.pinged("r1", self.first.position, 105)
        self.assertEqual(self.world.metrics()["moving_riders"], 0)
        changed = self.world.next_position("r1", 110, 10)
        self.world.pinged("r1", changed, 110)
        self.assertEqual(self.world.metrics()["moving_riders"], 1)

    def test_rider_visits_pickup_before_delivery(self):
        self.world.pinged("r1", self.first.position, 100)
        self.world.assigned("0", "r1", 101)
        next_point = self.world.next_position("r1", 120, 10)
        self.assertEqual(next_point, self.center)
        self.world.pinged("r1", next_point, 120)
        self.world.picked_up("0")
        self.assertGreater(distance(self.center, self.world.next_position("r1", 125, 10)), 40)

    def test_report_does_not_include_actor_tokens(self):
        self.assertNotIn("secret", repr(self.first.actor))
        self.assertNotIn("secret", json.dumps(self.world.metrics()))
        simulator = Simulator(options(["--orders", "3", "--riders", "2"]))
        simulator.world = self.world
        self.assertNotIn("secret-customer", json.dumps(simulator.report()))

    def test_complete_requires_all_deliveries_and_every_rider_to_move(self):
        for index, rider in [("0", "r1"), ("1", "r1"), ("2", "r2")]:
            self.world.assigned(index, rider, 102)
            self.world.picked_up(index)
            self.world.delivered(index, rider)
        self.assertFalse(self.world.complete())
        for rider in [self.first, self.second]:
            self.world.pinged(rider.actor.id, rider.position, 100)
            self.world.pinged(rider.actor.id, self.center, 105)
        self.assertTrue(self.world.complete())


class ClientTests(unittest.TestCase):
    def setUp(self):
        owner = self
        self.status = 200
        self.payload = b'{"received":true}'
        self.seen = []

        class Handler(BaseHTTPRequestHandler):
            def do_POST(self):
                self.respond()

            def do_GET(self):
                self.respond()

            def respond(self):
                data = self.rfile.read(int(self.headers.get("Content-Length", 0)))
                owner.seen.append((self.path, self.headers.get("Authorization"), data))
                self.send_response(owner.status)
                self.send_header("Content-Type", "application/json")
                if owner.status == 302:
                    self.send_header("Location", "/redirected")
                self.end_headers()
                self.wfile.write(owner.payload)

            def log_message(self, *_):
                pass

        self.server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        self.thread = threading.Thread(target=self.server.serve_forever, daemon=True)
        self.thread.start()
        self.client = ApiClient(f"http://127.0.0.1:{self.server.server_port}")

    def tearDown(self):
        self.server.shutdown()
        self.server.server_close()
        self.thread.join()

    def test_json_headers_and_exact_raw_body_are_sent(self):
        raw = b'{ "amount": 250.00 }'
        self.client.request("POST", "/webhook", "dummy-token", raw=raw)
        self.assertEqual(self.seen, [("/webhook", "Bearer dummy-token", raw)])
        self.assertEqual(self.client.metrics()["http_requests"], 1)

    def test_api_error_preserves_code_without_exposing_response_secrets(self):
        self.status = 409
        self.payload = b'{"error":{"code":"OFFER_EXPIRED","message":"sensitive-token"}}'
        with self.assertRaises(ApiError) as found:
            self.client.request("POST", "/offer")
        self.assertEqual(found.exception.code, "OFFER_EXPIRED")
        self.assertNotIn("sensitive-token", str(found.exception))

    def test_redirects_are_rejected_without_forwarding_credentials(self):
        self.status = 302
        with self.assertRaises(ApiError):
            self.client.request("GET", "/original", "dummy-token")
        self.assertEqual(len(self.seen), 1)

    def test_unexpected_json_shape_is_an_error(self):
        for raw in [b'[]', b'null', b'not JSON']:
            with self.subTest(raw=raw):
                self.payload = raw
                with self.assertRaises(SimulationError):
                    self.client.request("GET", "/order")


class ContractTests(unittest.TestCase):
    def test_wrong_order_identity_status_amount_and_owner_fail(self):
        valid = {"id": "o", "status": "READY", "total": 250, "assigned_rider_id": "r"}
        order_reply(valid, "o", "READY", "r")
        for key, wrong in [("id", "other"), ("status", "DELIVERED"), ("total", None),
                            ("assigned_rider_id", "other")]:
            with self.subTest(key=key), self.assertRaises(SimulationError):
                order_reply({**valid, key: wrong}, "o", "READY", "r")

    def test_invalid_options_fail_before_any_http_request(self):
        for arguments in [["--orders", "0"], ["--riders", "0"], ["--workers", "0"],
                          ["--speed-mps", "nan"], ["--timeout-seconds", "0"], ["--lat", "89"]]:
            with self.subTest(arguments=arguments), patch("sys.stderr"), self.assertRaises(SystemExit):
                options(arguments)

    def test_base_url_rejects_credentials_and_query_parameters(self):
        for url in ["ftp://localhost", "http://user:password@localhost", "http://localhost?token=secret"]:
            with self.subTest(url=url), self.assertRaises(ValueError):
                ApiClient(url)


if __name__ == "__main__":
    unittest.main()
