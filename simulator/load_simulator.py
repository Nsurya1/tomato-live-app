#!/usr/bin/env python3
"""
Tomato Live Load & Dispatch Simulator
Simulates 100 moving riders sending 5-second GPS pings, 200 orders through full
lifecycle (PLACED -> ACCEPTED via signed HMAC webhook -> READY -> async dispatch ->
ACCEPT -> PICKED_UP -> DELIVERED), measures dispatch latency, and checks for
duplicate assignments or capacity violations.
"""

import argparse
import concurrent.futures
import hashlib
import hmac
import json
import random
import threading
import time
import uuid
from datetime import datetime, timezone

import requests


def sign_webhook(secret: str, raw_body: str, timestamp: int) -> str:
    payload = f"{timestamp}.{raw_body}".encode("utf-8")
    digest = hmac.new(secret.encode("utf-8"), payload, hashlib.sha256).hexdigest()
    return f"t={timestamp},v1={digest}"


class SimulatorStats:
    def __init__(self):
        self.lock = threading.Lock()
        self.orders_created = 0
        self.orders_ready = 0
        self.assignments = {}  # order_id -> set(rider_id)
        self.rider_active = {}  # rider_id -> int
        self.duplicate_assignments = 0
        self.capacity_violations = 0
        self.dispatch_latencies_ms = []
        self.errors = 0

    def record_assignment(self, order_id: str, rider_id: str, capacity: int, latency_ms: float):
        with self.lock:
            riders = self.assignments.setdefault(order_id, set())
            if riders and rider_id not in riders:
                self.duplicate_assignments += 1
            riders.add(rider_id)
            count = self.rider_active.get(rider_id, 0) + 1
            self.rider_active[rider_id] = count
            if count > capacity:
                self.capacity_violations += 1
            self.dispatch_latencies_ms.append(latency_ms)

    def release_rider(self, rider_id: str):
        with self.lock:
            count = self.rider_active.get(rider_id, 0)
            if count > 0:
                self.rider_active[rider_id] = count - 1


def run_simulation(base_url: str, webhook_secret: str, num_riders: int, num_orders: int,
                   num_restaurants: int, num_customers: int, capacity: int,
                   center_lat: float, center_lng: float):
    session = requests.Session()
    print(f"[1/4] Seeding {num_riders} riders, {num_restaurants} restaurants, {num_customers} customers...")
    resp = session.post(f"{base_url}/api/eval/actors", json={
        "riders": num_riders,
        "restaurants": num_restaurants,
        "customers": num_customers,
        "near": {"lat": center_lat, "lng": center_lng},
        "rider_capacity": capacity,
    }, timeout=60)
    resp.raise_for_status()
    actors = resp.json()

    riders = actors["riders"]
    restaurants = actors["restaurants"]
    customers = actors["customers"]

    # Fetch menus
    menus = {}
    for rest in restaurants:
        m = session.get(f"{base_url}/api/restaurants/{rest['id']}/menu", timeout=15)
        m.raise_for_status()
        menus[rest["id"]] = m.json()

    rider_positions = {
        r["id"]: [
            center_lat + random.uniform(-0.02, 0.02),
            center_lng + random.uniform(-0.02, 0.02),
        ]
        for r in riders
    }

    stats = SimulatorStats()
    stop_event = threading.Event()
    ready_times = {}
    ready_lock = threading.Lock()

    def rider_worker(rider: dict):
        rid = rider["id"]
        token = rider["token"]
        headers = {"Authorization": f"Bearer {token}"}
        local_session = requests.Session()

        while not stop_event.is_set():
            pos = rider_positions[rid]
            pos[0] += random.uniform(-0.0005, 0.0005)
            pos[1] += random.uniform(-0.0005, 0.0005)

            try:
                local_session.post(f"{base_url}/api/riders/{rid}/location", headers=headers, json={
                    "lat": round(pos[0], 6),
                    "lng": round(pos[1], 6),
                    "heading": random.uniform(0, 360),
                    "speed": random.uniform(15, 35),
                    "timestamp": datetime.now(timezone.utc).isoformat().replace("+00:00", "Z"),
                }, timeout=5)

                offers_resp = local_session.get(f"{base_url}/api/riders/{rid}/offers", headers=headers, timeout=5)
                if offers_resp.status_code == 200:
                    offers = offers_resp.json().get("offers", [])
                    for offer in offers:
                        offer_id = offer["offer_id"]
                        order_id = offer["order_id"]
                        acc = local_session.post(
                            f"{base_url}/api/riders/{rid}/offers/{offer_id}/accept",
                            headers=headers, timeout=5
                        )
                        if acc.status_code == 200:
                            with ready_lock:
                                t0 = ready_times.get(order_id, time.time())
                            latency_ms = (time.time() - t0) * 1000.0
                            stats.record_assignment(order_id, rid, capacity, latency_ms)

                            # Simulate pickup and delivery
                            local_session.post(f"{base_url}/api/orders/{order_id}/status",
                                               headers=headers, json={"status": "PICKED_UP"}, timeout=5)
                            time.sleep(0.2)
                            local_session.post(f"{base_url}/api/orders/{order_id}/status",
                                               headers=headers, json={"status": "DELIVERED"}, timeout=5)
                            stats.release_rider(rid)
            except Exception:
                with stats.lock:
                    stats.errors += 1

            stop_event.wait(5.0)

    print(f"[2/4] Starting {num_riders} rider threads (5s ping interval)...")
    rider_threads = [threading.Thread(target=rider_worker, args=(r,), daemon=True) for r in riders]
    for t in rider_threads:
        t.start()

    def create_and_ready_order(idx: int):
        local_session = requests.Session()
        cust = customers[idx % len(customers)]
        rest = restaurants[idx % len(restaurants)]
        item = menus[rest["id"]][0]
        cust_headers = {"Authorization": f"Bearer {cust['token']}", "Idempotency-Key": f"sim-{uuid.uuid4()}"}
        rest_headers = {"Authorization": f"Bearer {rest['token']}"}

        order_resp = local_session.post(f"{base_url}/api/orders", headers=cust_headers, json={
            "restaurantId": rest["id"],
            "items": [{"menuItemId": item["id"], "quantity": 1}],
            "deliveryLat": center_lat + random.uniform(-0.025, 0.025),
            "deliveryLng": center_lng + random.uniform(-0.025, 0.025),
            "deliveryAddress": f"Sim Street {idx}",
        }, timeout=10)
        order_resp.raise_for_status()
        order = order_resp.json()
        order_id = order["id"]
        total = order["total"]
        with stats.lock:
            stats.orders_created += 1

        raw_webhook = json.dumps({
            "id": f"sim_evt_{uuid.uuid4()}",
            "type": "payment.succeeded",
            "data": {"order_id": order_id, "amount": total},
        }, separators=(",", ":"))
        ts = int(time.time())
        sig = sign_webhook(webhook_secret, raw_webhook, ts)
        wh = local_session.post(
            f"{base_url}/api/payments/webhook",
            data=raw_webhook,
            headers={"Content-Type": "application/json", "X-Signature": sig},
            timeout=10,
        )
        wh.raise_for_status()

        with ready_lock:
            ready_times[order_id] = time.time()
        rd = local_session.post(
            f"{base_url}/api/orders/{order_id}/status",
            headers=rest_headers,
            json={"status": "READY"},
            timeout=10,
        )
        rd.raise_for_status()
        with stats.lock:
            stats.orders_ready += 1

    print(f"[3/4] Creating and dispatching {num_orders} orders...")
    with concurrent.futures.ThreadPoolExecutor(max_workers=16) as executor:
        list(executor.map(create_and_ready_order, range(num_orders)))

    print("[4/4] Waiting for riders to accept & complete deliveries (up to 45s)...")
    wait_deadline = time.time() + 45
    while time.time() < wait_deadline:
        with stats.lock:
            if len(stats.assignments) >= stats.orders_ready:
                break
        time.sleep(1)

    stop_event.set()
    avg_latency = (
        sum(stats.dispatch_latencies_ms) / len(stats.dispatch_latencies_ms)
        if stats.dispatch_latencies_ms else 0.0
    )
    print("\n===== SIMULATION REPORT =====")
    print(f"Orders Created         : {stats.orders_created}")
    print(f"Orders Marked READY    : {stats.orders_ready}")
    print(f"Successful Assignments : {len(stats.assignments)}")
    print(f"Duplicate Assignments  : {stats.duplicate_assignments}")
    print(f"Capacity Violations    : {stats.capacity_violations}")
    print(f"Avg Dispatch Latency   : {avg_latency:.1f} ms")
    print(f"Transient Errors       : {stats.errors}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--base-url", default="http://localhost:8080")
    parser.add_argument("--webhook-secret", default="whsec_aiopen_r2_test")
    parser.add_argument("--riders", type=int, default=100)
    parser.add_argument("--orders", type=int, default=200)
    parser.add_argument("--restaurants", type=int, default=10)
    parser.add_argument("--customers", type=int, default=50)
    parser.add_argument("--capacity", type=int, default=2)
    parser.add_argument("--lat", type=float, default=28.6139)
    parser.add_argument("--lng", type=float, default=77.2090)
    args = parser.parse_args()
    run_simulation(args.base_url, args.webhook_secret, args.riders, args.orders,
                   args.restaurants, args.customers, args.capacity, args.lat, args.lng)
